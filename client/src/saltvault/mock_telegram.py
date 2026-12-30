"""
Disk-streaming mock Telegram backend for testing without real Telegram credentials.
Supports:
- 1 GB+ round-trip streaming with bounded memory
- Multi-part message upload & download
- Simulated interruption for upload/download resume tests
- Corruption injection for checksum failure tests
- Immediate abort on lease loss
- Delete message verification
"""

from __future__ import annotations

import os
import random
from pathlib import Path
from typing import Any, Callable, Optional

CHUNK_SIZE = 1024 * 1024  # 1 MB streaming buffer


class MockTelegramBackend:
    def __init__(
        self,
        storage_dir: Path,
        *,
        is_premium: bool = False,
        max_upload_bytes: int = 2097152000,
        fail_after_uploads: Optional[int] = None,
        fail_download_at_byte: Optional[int] = None,
        corrupt_download: bool = False,
    ):
        self.storage_dir = Path(storage_dir)
        self.storage_dir.mkdir(parents=True, exist_ok=True)
        self.is_premium = is_premium
        self.max_upload_bytes = max_upload_bytes
        self.fail_after_uploads = fail_after_uploads
        self.fail_download_at_byte = fail_download_at_byte
        self.corrupt_download = corrupt_download
        self.connected = False
        self.disconnected = False
        self.upload_calls = 0
        self.next_msg_id = 1000
        self.messages: dict[tuple[str, int], Path] = {}
        self.deleted_messages: list[tuple[str, int]] = []
        self.created_channels: list[dict[str, Any]] = []

    async def connect(self) -> None:
        self.connected = True
        self.disconnected = False

    async def disconnect(self) -> None:
        self.connected = False
        self.disconnected = True

    async def create_private_channel(self, title: str, about: str = "") -> dict[str, Any]:
        cid = str(random.randint(2000000000, 2999999999))
        ch = {"tg_channel_id": cid, "tg_access_hash": "1234567890", "tg_title": title, "tg_kind": "channel"}
        self.created_channels.append(ch)
        return ch

    async def upload_slice_to_message(
        self,
        *,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
        file_path: Path,
        byte_offset: int,
        byte_size: int,
        tg_file_name: str,
        caption: str,
        mime_type: str,
        should_abort: Callable[[], bool],
        resume_state: Optional[dict[str, Any]] = None,
        on_checkpoint: Optional[Callable[[dict[str, Any]], None]] = None,
    ) -> int:
        if self.fail_after_uploads is not None and self.upload_calls >= self.fail_after_uploads:
            self.fail_after_uploads = None
            raise ConnectionError("Simulated transient upload disconnect")
        self.upload_calls += 1
        self.next_msg_id += 1
        msg_id = self.next_msg_id
        dst = self.storage_dir / f"ch_{tg_channel_id}_msg_{msg_id}.bin"

        written = 0
        with file_path.open("rb") as src, dst.open("wb") as out:
            src.seek(byte_offset)
            while written < byte_size:
                if should_abort():
                    raise RuntimeError("LEASE_LOST_ABORT")
                chunk = src.read(min(CHUNK_SIZE, byte_size - written))
                if not chunk:
                    break
                out.write(chunk)
                written += len(chunk)
                if on_checkpoint and written == byte_size:
                    on_checkpoint({"file_id": f"mock-{msg_id}", "total_parts": 1, "completed_parts": [0]})

        self.messages[(str(tg_channel_id), msg_id)] = dst
        return msg_id

    async def download_message_to_file(
        self,
        *,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
        tg_message_id: int,
        out_path: Path,
        expected_size: int,
        resume_offset: int,
        should_abort: Callable[[], bool],
    ) -> None:
        src_path = self.messages[(str(tg_channel_id), int(tg_message_id))]
        start = max(0, resume_offset)
        mode = "r+b" if out_path.exists() else "wb"
        with src_path.open("rb") as src, out_path.open(mode) as dst:
            src.seek(start)
            dst.seek(start)
            pos = start
            while pos < expected_size:
                if should_abort():
                    raise RuntimeError("LEASE_LOST_ABORT")
                if self.fail_download_at_byte is not None and pos >= self.fail_download_at_byte:
                    self.fail_download_at_byte = None
                    raise ConnectionError("Simulated download disconnect")
                chunk = src.read(min(CHUNK_SIZE, expected_size - pos))
                if not chunk:
                    break
                if self.corrupt_download and pos == start:
                    b = bytearray(chunk)
                    b[0] ^= 0xFF
                    chunk = bytes(b)
                dst.write(chunk)
                pos += len(chunk)
            dst.truncate(expected_size)

    async def delete_messages(self, tg_channel_id: str, tg_access_hash: Optional[str], message_ids: list[int]) -> None:
        for mid in message_ids:
            key = (str(tg_channel_id), int(mid))
            self.deleted_messages.append(key)
            p = self.messages.pop(key, None)
            if p and p.exists():
                p.unlink()
