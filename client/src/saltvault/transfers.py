"""SaltVault high-level client (Round 2: per-tool channels + Telegram-resident index).

Key properties:
- Zero file rows in D1: index lives in each channel's pinned `index.json` + `SV1|` captions.
- Per-tool channel isolation: tool API key resolves to its own private Telegram channel automatically.
- Streaming disk I/O with bounded memory (safe for 1 GB - 2 GB+ files on phones/Colab/GHA).
- Code filenames (`sv_<id>.<ext>`) with compact machine-readable captions (`SV1|{...}`).
- Rename/move updates index.json + caption in place without re-uploading bytes.
- Infrequent heartbeats (default 120s on 300s lease) to minimize D1 writes.
- Checksum verification (SHA-256) and byte-offset download resume (`.svpart`).
"""

from __future__ import annotations

import asyncio
import hashlib
import json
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
from .tg_index import (
    LocalIndexCache,
    apply_add_file,
    apply_delete_file,
    apply_mkdir,
    apply_move_or_rename,
    commit_channel_index,
    encode_file_caption,
    generate_file_id,
    list_entries,
    load_channel_index,
    make_tg_code_name,
    normalize_folder_path,
    normalize_tags,
    rebuild_index_from_messages,
    search_entries,
)

HASH_CHUNK = 1024 * 1024  # 1 MB streaming buffer


def sha256_file_slice(path: Path, offset: int = 0, length: Optional[int] = None) -> str:
    h = hashlib.sha256()
    remaining = length
    with path.open("rb") as fh:
        if offset:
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
    """Keeps a single slot lease alive with infrequent heartbeats (minimizes D1 writes)."""

    def __init__(self, api: SaltVaultAPI, lease_token: str, ttl_sec: int, interval_sec: int = 120):
        self.api = api
        self.lease_token = lease_token
        self.ttl_sec = ttl_sec
        self.interval = max(15, min(interval_sec, max(15, ttl_sec // 2)))
        self._stop = threading.Event()
        self._lost = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self.lost_error: Optional[Exception] = None

    def start(self) -> None:
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

    def _run(self) -> None:
        while not self._stop.wait(self.interval):
            try:
                self.api.heartbeat(self.lease_token, ttl_sec=self.ttl_sec)
            except Exception as exc:
                self.lost_error = exc
                self._lost.set()
                return

    def stop(self) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=5)

    def should_abort(self) -> bool:
        return self._lost.is_set()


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
        self.index_cache = LocalIndexCache(config.state_dir / "index_cache", ttl_sec=config.index_cache_ttl_sec)

    def _make_backend(self, lease_resp: dict[str, Any]) -> Any:
        if self._backend_factory is not None:
            return self._backend_factory(lease_resp)
        session = lease_resp.get("session_string") or (lease_resp.get("lease") or {}).get("session_string") or ""
        if not session:
            raise SaltVaultError("NO_SESSION", "Worker did not return a decrypted session for this lease.")
        if not self.config.telegram_api_id or not self.config.telegram_api_hash:
            raise SaltVaultError(
                "MISSING_TELEGRAM_CREDENTIALS",
                "Set TELEGRAM_API_ID and TELEGRAM_API_HASH in your environment.",
            )
        return TelethonBackend(
            session_string=session,
            api_id=self.config.telegram_api_id,
            api_hash=self.config.telegram_api_hash,
            parallel_chunks=self.config.parallel_chunks,
        )

    def _acquire_lease(self, preferred_slot_id: Optional[str] = None, holder_label: Optional[str] = None) -> dict[str, Any]:
        deadline = time.time() + self.config.max_wait_for_slot_sec
        while True:
            st, body = self.api.lease_slot(
                ttl_sec=self.config.lease_ttl_sec,
                preferred_slot_id=preferred_slot_id,
                holder_label=holder_label,
                skip_session=self._backend_factory is not None,
            )
            if st == 200 and body.get("ok"):
                return body
            err = body.get("error") or {}
            code = str(err.get("code") or f"HTTP_{st}")
            retry_after = int(err.get("retry_after_sec") or 0)
            if st in (423, 429) and retry_after > 0 and time.time() + retry_after <= deadline:
                time.sleep(min(retry_after, 30))
                continue
            raise SaltVaultError(code, str(err.get("message") or "Could not acquire slot lease"), st, err)

    def _with_leased_backend(
        self,
        fn: Callable[[Any, LeaseGuard], Any],
        *,
        preferred_slot_id: Optional[str] = None,
    ) -> Any:
        lease_resp = self._acquire_lease(preferred_slot_id=preferred_slot_id)
        lease_obj = lease_resp.get("lease") if isinstance(lease_resp.get("lease"), dict) else lease_resp
        lease_token = lease_obj["lease_token"]
        lease = {**lease_obj, **lease_resp}
        guard = LeaseGuard(
            self.api,
            lease_token,
            self.config.lease_ttl_sec,
            interval_sec=self.config.heartbeat_interval_sec,
        )
        backend = self._make_backend(lease)

        async def runner() -> Any:
            await backend.connect()
            guard.start()
            try:
                return await fn(backend, guard)
            except FloodWaitSignal as fw:
                try:
                    self.api.report_flood_wait(lease_token, fw.seconds, "MTProto FLOOD_WAIT")
                except Exception:
                    pass
                raise SaltVaultError(
                    "FLOOD_WAIT",
                    f"Telegram requested wait of {fw.seconds}s.",
                    429,
                    {"seconds": fw.seconds},
                ) from fw
            finally:
                guard.stop()
                await backend.disconnect()
                try:
                    self.api.release_slot(lease_token)
                except Exception:
                    pass

        return asyncio.run(runner())

    def _resolve_space_name(self, space: Optional[str]) -> Optional[str]:
        if space and space.strip():
            return space.strip()
        if self.config.default_space:
            return self.config.default_space
        return None

    async def _ensure_space_async(self, backend: Any, guard: LeaseGuard, name: Optional[str]) -> dict[str, Any]:
        target_name = self._resolve_space_name(name)
        while True:
            if guard.should_abort():
                raise LeaseLostError("LEASE_LOST", "Lease lost while ensuring tool channel.")
            res = self.api.ensure_space(target_name, guard.lease_token)
            action = res.get("action")
            if action == "existing":
                return res["space"]
            if action == "wait":
                await asyncio.sleep(max(1, int(res.get("retry_after_sec") or 2)))
                continue
            if action == "create":
                space = res["space"]
                try:
                    title = f"SaltVault — {space['name']}"
                    ch = await backend.create_private_channel(title=title)
                    reg = self.api.register_space(
                        space_id=space["id"],
                        lease_token=guard.lease_token,
                        tg_channel_id=ch["tg_channel_id"],
                        tg_access_hash=ch.get("tg_access_hash"),
                        tg_title=ch.get("tg_title") or title,
                        tg_kind=ch.get("tg_kind") or "channel",
                    )
                    return reg["space"]
                except Exception as exc:
                    self.api.fail_space(space["id"], guard.lease_token, str(exc), refund_cap=True)
                    raise
            raise SaltVaultError("SPACE_ENSURE_ERROR", f"Unexpected ensure action: {action}")

    def _get_ready_space(self, space: Optional[str]) -> Optional[dict[str, Any]]:
        """Look up an existing ready channel accessible to this API key without leasing a slot."""
        res = self.api.list_spaces()
        spaces = [s for s in res.get("spaces", []) if s.get("status") == "ready" and s.get("tg_channel_id")]
        if not spaces:
            return None
        target = self._resolve_space_name(space)
        if not target:
            return spaces[0]
        slug = target.strip().lower()
        for s in spaces:
            if s.get("slug", "").lower() == slug or s.get("id", "").lower() == slug or s.get("name", "").lower() == slug:
                return s
        # If caller explicitly asked for a space not returned by Worker, check access via ensure or raise
        raise SaltVaultError(
            "FORBIDDEN_OR_MISSING_SPACE",
            f"Channel '{target}' not found or not accessible with this API key.",
            403,
        )

    def _checkpoint_path(self, key: str) -> Path:
        self.config.state_dir.mkdir(parents=True, exist_ok=True)
        safe = "".join(c for c in key if c.isalnum() or c in "-_.")[:80]
        return self.config.state_dir / f"up_{safe}.json"

    def _load_checkpoint(self, path: Path) -> Optional[dict[str, Any]]:
        if not path.exists():
            return None
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            return None

    def _save_checkpoint(self, path: Path, data: dict[str, Any]) -> None:
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, separators=(",", ":")), encoding="utf-8")
        os.replace(tmp, path)

    # --- Public operations ---

    def ensure_space(self, name: Optional[str] = None) -> dict[str, Any]:
        return self._with_leased_backend(lambda b, g: self._ensure_space_async(b, g, name))

    def put(
        self,
        local_path: str | Path,
        *,
        space: Optional[str] = None,
        folder: str = "/",
        remote_name: Optional[str] = None,
        tags: Optional[list[str]] = None,
        note: Optional[str] = None,
    ) -> dict[str, Any]:
        path = Path(local_path).resolve()
        if not path.is_file():
            raise FileNotFoundError(f"File not found: {path}")

        total_size = path.stat().st_size
        name = (remote_name or path.name).strip()
        if not name or "/" in name:
            raise ValueError("Remote filename cannot be empty or contain '/'.")
        norm_folder = normalize_folder_path(folder)
        norm_tags = normalize_tags(tags)
        mime_type = mimetypes.guess_type(name)[0] or "application/octet-stream"
        full_sha = sha256_file_slice(path)

        async def do_put(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            # Automatically create/reuse this tool's private channel on first use
            sp = await self._ensure_space_async(backend, guard, space)
            ch_id = str(sp["tg_channel_id"])
            access_hash = sp.get("tg_access_hash")
            tool_slug = str(sp["slug"])

            # Load current max upload bytes from live Telegram account limit
            max_part_bytes = int(getattr(backend, "max_upload_bytes", 2097152000))
            part_count = max(1, math.ceil(total_size / max_part_bytes)) if total_size > 0 else 1

            # Local resume checkpoint keyed by channel + sha256 + total_size
            cp_file = self._checkpoint_path(f"{ch_id}_{full_sha[:16]}_{total_size}")
            cp = self._load_checkpoint(cp_file) or {}
            file_id = cp.get("file_id") or generate_file_id()
            uploaded_parts: dict[int, dict[str, Any]] = {
                int(p["idx"]): p for p in cp.get("uploaded_parts", []) if isinstance(p, dict)
            }
            now = int(time.time())

            for idx in range(part_count):
                if guard.should_abort():
                    raise LeaseLostError("LEASE_LOST", "Lease lost before uploading part; disconnected.")
                if idx in uploaded_parts:
                    continue
                offset = idx * max_part_bytes
                size = min(max_part_bytes, total_size - offset)
                part_sha = full_sha if part_count == 1 else sha256_file_slice(path, offset, size)
                tg_fname = make_tg_code_name(file_id, name, idx, part_count)
                part_tuple = (idx, part_count, offset, size, part_sha) if part_count > 1 else None
                caption = encode_file_caption(
                    file_id=file_id,
                    name=name,
                    path=norm_folder,
                    size=total_size,
                    sha256=full_sha,
                    tags=norm_tags,
                    updated_at=now,
                    mime=mime_type,
                    note=note,
                    part=part_tuple,
                )

                def save_chunk_cp(chunk_state: dict[str, Any]) -> None:
                    try:
                        self._save_checkpoint(
                            cp_file,
                            {
                                "file_id": file_id,
                                "uploaded_parts": list(uploaded_parts.values()),
                                "in_progress": {"idx": idx, **chunk_state},
                            },
                        )
                    except Exception:
                        pass

                msg_id = await backend.upload_slice_to_message(
                    tg_channel_id=ch_id,
                    tg_access_hash=access_hash,
                    file_path=path,
                    byte_offset=offset,
                    byte_size=size,
                    tg_file_name=tg_fname,
                    caption=caption,
                    mime_type=mime_type,
                    should_abort=guard.should_abort,
                    resume_state=(cp.get("in_progress") if cp.get("in_progress", {}).get("idx") == idx else None),
                    on_checkpoint=save_chunk_cp,
                )
                uploaded_parts[idx] = {
                    "idx": idx,
                    "msg_id": int(msg_id),
                    "off": offset,
                    "size": size,
                    "sha256": part_sha,
                }
                self._save_checkpoint(
                    cp_file,
                    {"file_id": file_id, "uploaded_parts": [uploaded_parts[k] for k in sorted(uploaded_parts)]},
                )

            ordered_parts = [uploaded_parts[i] for i in range(part_count)]
            entry = {
                "id": file_id,
                "name": name,
                "path": norm_folder,
                "tg_name": make_tg_code_name(file_id, name, 0, 1) if part_count == 1 else f"sv_{file_id[2:]}.multi",
                "size": total_size,
                "sha256": full_sha,
                "mime": mime_type,
                "tags": norm_tags,
                "note": (note or "").strip()[:240],
                "part_count": part_count,
                "parts": ordered_parts,
                "created_at": now,
                "updated_at": now,
            }

            snap = await commit_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                mutate_fn=lambda idx_doc: apply_add_file(idx_doc, entry),
                cache=self.index_cache,
            )
            cp_file.unlink(missing_ok=True)
            return {
                "ok": True,
                "space": sp,
                "file": entry,
                "index_rev": snap.index["rev"],
                "index_msg_id": snap.msg_id,
            }

        return self._with_leased_backend(do_put)

    def ls(
        self,
        *,
        space: Optional[str] = None,
        folder: Optional[str] = None,
        recursive: bool = False,
        refresh: bool = False,
    ) -> dict[str, Any]:
        sp = self._get_ready_space(space)
        if sp is None:
            return {"ok": True, "space": None, "path": normalize_folder_path(folder), "folders": [], "files": [], "rev": 0}
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])

        if not refresh:
            cached = self.index_cache.load(ch_id)
            if cached is not None:
                listing = list_entries(cached.index, folder=folder, recursive=recursive)
                return {"ok": True, "space": sp, "rev": cached.index["rev"], "from_cache": True, **listing}

        async def do_ls(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            snap = await load_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                cache=self.index_cache,
                use_cache=not refresh,
            )
            listing = list_entries(snap.index, folder=folder, recursive=recursive)
            return {"ok": True, "space": sp, "rev": snap.index["rev"], "from_cache": snap.from_cache, **listing}

        return self._with_leased_backend(do_ls)

    def search(
        self,
        query: str = "",
        *,
        space: Optional[str] = None,
        folder: Optional[str] = None,
        tag: Optional[str] = None,
        limit: int = 100,
        refresh: bool = False,
    ) -> dict[str, Any]:
        sp = self._get_ready_space(space)
        if sp is None:
            return {"ok": True, "space": None, "files": [], "rev": 0}
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])

        if not refresh:
            cached = self.index_cache.load(ch_id)
            if cached is not None:
                hits = search_entries(cached.index, query=query, folder=folder, tag=tag, limit=limit)
                return {"ok": True, "space": sp, "rev": cached.index["rev"], "from_cache": True, "files": hits}

        async def do_search(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            snap = await load_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                cache=self.index_cache,
                use_cache=not refresh,
            )
            hits = search_entries(snap.index, query=query, folder=folder, tag=tag, limit=limit)
            return {"ok": True, "space": sp, "rev": snap.index["rev"], "from_cache": snap.from_cache, "files": hits}

        return self._with_leased_backend(do_search)

    def get(
        self,
        file_id: str,
        out_path: str | Path,
        *,
        space: Optional[str] = None,
    ) -> dict[str, Any]:
        dst = Path(out_path).resolve()
        dst.parent.mkdir(parents=True, exist_ok=True)
        sp = self._get_ready_space(space)
        if sp is None:
            raise SaltVaultError("NO_SPACE", "No tool channel exists yet.", 404)
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])

        async def do_get(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            snap = await load_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                cache=self.index_cache,
                use_cache=True,
            )
            entry = snap.index.get("files", {}).get(file_id)
            if not entry:
                # Try one fresh remote read in case cache is stale
                snap = await load_channel_index(
                    backend,
                    channel_id=ch_id,
                    access_hash=access_hash,
                    tool=tool_slug,
                    cache=self.index_cache,
                    use_cache=False,
                )
                entry = snap.index.get("files", {}).get(file_id)
            if not entry:
                raise SaltVaultError("FILE_NOT_FOUND", f"File '{file_id}' not found in channel index.", 404)

            parts = sorted(entry["parts"], key=lambda p: int(p["idx"]))
            part_tmp_paths: list[Path] = []
            for p in parts:
                if guard.should_abort():
                    raise LeaseLostError("LEASE_LOST", "Lease lost during download; disconnected.")
                idx = int(p["idx"])
                expected_part_size = int(p["size"])
                part_path = dst.parent / f".{dst.name}.{file_id}.part{idx}.svpart"
                part_tmp_paths.append(part_path)
                resume_offset = 0
                if part_path.exists():
                    cur_size = part_path.stat().st_size
                    if cur_size == expected_part_size:
                        if sha256_file_slice(part_path) == p["sha256"]:
                            continue
                        part_path.unlink()
                    elif cur_size < expected_part_size:
                        resume_offset = cur_size
                    else:
                        part_path.unlink()

                await backend.download_message_to_file(
                    tg_channel_id=ch_id,
                    tg_access_hash=access_hash,
                    tg_message_id=int(p["msg_id"]),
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
            if got_full_sha != entry["sha256"]:
                dst.unlink(missing_ok=True)
                raise SaltVaultError(
                    "CHECKSUM_MISMATCH",
                    f"Full file SHA-256 mismatch (expected {entry['sha256'][:12]}, got {got_full_sha[:12]}).",
                )
            return {
                "ok": True,
                "file": entry,
                "output_path": str(dst),
                "sha256": got_full_sha,
                "size": dst.stat().st_size,
            }

        return self._with_leased_backend(do_get)

    def mv(
        self,
        file_id: str,
        *,
        space: Optional[str] = None,
        new_name: Optional[str] = None,
        new_folder: Optional[str] = None,
        new_tags: Optional[list[str]] = None,
        new_note: Optional[str] = None,
    ) -> dict[str, Any]:
        """Rename, move, or retag a file by updating caption + index.json (zero re-upload)."""
        sp = self._get_ready_space(space)
        if sp is None:
            raise SaltVaultError("NO_SPACE", "No tool channel exists yet.", 404)
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])

        async def do_mv(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            now = int(time.time())
            snap = await commit_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                mutate_fn=lambda idx_doc: apply_move_or_rename(
                    idx_doc,
                    file_id,
                    new_name=new_name,
                    new_path=new_folder,
                    new_tags=new_tags,
                    new_note=new_note,
                    now=now,
                ),
                cache=self.index_cache,
            )
            updated = snap.index["files"][file_id]
            parts = updated.get("parts", [])
            part_count = int(updated.get("part_count") or len(parts) or 1)
            for p in parts:
                part_tuple = (
                    (int(p["idx"]), part_count, int(p["off"]), int(p["size"]), str(p["sha256"]))
                    if part_count > 1
                    else None
                )
                cap = encode_file_caption(
                    file_id=file_id,
                    name=updated["name"],
                    path=updated["path"],
                    size=int(updated["size"]),
                    sha256=updated["sha256"],
                    tags=updated.get("tags"),
                    updated_at=int(updated["updated_at"]),
                    mime=updated.get("mime"),
                    note=updated.get("note"),
                    part=part_tuple,
                )
                await backend.edit_message_caption(ch_id, access_hash, int(p["msg_id"]), cap)
            return {"ok": True, "file": updated, "index_rev": snap.index["rev"]}

        return self._with_leased_backend(do_mv)

    def mkdir(self, folder_path: str, *, space: Optional[str] = None) -> dict[str, Any]:
        sp = self._get_ready_space(space)
        if sp is None:
            raise SaltVaultError("NO_SPACE", "No tool channel exists yet.", 404)
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])
        norm = normalize_folder_path(folder_path)

        async def do_mkdir(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            snap = await commit_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                mutate_fn=lambda idx_doc: apply_mkdir(idx_doc, norm),
                cache=self.index_cache,
            )
            return {"ok": True, "path": norm, "folders": snap.index["folders"], "index_rev": snap.index["rev"]}

        return self._with_leased_backend(do_mkdir)

    def rm(self, file_id: str, *, space: Optional[str] = None) -> dict[str, Any]:
        sp = self._get_ready_space(space)
        if sp is None:
            raise SaltVaultError("NO_SPACE", "No tool channel exists yet.", 404)
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])

        async def do_rm(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            snap = await load_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                cache=self.index_cache,
                use_cache=False,
            )
            entry = snap.index.get("files", {}).get(file_id)
            if not entry:
                raise SaltVaultError("FILE_NOT_FOUND", f"File '{file_id}' not found in channel index.", 404)
            msg_ids = [int(p["msg_id"]) for p in entry.get("parts", [])]
            if msg_ids:
                await backend.delete_messages(ch_id, access_hash, msg_ids)
            updated_snap = await commit_channel_index(
                backend,
                channel_id=ch_id,
                access_hash=access_hash,
                tool=tool_slug,
                mutate_fn=lambda idx_doc: apply_delete_file(idx_doc, file_id),
                cache=self.index_cache,
            )
            return {
                "ok": True,
                "id": file_id,
                "status": "deleted",
                "telegram_deleted": len(msg_ids),
                "index_rev": updated_snap.index["rev"],
            }

        return self._with_leased_backend(do_rm)

    def rebuild_index(self, *, space: Optional[str] = None) -> dict[str, Any]:
        """Reconstruct a channel's pinned index.json from SV1| message captions."""
        sp = self._get_ready_space(space)
        if sp is None:
            raise SaltVaultError("NO_SPACE", "No tool channel exists yet.", 404)
        ch_id = str(sp["tg_channel_id"])
        access_hash = sp.get("tg_access_hash")
        tool_slug = str(sp["slug"])

        async def do_rebuild(backend: Any, guard: LeaseGuard) -> dict[str, Any]:
            messages = await backend.list_channel_messages(ch_id, access_hash)
            rebuilt, stats = rebuild_index_from_messages(messages, channel_id=ch_id, tool=tool_slug)
            # Upload new rebuilt index directly (even if existing pinned index is corrupt)
            from .tg_index import INDEX_FILE_NAME, encode_index_caption, serialize_index_bytes

            raw = serialize_index_bytes(rebuilt)
            cap = encode_index_caption(rebuilt["rev"], ch_id, tool_slug, rebuilt["updated_at"])
            new_msg_id = await backend.upload_index_document(
                tg_channel_id=ch_id,
                tg_access_hash=access_hash,
                content_bytes=raw,
                file_name=INDEX_FILE_NAME,
                caption=cap,
            )
            await backend.pin_message(ch_id, access_hash, new_msg_id)
            to_delete = [int(mid) for mid in stats["old_index_msg_ids"] if int(mid) != int(new_msg_id)]
            if to_delete:
                try:
                    await backend.delete_messages(ch_id, access_hash, to_delete)
                except Exception:
                    pass
            self.index_cache.save(ch_id, rebuilt, new_msg_id)
            return {
                "ok": True,
                "space": sp,
                "index_rev": rebuilt["rev"],
                "index_msg_id": new_msg_id,
                **stats,
            }

        return self._with_leased_backend(do_rebuild)
