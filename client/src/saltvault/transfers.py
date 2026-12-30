from __future__ import annotations

import asyncio
import hashlib
import math
import mimetypes
import os
import threading
import time
from pathlib import Path
from typing import Any, Callable, Optional

from .api import LeaseLostError, SaltVaultAPI, SaltVaultError
from .config import SaltVaultConfig
from .telegram_backend import FloodWaitSignal, TelethonBackend

HASH_CHUNK = 1024 * 1024  # 1 MB streaming hash buffer


def sha256_file_slice(path: Path, offset: int = 0, length: Optional[int] = None) -> str:
    h = hashlib.sha256()
    remaining = length
    with path.open("rb") as fh:
        fh.seek(offset)
        while True:
            to_read = HASH_CHUNK if remaining is None else min(HASH_CHUNK, remaining)
            if to_read <= 0:
                break
            chunk = fh.read(to_read)
            if not chunk:
                break
            h.update(chunk)
            if remaining is not None:
                remaining -= len(chunk)
    return h.hexdigest()


class LeaseGuard:
    """Keeps a single leased slot renewed via heartbeat and aborts on LEASE_LOST."""

    def __init__(self, api: SaltVaultAPI, lease: dict[str, Any], ttl_sec: int = 120):
        self.api = api
        self.lease = lease
        self.lease_token: str = lease["lease_token"]
        self.slot_id: str = lease["slot_id"]
        self.ttl_sec = ttl_sec
        self.interval = max(10, int(lease.get("heartbeat_interval_sec") or ttl_sec // 3))
        self.lost_event = threading.Event()
        self._stop_event = threading.Event()
        self._thread = threading.Thread(target=self._run, daemon=True)

    def start(self) -> None:
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        self._thread.join(timeout=2.0)

    def should_abort(self) -> bool:
        return self.lost_event.is_set()

    def _run(self) -> None:
        while not self._stop_event.wait(self.interval):
            try:
                self.api.heartbeat(self.lease_token, ttl_sec=self.ttl_sec)
            except LeaseLostError:
                self.lost_event.set()
                return
            except Exception:
                # Transient network blip — keep trying until next window
                pass


class SaltVaultClient:
    def __init__(
        self,
        config: SaltVaultConfig,
        *,
        api: Optional[SaltVaultAPI] = None,
        backend_factory: Optional[Callable[[dict[str, Any]], Any]] = None,
    ):
        self.config = config
        self.api = api or SaltVaultAPI(config.base_url, config.api_key)
        self._backend_factory = backend_factory

    def _acquire_lease(self, preferred_slot_id: Optional[str] = None) -> dict[str, Any]:
        deadline = time.time() + self.config.max_wait_for_slot_sec
        while True:
            st, body = self.api.lease_slot(
                ttl_sec=self.config.lease_ttl_sec,
                preferred_slot_id=preferred_slot_id,
            )
            if st == 200 and body.get("ok"):
                return body["lease"]
            err = body.get("error") or {}
            code = str(err.get("code") or f"HTTP_{st}")
            retry_after = float(err.get("retry_after_sec") or 5)
            if st in (429, 503) and time.time() + min(retry_after, 5) <= deadline:
                time.sleep(min(retry_after, 10))
                continue
            raise SaltVaultError(code, str(err.get("message") or "Could not lease slot"), st, err)

    def _make_backend(self, lease: dict[str, Any]) -> Any:
        if self._backend_factory:
            return self._backend_factory(lease)
        session = lease.get("session_string")
        if not session:
            raise SaltVaultError("NO_SESSION", "Lease did not include a Telegram session string.")
        if not self.config.telegram_api_id or not self.config.telegram_api_hash:
            raise SaltVaultError("MISSING_TG_CREDS", "TELEGRAM_API_ID and TELEGRAM_API_HASH are required.")
        return TelethonBackend(
            session_string=session,
            api_id=self.config.telegram_api_id,
            api_hash=self.config.telegram_api_hash,
            parallel_chunks=self.config.parallel_chunks,
        )

    async def _ensure_space_async(self, name: str, backend: Any, lease_token: str) -> dict[str, Any]:
        for _ in range(30):
            res = self.api.ensure_space(name, lease_token)
            action = res.get("action")
            space = res.get("space") or {}
            if action == "existing":
                return space
            if action == "wait":
                await asyncio.sleep(float(res.get("retry_after_sec") or 2))
                continue
            if action == "create":
                try:
                    ch = await backend.create_private_channel(title=f"SaltVault: {name}")
                except FloodWaitSignal as fw:
                    self.api.fail_space(space["id"], lease_token, f"FLOOD_WAIT_{fw.seconds}", refund_cap=True)
                    raise
                except Exception as exc:
                    self.api.fail_space(space["id"], lease_token, type(exc).__name__, refund_cap=True)
                    raise
                reg = self.api.register_space(
                    space_id=space["id"],
                    lease_token=lease_token,
                    tg_channel_id=ch["tg_channel_id"],
                    tg_access_hash=ch.get("tg_access_hash"),
                    tg_title=ch.get("tg_title"),
                    tg_kind=ch.get("tg_kind", "channel"),
                )
                return reg["space"]
        raise SaltVaultError("SPACE_TIMEOUT", f"Timed out waiting for space '{name}' creation.")

    def _with_leased_backend(self, coro_fn: Callable[[Any, LeaseGuard], Any]) -> Any:
        lease = self._acquire_lease()
        guard = LeaseGuard(self.api, lease, ttl_sec=self.config.lease_ttl_sec)
        backend = self._make_backend(lease)
        flood_sec: Optional[int] = None
        last_err: Optional[str] = None
        max_bytes: Optional[int] = None
        is_prem: Optional[bool] = None

        async def runner():
            nonlocal flood_sec, last_err, max_bytes, is_prem
            try:
                await backend.connect()
                is_prem = bool(getattr(backend, "is_premium", lease.get("is_premium", False)))
                max_bytes = int(getattr(backend, "max_upload_bytes", lease.get("max_upload_bytes", 2097152000)))
                guard.start()
                return await coro_fn(backend, guard)
            except FloodWaitSignal as fw:
                flood_sec = fw.seconds
                last_err = f"FLOOD_WAIT_{fw.seconds}"
                try:
                    self.api.report_flood_wait(guard.lease_token, fw.seconds)
                except Exception:
                    pass
                raise
            except Exception as exc:
                last_err = str(exc)[:200]
                raise
            finally:
                guard.stop()
                try:
                    await backend.disconnect()
                except Exception:
                    pass
                try:
                    self.api.release_slot(
                        guard.lease_token,
                        flood_wait_sec=flood_sec,
                        max_upload_bytes=max_bytes,
                        is_premium=is_prem,
                        error=last_err,
                    )
                except Exception:
                    pass

        return asyncio.run(runner())

    def ensure_space(self, name: str) -> dict[str, Any]:
        return self._with_leased_backend(lambda backend, guard: self._ensure_space_async(name, backend, guard.lease_token))

    def put(
        self,
        local_path: str | Path,
        space_name: str,
        *,
        remote_name: Optional[str] = None,
        tags: Optional[list[str]] = None,
        caption: Optional[str] = None,
        metadata: Optional[dict[str, Any]] = None,
        max_part_bytes_override: Optional[int] = None,
    ) -> dict[str, Any]:
        path = Path(local_path).resolve()
        if not path.is_file():
            raise FileNotFoundError(f"File not found: {path}")

        total_size = path.stat().st_size
        full_sha = sha256_file_slice(path)
        name = remote_name or path.name
        mime_type = mimetypes.guess_type(name)[0] or "application/octet-stream"

        async def do_put(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            space = await self._ensure_space_async(space_name, backend, guard.lease_token)
            live_limit = int(getattr(backend, "max_upload_bytes", 2097152000))
            max_part = min(live_limit, max_part_bytes_override) if max_part_bytes_override else live_limit
            # Do NOT split files <= live account limit!
            part_count = 1 if total_size <= max_part else math.ceil(total_size / max_part)

            init_res = self.api.init_file(
                {
                    "space": space["slug"],
                    "name": name,
                    "relative_path": name,
                    "caption": caption or f"{name} ({total_size} bytes)",
                    "mime_type": mime_type,
                    "total_size": total_size,
                    "sha256": full_sha,
                    "part_count": part_count,
                    "max_part_bytes": max_part,
                    "tags": tags or [],
                    "metadata": metadata or {},
                    "lease_token": guard.lease_token,
                }
            )
            file_rec = init_res["file"]
            file_id = file_rec["id"]
            already_parts = {int(p["part_index"]): p for p in init_res.get("uploaded_parts", [])}
            resume_state = file_rec.get("resume_state")

            for idx in range(part_count):
                if guard.should_abort():
                    raise LeaseLostError("LEASE_LOST", "Lease lost during upload; disconnected from Telegram.")
                if idx in already_parts:
                    continue
                offset = idx * max_part
                size = min(max_part, total_size - offset)
                part_sha = full_sha if part_count == 1 else sha256_file_slice(path, offset, size)
                tg_fname = name if part_count == 1 else f"{name}.part{idx + 1:03d}of{part_count:03d}"
                part_caption = (
                    caption or f"{name}"
                    if part_count == 1
                    else f"{name} — Part {idx + 1}/{part_count}"
                )

                def save_cp(state: dict[str, Any]) -> None:
                    try:
                        self.api.save_resume_state(file_id, guard.lease_token, {"part_index": idx, **state})
                    except Exception:
                        pass

                msg_id = await backend.upload_slice_to_message(
                    tg_channel_id=space["tg_channel_id"],
                    tg_access_hash=space.get("tg_access_hash"),
                    file_path=path,
                    byte_offset=offset,
                    byte_size=size,
                    tg_file_name=tg_fname,
                    caption=part_caption,
                    mime_type=mime_type,
                    should_abort=guard.should_abort,
                    resume_state=resume_state if (resume_state and resume_state.get("part_index") == idx) else None,
                    on_checkpoint=save_cp,
                )

                if guard.should_abort():
                    raise LeaseLostError("LEASE_LOST", "Lease lost after uploading part; disconnected.")

                self.api.record_part(
                    file_id,
                    {
                        "lease_token": guard.lease_token,
                        "part_index": idx,
                        "byte_offset": offset,
                        "byte_size": size,
                        "sha256": part_sha,
                        "tg_channel_id": space["tg_channel_id"],
                        "tg_message_id": msg_id,
                        "tg_file_name": tg_fname,
                    },
                )

            done = self.api.complete_file(file_id, guard.lease_token)
            return done

        return self._with_leased_backend(do_put)

    def get(self, file_id: str, out_path: str | Path) -> dict[str, Any]:
        dst = Path(out_path).resolve()
        dst.parent.mkdir(parents=True, exist_ok=True)
        meta = self.api.get_file(file_id)
        f = meta["file"]
        parts = sorted(meta["parts"], key=lambda p: int(p["part_index"]))

        if f["status"] != "ready":
            raise SaltVaultError("FILE_NOT_READY", f"File status is '{f['status']}', cannot download.")

        # Look up space access_hash if available
        spaces = self.api.list_spaces().get("spaces", [])
        space_map = {s["id"]: s for s in spaces}
        access_hash = (space_map.get(f["space_id"]) or {}).get("tg_access_hash")

        async def do_get(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            part_tmp_paths: list[Path] = []
            try:
                for p in parts:
                    if guard.should_abort():
                        raise LeaseLostError("LEASE_LOST", "Lease lost during download; disconnected.")
                    idx = int(p["part_index"])
                    expected_part_size = int(p["byte_size"])
                    part_path = dst.parent / f".{dst.name}.{file_id}.part{idx}.svpart"
                    part_tmp_paths.append(part_path)

                    resume_offset = 0
                    if part_path.exists():
                        cur_size = part_path.stat().st_size
                        if cur_size == expected_part_size:
                            # Already downloaded — verify checksum
                            if sha256_file_slice(part_path) == p["sha256"]:
                                continue
                            part_path.unlink()
                            resume_offset = 0
                        else:
                            resume_offset = cur_size

                    await backend.download_message_to_file(
                        tg_channel_id=p["tg_channel_id"],
                        tg_access_hash=access_hash,
                        tg_message_id=int(p["tg_message_id"]),
                        out_path=part_path,
                        expected_size=expected_part_size,
                        resume_offset=resume_offset,
                        should_abort=guard.should_abort,
                    )

                    got_part_sha = sha256_file_slice(part_path)
                    if got_part_sha != p["sha256"]:
                        part_path.unlink(missing_ok=True)
                        raise SaltVaultError(
                            "CHECKSUM_MISMATCH",
                            f"Part {idx} SHA-256 mismatch (expected {p['sha256'][:12]}, got {got_part_sha[:12]}).",
                        )

                # Assemble final file by streaming (no whole-file memory load)
                if len(part_tmp_paths) == 1:
                    os.replace(part_tmp_paths[0], dst)
                else:
                    with dst.open("wb") as out_fh:
                        for pp in part_tmp_paths:
                            with pp.open("rb") as in_fh:
                                while True:
                                    buf = in_fh.read(HASH_CHUNK)
                                    if not buf:
                                        break
                                    out_fh.write(buf)
                    for pp in part_tmp_paths:
                        pp.unlink(missing_ok=True)

                got_full_sha = sha256_file_slice(dst)
                if got_full_sha != f["sha256"]:
                    dst.unlink(missing_ok=True)
                    raise SaltVaultError(
                        "CHECKSUM_MISMATCH",
                        f"Full file SHA-256 mismatch (expected {f['sha256'][:12]}, got {got_full_sha[:12]}).",
                    )
                return {"file": f, "output_path": str(dst), "sha256": got_full_sha, "size": dst.stat().st_size}
            except LeaseLostError:
                raise

        return self._with_leased_backend(do_get)

    def rm(self, file_id: str) -> dict[str, Any]:
        req_res = self.api.request_delete(file_id)
        targets = req_res.get("delete_targets") or []
        if not targets:
            return {"id": file_id, "status": "delete_requested", "telegram_deleted": 0}

        spaces = {s["id"]: s for s in self.api.list_spaces().get("spaces", [])}
        file_meta = self.api.get_file(file_id).get("file", {})
        access_hash = (spaces.get(file_meta.get("space_id", "")) or {}).get("tg_access_hash")

        by_channel: dict[str, list[int]] = {}
        for t in targets:
            by_channel.setdefault(str(t["tg_channel_id"]), []).append(int(t["tg_message_id"]))

        async def do_rm(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            deleted = 0
            for ch_id, msg_ids in by_channel.items():
                await backend.delete_messages(ch_id, access_hash, msg_ids)
                deleted += len(msg_ids)
            self.api.confirm_delete(file_id, guard.lease_token)
            return {"id": file_id, "status": "deleted", "telegram_deleted": deleted}

        return self._with_leased_backend(do_rm)

    def process_pending_deletes(self) -> int:
        pending = self.api.get_pending_deletes()
        if not pending:
            return 0
        spaces = {s["id"]: s for s in self.api.list_spaces().get("spaces", [])}

        async def do_batch(backend: Any, guard: LeaseGuard) -> int:
            processed = 0
            for f in pending:
                if guard.should_abort():
                    raise LeaseLostError("LEASE_LOST", "Lease lost during delete batch.")
                access_hash = (spaces.get(f["space_id"]) or {}).get("tg_access_hash")
                by_channel: dict[str, list[int]] = {}
                for p in f.get("parts") or []:
                    by_channel.setdefault(str(p["tg_channel_id"]), []).append(int(p["tg_message_id"]))
                for ch_id, msg_ids in by_channel.items():
                    await backend.delete_messages(ch_id, access_hash, msg_ids)
                self.api.confirm_delete(f["id"], guard.lease_token)
                processed += 1
            return processed

        return int(self._with_leased_backend(do_batch))
