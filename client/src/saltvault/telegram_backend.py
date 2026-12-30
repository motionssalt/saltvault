"""
Real Telegram MTProto backend powered by Telethon.
Uses a SINGLE leased user session per process with bounded parallel chunk
upload/download and streaming disk I/O (never loads an entire file in RAM).
"""

from __future__ import annotations

import asyncio
import hashlib
import math
import os
import random
from pathlib import Path
from typing import Any, Callable, Optional

PART_SIZE_BYTES = 524288  # 512 KB (official max MTProto part size)
BIG_FILE_THRESHOLD = 10 * 1024 * 1024  # 10 MB
DEFAULT_FREE_MAX_PARTS = 4000
DEFAULT_PREMIUM_MAX_PARTS = 8000


class FloodWaitSignal(RuntimeError):
    def __init__(self, seconds: int):
        super().__init__(f"FLOOD_WAIT_{seconds}")
        self.seconds = int(seconds)


class TelethonBackend:
    def __init__(self, session_string: str, api_id: int, api_hash: str, parallel_chunks: int = 4):
        self.session_string = session_string
        self.api_id = int(api_id)
        self.api_hash = api_hash
        self.parallel_chunks = max(1, min(16, int(parallel_chunks)))
        self._client: Any = None
        self.is_premium = False
        self.max_upload_bytes = DEFAULT_FREE_MAX_PARTS * PART_SIZE_BYTES

    async def connect(self) -> None:
        from telethon import TelegramClient  # type: ignore
        from telethon.sessions import StringSession  # type: ignore

        self._client = TelegramClient(StringSession(self.session_string), self.api_id, self.api_hash)
        await self._client.connect()
        if not await self._client.is_user_authorized():
            raise RuntimeError("Leased Telegram session is no longer authorized. Re-login on /connect.")
        me = await self._client.get_me()
        self.is_premium = bool(getattr(me, "premium", False))
        self.max_upload_bytes = await self._query_live_max_bytes(self.is_premium)

    async def _query_live_max_bytes(self, is_premium: bool) -> int:
        default_parts = DEFAULT_PREMIUM_MAX_PARTS if is_premium else DEFAULT_FREE_MAX_PARTS
        try:
            from telethon.tl.functions.help import GetAppConfigRequest  # type: ignore

            cfg = await self._client(GetAppConfigRequest(hash=0))
            obj = getattr(cfg, "config", cfg)
            vals = {}
            for item in getattr(obj, "value", []) or []:
                k = getattr(item, "key", None)
                v = getattr(getattr(item, "value", None), "value", None)
                if k and v is not None:
                    vals[k] = v
            raw = vals.get("upload_max_fileparts_premium" if is_premium else "upload_max_fileparts_default")
            if isinstance(raw, (int, float)) and raw >= 1000:
                return int(raw) * PART_SIZE_BYTES
        except Exception:
            pass
        return default_parts * PART_SIZE_BYTES

    async def disconnect(self) -> None:
        if self._client is not None:
            try:
                await self._client.disconnect()
            finally:
                self._client = None

    async def create_private_channel(self, title: str, about: str = "SaltVault private storage") -> dict[str, Any]:
        from telethon.errors import FloodWaitError  # type: ignore
        from telethon.tl.functions.channels import CreateChannelRequest  # type: ignore

        try:
            res = await self._client(
                CreateChannelRequest(title=title[:128], about=about[:255], megagroup=False, broadcast=True)
            )
        except FloodWaitError as e:
            raise FloodWaitSignal(e.seconds) from e
        ch = res.chats[0]
        return {
            "tg_channel_id": str(ch.id),
            "tg_access_hash": str(getattr(ch, "access_hash", "") or ""),
            "tg_title": getattr(ch, "title", title),
            "tg_kind": "channel",
        }

    async def _resolve_channel(self, tg_channel_id: str | int, tg_access_hash: Optional[str | int] = None) -> Any:
        from telethon.tl.types import InputPeerChannel, PeerChannel  # type: ignore

        cid = int(str(tg_channel_id).replace("-100", "").strip())
        if tg_access_hash and str(tg_access_hash).lstrip("-").isdigit():
            return InputPeerChannel(channel_id=cid, access_hash=int(tg_access_hash))
        return await self._client.get_input_entity(PeerChannel(cid))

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
        """
        Streams [byte_offset, byte_offset + byte_size) from disk directly to Telegram
        using bounded parallel SaveBigFilePart / SaveFilePart calls on ONE session.
        """
        from telethon.errors import FloodWaitError  # type: ignore
        from telethon.tl.functions.upload import SaveBigFilePartRequest, SaveFilePartRequest  # type: ignore
        from telethon.tl.types import DocumentAttributeFilename, InputFile, InputFileBig  # type: ignore

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        is_big = byte_size > BIG_FILE_THRESHOLD
        total_parts = max(1, math.ceil(byte_size / PART_SIZE_BYTES))

        # Short-window resume state for single-message upload
        if resume_state and resume_state.get("file_id") and resume_state.get("total_parts") == total_parts:
            file_id = int(resume_state["file_id"])
            completed = set(int(x) for x in resume_state.get("completed_parts", []))
        else:
            file_id = random.getrandbits(63)
            completed = set()

        sem = asyncio.Semaphore(self.parallel_chunks)
        md5 = None if is_big else hashlib.md5()
        lock = asyncio.Lock()

        if not is_big:
            # Small files (<=10MB) need full MD5 streamed sequentially
            with file_path.open("rb") as fh:
                fh.seek(byte_offset)
                rem = byte_size
                while rem > 0:
                    chunk = fh.read(min(PART_SIZE_BYTES, rem))
                    if not chunk:
                        break
                    md5.update(chunk)  # type: ignore
                    rem -= len(chunk)

        async def send_part(part_idx: int) -> None:
            if should_abort():
                raise RuntimeError("LEASE_LOST_ABORT")
            async with sem:
                if should_abort():
                    raise RuntimeError("LEASE_LOST_ABORT")
                start = byte_offset + part_idx * PART_SIZE_BYTES
                read_len = min(PART_SIZE_BYTES, byte_size - part_idx * PART_SIZE_BYTES)
                with file_path.open("rb") as fh:
                    fh.seek(start)
                    data = fh.read(read_len)
                if len(data) != read_len:
                    raise IOError(f"Short read at offset {start}")

                for attempt in range(3):
                    if should_abort():
                        raise RuntimeError("LEASE_LOST_ABORT")
                    try:
                        if is_big:
                            await self._client(SaveBigFilePartRequest(file_id, part_idx, total_parts, data))
                        else:
                            await self._client(SaveFilePartRequest(file_id, part_idx, data))
                        break
                    except FloodWaitError as e:
                        raise FloodWaitSignal(e.seconds) from e
                    except Exception:
                        if attempt == 2:
                            raise
                        await asyncio.sleep(1.5 * (attempt + 1))

                async with lock:
                    completed.add(part_idx)
                    if on_checkpoint and (len(completed) % 16 == 0 or len(completed) == total_parts):
                        on_checkpoint(
                            {
                                "file_id": str(file_id),
                                "total_parts": total_parts,
                                "completed_parts": sorted(completed),
                            }
                        )

        pending_indices = [i for i in range(total_parts) if i not in completed]
        await asyncio.gather(*(send_part(i) for i in pending_indices))

        if should_abort():
            raise RuntimeError("LEASE_LOST_ABORT")

        if is_big:
            input_file = InputFileBig(id=file_id, parts=total_parts, name=tg_file_name)
        else:
            input_file = InputFile(
                id=file_id,
                parts=total_parts,
                name=tg_file_name,
                md5_checksum=md5.hexdigest(),  # type: ignore
            )

        try:
            msg = await self._client.send_file(
                entity,
                input_file,
                caption=caption[:1024],
                force_document=True,
                mime_type=mime_type,
                attributes=[DocumentAttributeFilename(file_name=tg_file_name)],
            )
        except FloodWaitError as e:
            raise FloodWaitSignal(e.seconds) from e
        return int(msg.id)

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
        """
        Downloads a Telegram document directly to out_path starting from resume_offset
        using upload.GetFileRequest aligned chunks. Supports reliable byte-offset resume.
        """
        from telethon.errors import FloodWaitError  # type: ignore
        from telethon.tl.functions.upload import GetFileRequest  # type: ignore
        from telethon.tl.types import InputDocumentFileLocation  # type: ignore

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        msg = await self._client.get_messages(entity, ids=int(tg_message_id))
        if not msg or not getattr(msg, "document", None):
            raise FileNotFoundError(f"Telegram message {tg_message_id} not found or has no document.")

        doc = msg.document
        loc = InputDocumentFileLocation(
            id=doc.id,
            access_hash=doc.access_hash,
            file_reference=doc.file_reference,
            thumb_size="",
        )

        # Align resume offset down to PART_SIZE_BYTES boundary
        aligned_offset = (max(0, resume_offset) // PART_SIZE_BYTES) * PART_SIZE_BYTES
        offsets = list(range(aligned_offset, expected_size, PART_SIZE_BYTES))
        sem = asyncio.Semaphore(self.parallel_chunks)

        # Ensure file exists with writable random-access handle
        mode = "r+b" if out_path.exists() else "wb"
        fd = os.open(out_path, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            async def fetch_chunk(offset: int) -> None:
                if should_abort():
                    raise RuntimeError("LEASE_LOST_ABORT")
                async with sem:
                    if should_abort():
                        raise RuntimeError("LEASE_LOST_ABORT")
                    try:
                        res = await self._client(GetFileRequest(location=loc, offset=offset, limit=PART_SIZE_BYTES))
                    except FloodWaitError as e:
                        raise FloodWaitSignal(e.seconds) from e
                    data = res.bytes
                    if not data:
                        return
                    os.pwrite(fd, data, offset)

            await asyncio.gather(*(fetch_chunk(off) for off in offsets))
            os.ftruncate(fd, expected_size)
        finally:
            os.close(fd)

    async def delete_messages(self, tg_channel_id: str, tg_access_hash: Optional[str], message_ids: list[int]) -> None:
        from telethon.errors import FloodWaitError  # type: ignore

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        try:
            await self._client.delete_messages(entity, [int(m) for m in message_ids], revoke=True)
        except FloodWaitError as e:
            raise FloodWaitSignal(e.seconds) from e

    async def upload_index_document(
        self,
        *,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
        content_bytes: bytes,
        file_name: str,
        caption: str,
    ) -> int:
        import io
        from telethon.errors import FloodWaitError  # type: ignore
        from telethon.tl.types import DocumentAttributeFilename  # type: ignore

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        bio = io.BytesIO(content_bytes)
        bio.name = file_name
        try:
            msg = await self._client.send_file(
                entity,
                file=bio,
                caption=caption,
                force_document=True,
                attributes=[DocumentAttributeFilename(file_name=file_name)],
            )
            return int(msg.id)
        except FloodWaitError as e:
            raise FloodWaitSignal(e.seconds) from e

    async def pin_message(self, tg_channel_id: str, tg_access_hash: Optional[str], msg_id: int) -> None:
        from telethon.errors import FloodWaitError  # type: ignore

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        try:
            await self._client.pin_message(entity, int(msg_id), notify=False)
        except FloodWaitError as e:
            raise FloodWaitSignal(e.seconds) from e

    async def get_pinned_index_message(
        self,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
    ) -> Optional[tuple[int, bytes]]:
        from telethon.tl.types import InputMessagesFilterPinned  # type: ignore
        from .tg_index import INDEX_FILE_NAME, decode_index_caption

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        pinned = await self._client.get_messages(entity, filter=InputMessagesFilterPinned(), limit=10)
        candidates: list[tuple[int, int, Any]] = []
        for msg in pinned or []:
            if not msg or not getattr(msg, "document", None):
                continue
            cap = getattr(msg, "message", "") or ""
            fname = getattr(getattr(msg, "file", None), "name", "") or ""
            meta = decode_index_caption(cap)
            if meta is not None or fname == INDEX_FILE_NAME:
                rev = int(meta.get("rev") or 0) if meta else 0
                candidates.append((rev, int(msg.id), msg))
        if not candidates:
            # Fallback scan recent 50 messages for unpinned SVIDX1| index
            recent = await self._client.get_messages(entity, limit=50)
            for msg in recent or []:
                if not msg or not getattr(msg, "document", None):
                    continue
                cap = getattr(msg, "message", "") or ""
                meta = decode_index_caption(cap)
                if meta is not None:
                    candidates.append((int(meta.get("rev") or 0), int(msg.id), msg))
        if not candidates:
            return None
        candidates.sort(key=lambda t: (t[0], t[1]), reverse=True)
        _, best_id, best_msg = candidates[0]
        raw = await self._client.download_media(best_msg, file=bytes)
        if not isinstance(raw, (bytes, bytearray)):
            return None
        return best_id, bytes(raw)

    async def edit_message_caption(
        self,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
        msg_id: int,
        caption: str,
    ) -> None:
        from telethon.errors import FloodWaitError  # type: ignore

        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        try:
            await self._client.edit_message(entity, int(msg_id), text=caption)
        except FloodWaitError as e:
            raise FloodWaitSignal(e.seconds) from e

    async def list_channel_messages(
        self,
        tg_channel_id: str,
        tg_access_hash: Optional[str],
    ) -> list[dict[str, Any]]:
        entity = await self._resolve_channel(tg_channel_id, tg_access_hash)
        out: list[dict[str, Any]] = []
        async for msg in self._client.iter_messages(entity, reverse=True):
            if not msg or not getattr(msg, "document", None):
                continue
            fobj = getattr(msg, "file", None)
            out.append(
                {
                    "msg_id": int(msg.id),
                    "caption": getattr(msg, "message", "") or "",
                    "file_name": getattr(fobj, "name", "") or "",
                    "size": int(getattr(fobj, "size", 0) or 0),
                    "mime_type": getattr(fobj, "mime_type", "") or "application/octet-stream",
                    "is_pinned": bool(getattr(msg, "pinned", False)),
                }
            )
        return out
