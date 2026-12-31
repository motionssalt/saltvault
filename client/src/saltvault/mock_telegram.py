"""Disk-streaming mock Telegram backend for testing without real Telegram credentials.

Supports:
- 1 GB+ round-trip streaming with bounded memory
- Multi-part message upload & download
- Machine-readable captions + edit_message_caption
- Pinned index.json documents (upload, pin, read, stale/corrupt simulation)
- Full channel message listing for rebuild-index
- Simulated interruptions, corruption injection, lease-loss abort, delete verification
"""

from __future__ import annotations

import random
from pathlib import Path
from typing import Any, Callable, Optional

from .tg_index import decode_index_caption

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
        # (channel_id, msg_id) -> {"path": Path | None, "bytes": bytes | None, "caption": str, "file_name": str, "mime_type": str, "size": int}
        self.messages: dict[tuple[str, int], dict[str, Any]] = {}
        self.pinned_msg_id: dict[str, int] = {}
        self.deleted_messages: list[tuple[str, int]] = []
        self.created_channels: list[dict[str, Any]] = []
        self.on_before_index_pin: Optional[Callable[[str, int], None]] = None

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
        self.messages[(str(tg_channel_id), msg_id)] = {
            "path": dst,
            "bytes": None,
            "caption": caption,
            "file_name": tg_file_name,
            "mime_type": mime_type,
            "size": written,
        }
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
        meta = self.messages[(str(tg_channel_id), int(tg_message_id))]
        src_path = meta["path"]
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

    async def upload_index_document(
        self,
        *,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
        content_bytes: bytes,
        file_name: str,
        caption: str,
    ) -> int:
        self.next_msg_id += 1
        msg_id = self.next_msg_id
        self.messages[(str(tg_channel_id), msg_id)] = {
            "path": None,
            "bytes": bytes(content_bytes),
            "caption": caption,
            "file_name": file_name,
            "mime_type": "application/json",
            "size": len(content_bytes),
        }
        return msg_id

    async def pin_message(self, tg_channel_id: str, tg_access_hash: Optional[str], msg_id: int) -> None:
        if self.on_before_index_pin:
            cb = self.on_before_index_pin
            self.on_before_index_pin = None
            cb(str(tg_channel_id), int(msg_id))
        self.pinned_msg_id[str(tg_channel_id)] = int(msg_id)

    async def get_pinned_index_message(
        self,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
    ) -> Optional[tuple[int, bytes]]:
        ch = str(tg_channel_id)
        candidates: list[tuple[int, int, bytes]] = []  # (rev, msg_id, bytes)
        pin_id = self.pinned_msg_id.get(ch)
        if pin_id is not None:
            meta = self.messages.get((ch, pin_id))
            if meta and meta.get("bytes") is not None:
                return pin_id, meta["bytes"]
        # Fallback: locate highest-rev SVIDX1| message if unpinned
        for (c, mid), meta in self.messages.items():
            if c != ch or meta.get("bytes") is None:
                continue
            cap_meta = decode_index_caption(meta.get("caption"))
            if cap_meta is not None:
                candidates.append((int(cap_meta.get("rev") or 0), mid, meta["bytes"]))
        if not candidates:
            return None
        candidates.sort(key=lambda t: (t[0], t[1]), reverse=True)
        _, best_mid, best_bytes = candidates[0]
        return best_mid, best_bytes

    async def edit_message_caption(
        self,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
        msg_id: int,
        caption: str,
    ) -> None:
        key = (str(tg_channel_id), int(msg_id))
        if key not in self.messages:
            raise FileNotFoundError(f"Message {msg_id} not found in channel {tg_channel_id}")
        self.messages[key]["caption"] = caption

    async def list_channel_messages(
        self,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
    ) -> list[dict[str, Any]]:
        ch = str(tg_channel_id)
        pin_id = self.pinned_msg_id.get(ch)
        out: list[dict[str, Any]] = []
        for (c, mid), meta in sorted(self.messages.items(), key=lambda kv: kv[0][1]):
            if c != ch:
                continue
            out.append(
                {
                    "msg_id": mid,
                    "caption": meta.get("caption") or "",
                    "file_name": meta.get("file_name") or "",
                    "size": int(meta.get("size") or 0),
                    "mime_type": meta.get("mime_type") or "application/octet-stream",
                    "is_pinned": mid == pin_id,
                }
            )
        return out

    async def delete_messages(self, tg_channel_id: str, tg_access_hash: Optional[str], message_ids: list[int]) -> None:
        ch = str(tg_channel_id)
        for mid in message_ids:
            key = (ch, int(mid))
            self.deleted_messages.append(key)
            meta = self.messages.pop(key, None)
            if meta and meta.get("path") and meta["path"].exists():
                meta["path"].unlink()
            if self.pinned_msg_id.get(ch) == int(mid):
                self.pinned_msg_id.pop(ch, None)
