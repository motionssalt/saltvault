"""Telegram-resident SaltVault index (v1).

Stores the file & folder catalog inside each private Telegram channel as:
  1. Compact machine-readable `SV1|{...}` captions on every file message
     (so `rebuild-index` can reconstruct the whole index without D1).
  2. One pinned `index.json` document per channel (`SVIDX1|{...}` caption),
     updated atomically-enough via upload -> pin -> delete old.

Shared format documented in docs/INDEX_FORMAT.md.
"""

from __future__ import annotations

import copy
import json
import os
import tempfile
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Optional

INDEX_VERSION = 1
CAPTION_PREFIX = "SV1|"
INDEX_CAPTION_PREFIX = "SVIDX1|"
INDEX_FILE_NAME = "index.json"
MAX_CAPTION_UNITS = 1024  # Telegram non-Premium caption limit (UTF-16 code units)
TOMBSTONE_TTL_SEC = 30 * 24 * 3600  # 30 days


class IndexErrorBase(RuntimeError):
    """Base error for Telegram index failures."""


class IndexCorruptError(IndexErrorBase):
    """Raised when a pinned index.json cannot be parsed or fails validation."""


class IndexConflictError(IndexErrorBase):
    """Raised when concurrent index revisions exhaust retry attempts."""


def _utf16_len(s: str) -> int:
    return len(s.encode("utf-16-le")) // 2


def normalize_folder_path(raw: Optional[str]) -> str:
    """Normalize a logical folder path inside a channel (root is '/')."""
    if not raw:
        return "/"
    s = str(raw).replace("\\", "/").strip()
    if not s or s == ".":
        return "/"
    parts = [p.strip() for p in s.split("/") if p.strip() and p.strip() != "."]
    cleaned: list[str] = []
    for p in parts:
        if p == "..":
            if cleaned:
                cleaned.pop()
            continue
        cleaned.append(p[:120])
    return "/" + "/".join(cleaned) if cleaned else "/"


def expand_parent_folders(path: str) -> list[str]:
    norm = normalize_folder_path(path)
    if norm == "/":
        return []
    parts = norm.strip("/").split("/")
    out: list[str] = []
    cur = ""
    for p in parts:
        cur = f"{cur}/{p}"
        out.append(cur)
    return out


def normalize_tags(tags: Optional[list[str]]) -> list[str]:
    if not tags:
        return []
    seen: set[str] = set()
    out: list[str] = []
    for t in tags:
        clean = str(t).strip().lower()[:40]
        if clean and clean not in seen:
            seen.add(clean)
            out.append(clean)
    return out[:24]


def generate_file_id() -> str:
    return f"f_{uuid.uuid4().hex[:16]}"


def make_tg_code_name(
    file_id: str,
    original_name: str,
    part_index: int = 0,
    part_count: int = 1,
) -> str:
    """Return compact code filename stored in Telegram, e.g. sv_<hex>.<ext>."""
    short = file_id[2:] if file_id.startswith("f_") else file_id
    short = "".join(c for c in short if c.isalnum())[:24] or uuid.uuid4().hex[:12]
    suffix = Path(original_name).suffix.lower()
    if suffix and (len(suffix) > 12 or not suffix[1:].isalnum()):
        suffix = ""
    if part_count <= 1:
        return f"sv_{short}{suffix}"
    return f"sv_{short}.p{part_index + 1:03d}of{part_count:03d}{suffix}"


def _truncate_name_preserve_ext(name: str, max_units: int) -> str:
    if max_units <= 4:
        return name[:max(1, max_units)]
    if _utf16_len(name) <= max_units:
        return name
    ext = Path(name).suffix
    if ext and _utf16_len(ext) < max_units - 2:
        stem = name[: -len(ext)]
        budget = max_units - _utf16_len(ext) - 1
        while stem and _utf16_len(stem) > budget:
            stem = stem[:-1]
        return f"{stem}~{ext}"
    out = name
    while out and _utf16_len(out) > max_units - 1:
        out = out[:-1]
    return f"{out}~"


def encode_file_caption(
    *,
    file_id: str,
    name: str,
    path: str,
    size: int,
    sha256: str,
    tags: Optional[list[str]] = None,
    updated_at: Optional[int] = None,
    mime: Optional[str] = None,
    note: Optional[str] = None,
    part: Optional[tuple[int, int, int, int, str]] = None,
) -> str:
    """Encode compact SV1|{...} caption guaranteed to fit Telegram's 1024-unit cap."""
    norm_path = normalize_folder_path(path)
    norm_tags = normalize_tags(tags)
    payload: dict[str, Any] = {
        "id": file_id,
        "n": name.strip() or "file",
        "p": norm_path,
        "s": int(size),
        "h": sha256.lower(),
        "m": int(updated_at if updated_at is not None else time.time()),
    }
    if norm_tags:
        payload["t"] = norm_tags
    if mime and mime != "application/octet-stream":
        payload["mt"] = mime[:80]
    if note:
        payload["note"] = note.strip()[:240]
    if part is not None:
        p_idx, p_cnt, p_off, p_size, p_sha = part
        payload["pt"] = [int(p_idx), int(p_cnt), int(p_off), int(p_size), str(p_sha).lower()]

    def dump(obj: dict[str, Any]) -> str:
        return CAPTION_PREFIX + json.dumps(obj, separators=(",", ":"), ensure_ascii=False)

    encoded = dump(payload)
    if _utf16_len(encoded) <= MAX_CAPTION_UNITS:
        return encoded

    # 1. Trim/drop optional note
    if "note" in payload:
        payload.pop("note", None)
        encoded = dump(payload)
        if _utf16_len(encoded) <= MAX_CAPTION_UNITS:
            return encoded

    # 2. Drop trailing tags
    while payload.get("t"):
        payload["t"].pop()
        if not payload["t"]:
            payload.pop("t", None)
        encoded = dump(payload)
        if _utf16_len(encoded) <= MAX_CAPTION_UNITS:
            return encoded

    # 3. Drop optional mime
    if "mt" in payload:
        payload.pop("mt", None)
        encoded = dump(payload)
        if _utf16_len(encoded) <= MAX_CAPTION_UNITS:
            return encoded

    # 4. Trim display filename preserving extension
    for max_name in (160, 96, 64, 32, 16):
        payload["n"] = _truncate_name_preserve_ext(name.strip() or "file", max_name)
        encoded = dump(payload)
        if _utf16_len(encoded) <= MAX_CAPTION_UNITS:
            return encoded

    # 5. Trim folder path as last resort (still valid JSON)
    payload["p"] = "/" + payload["p"].strip("/")[:200]
    encoded = dump(payload)
    if _utf16_len(encoded) > MAX_CAPTION_UNITS:
        payload["p"] = "/"
        payload["n"] = _truncate_name_preserve_ext(name.strip() or "file", 16)
        encoded = dump(payload)
    return encoded


def decode_file_caption(caption: Optional[str]) -> Optional[dict[str, Any]]:
    """Parse an SV1|{...} caption into a normalized metadata dict, or None if unrelated/invalid."""
    if not caption or not caption.startswith(CAPTION_PREFIX):
        return None
    raw = caption[len(CAPTION_PREFIX) :].strip()
    try:
        data = json.loads(raw)
    except Exception:
        return None
    if not isinstance(data, dict):
        return None
    file_id = data.get("id")
    name = data.get("n")
    size = data.get("s")
    sha = data.get("h")
    if not (isinstance(file_id, str) and file_id and isinstance(name, str) and name):
        return None
    if not (isinstance(size, int) and size >= 0 and isinstance(sha, str) and len(sha) == 64):
        return None
    part_info = None
    pt = data.get("pt")
    if isinstance(pt, list) and len(pt) == 5:
        try:
            part_info = {
                "idx": int(pt[0]),
                "count": int(pt[1]),
                "off": int(pt[2]),
                "size": int(pt[3]),
                "sha256": str(pt[4]).lower(),
            }
        except Exception:
            return None
    return {
        "id": file_id,
        "name": name,
        "path": normalize_folder_path(data.get("p", "/")),
        "size": int(size),
        "sha256": sha.lower(),
        "tags": normalize_tags(data.get("t") if isinstance(data.get("t"), list) else []),
        "mime": str(data.get("mt") or "application/octet-stream"),
        "note": str(data.get("note") or ""),
        "updated_at": int(data.get("m") or 0),
        "part": part_info,
    }


def encode_index_caption(rev: int, channel_id: str, tool: str, updated_at: int) -> str:
    return INDEX_CAPTION_PREFIX + json.dumps(
        {"rev": int(rev), "ch": str(channel_id), "tool": str(tool)[:64], "u": int(updated_at)},
        separators=(",", ":"),
    )


def decode_index_caption(caption: Optional[str]) -> Optional[dict[str, Any]]:
    if not caption or not caption.startswith(INDEX_CAPTION_PREFIX):
        return None
    try:
        data = json.loads(caption[len(INDEX_CAPTION_PREFIX) :].strip())
    except Exception:
        return None
    if not isinstance(data, dict) or "rev" not in data:
        return None
    return data


def empty_index(channel_id: str, tool: str) -> dict[str, Any]:
    return {
        "v": INDEX_VERSION,
        "rev": 0,
        "channel_id": str(channel_id),
        "tool": str(tool),
        "updated_at": 0,
        "folders": [],
        "files": {},
        "tombstones": {},
    }


def validate_index(data: Any, channel_id: str = "") -> dict[str, Any]:
    if not isinstance(data, dict):
        raise IndexCorruptError("Index JSON root is not an object.")
    if data.get("v") != INDEX_VERSION:
        raise IndexCorruptError(f"Unsupported index version: {data.get('v')!r}")
    rev = data.get("rev")
    if not isinstance(rev, int) or rev < 0:
        raise IndexCorruptError(f"Invalid index revision: {rev!r}")
    files = data.get("files")
    if not isinstance(files, dict):
        raise IndexCorruptError("Index missing 'files' map.")
    folders = data.get("folders", [])
    if not isinstance(folders, list):
        raise IndexCorruptError("Index 'folders' must be a list.")
    tombstones = data.get("tombstones", {})
    if not isinstance(tombstones, dict):
        tombstones = {}
    return {
        "v": INDEX_VERSION,
        "rev": rev,
        "channel_id": str(data.get("channel_id") or channel_id),
        "tool": str(data.get("tool") or ""),
        "updated_at": int(data.get("updated_at") or 0),
        "folders": sorted({normalize_folder_path(f) for f in folders if normalize_folder_path(f) != "/"}),
        "files": copy.deepcopy(files),
        "tombstones": {str(k): int(v) for k, v in tombstones.items() if isinstance(v, (int, float))},
    }


def parse_index_bytes(raw: bytes, channel_id: str = "") -> dict[str, Any]:
    try:
        parsed = json.loads(raw.decode("utf-8"))
    except Exception as exc:
        raise IndexCorruptError(f"Corrupt index.json bytes: {exc}") from exc
    return validate_index(parsed, channel_id=channel_id)


def serialize_index_bytes(index: dict[str, Any]) -> bytes:
    return json.dumps(index, separators=(",", ":"), sort_keys=True, ensure_ascii=False).encode("utf-8")


def _ensure_folders(index: dict[str, Any], path: str) -> None:
    existing = set(index.setdefault("folders", []))
    for parent in expand_parent_folders(path):
        existing.add(parent)
    index["folders"] = sorted(existing)


def apply_add_file(index: dict[str, Any], entry: dict[str, Any]) -> dict[str, Any]:
    out = copy.deepcopy(index)
    fid = entry["id"]
    out.setdefault("tombstones", {}).pop(fid, None)
    clean_entry = copy.deepcopy(entry)
    clean_entry["path"] = normalize_folder_path(clean_entry.get("path", "/"))
    clean_entry["tags"] = normalize_tags(clean_entry.get("tags"))
    out.setdefault("files", {})[fid] = clean_entry
    _ensure_folders(out, clean_entry["path"])
    return out


def apply_move_or_rename(
    index: dict[str, Any],
    file_id: str,
    *,
    new_name: Optional[str] = None,
    new_path: Optional[str] = None,
    new_tags: Optional[list[str]] = None,
    new_note: Optional[str] = None,
    now: Optional[int] = None,
) -> dict[str, Any]:
    out = copy.deepcopy(index)
    entry = out.get("files", {}).get(file_id)
    if not entry:
        raise KeyError(f"File not found in index: {file_id}")
    if new_name is not None:
        cleaned = new_name.strip()
        if not cleaned or "/" in cleaned:
            raise ValueError("Invalid filename (cannot be empty or contain '/').")
        entry["name"] = cleaned
    if new_path is not None:
        norm = normalize_folder_path(new_path)
        entry["path"] = norm
        _ensure_folders(out, norm)
    if new_tags is not None:
        entry["tags"] = normalize_tags(new_tags)
    if new_note is not None:
        entry["note"] = new_note.strip()[:240]
    entry["updated_at"] = int(now if now is not None else time.time())
    return out


def apply_delete_file(index: dict[str, Any], file_id: str, now: Optional[int] = None) -> dict[str, Any]:
    out = copy.deepcopy(index)
    ts = int(now if now is not None else time.time())
    out.get("files", {}).pop(file_id, None)
    out.setdefault("tombstones", {})[file_id] = ts
    # Prune very old tombstones to keep index.json compact
    cutoff = ts - TOMBSTONE_TTL_SEC
    out["tombstones"] = {k: v for k, v in out["tombstones"].items() if v >= cutoff}
    return out


def apply_mkdir(index: dict[str, Any], folder_path: str) -> dict[str, Any]:
    out = copy.deepcopy(index)
    norm = normalize_folder_path(folder_path)
    if norm == "/":
        return out
    _ensure_folders(out, norm)
    return out


def merge_indexes(remote: dict[str, Any], local: dict[str, Any], now: Optional[int] = None) -> dict[str, Any]:
    """Safely merge two index snapshots without losing additions or resurrecting deletes."""
    ts = int(now if now is not None else time.time())
    tombstones: dict[str, int] = {}
    for src in (remote.get("tombstones", {}), local.get("tombstones", {})):
        for fid, d_ts in src.items():
            tombstones[fid] = max(tombstones.get(fid, 0), int(d_ts))

    files: dict[str, Any] = {}
    all_ids = set(remote.get("files", {}).keys()) | set(local.get("files", {}).keys())
    for fid in all_ids:
        r_entry = remote.get("files", {}).get(fid)
        l_entry = local.get("files", {}).get(fid)
        cand = None
        if r_entry and l_entry:
            cand = (
                copy.deepcopy(l_entry)
                if int(l_entry.get("updated_at") or 0) >= int(r_entry.get("updated_at") or 0)
                else copy.deepcopy(r_entry)
            )
        elif l_entry:
            cand = copy.deepcopy(l_entry)
        elif r_entry:
            cand = copy.deepcopy(r_entry)
        if cand is None:
            continue
        del_ts = tombstones.get(fid)
        entry_ts = int(cand.get("updated_at") or cand.get("created_at") or 0)
        if del_ts is not None and del_ts >= entry_ts:
            continue
        files[fid] = cand

    folders = set(remote.get("folders", [])) | set(local.get("folders", []))
    for entry in files.values():
        for parent in expand_parent_folders(entry.get("path", "/")):
            folders.add(parent)

    cutoff = ts - TOMBSTONE_TTL_SEC
    pruned_tombs = {k: v for k, v in tombstones.items() if v >= cutoff}
    return {
        "v": INDEX_VERSION,
        "rev": max(int(remote.get("rev", 0)), int(local.get("rev", 0))) + 1,
        "channel_id": str(remote.get("channel_id") or local.get("channel_id") or ""),
        "tool": str(remote.get("tool") or local.get("tool") or ""),
        "updated_at": ts,
        "folders": sorted(f for f in folders if f != "/"),
        "files": files,
        "tombstones": pruned_tombs,
    }


def list_entries(
    index: dict[str, Any],
    *,
    folder: Optional[str] = None,
    recursive: bool = False,
) -> dict[str, Any]:
    """List subfolders and files inside a folder path."""
    target = normalize_folder_path(folder) if folder is not None else "/"
    prefix = "/" if target == "/" else target + "/"

    files: list[dict[str, Any]] = []
    for entry in index.get("files", {}).values():
        ep = normalize_folder_path(entry.get("path", "/"))
        if folder is None or recursive:
            if target == "/" or ep == target or ep.startswith(prefix):
                files.append(entry)
        else:
            if ep == target:
                files.append(entry)
    files.sort(key=lambda e: (int(e.get("updated_at") or e.get("created_at") or 0), e.get("name", "")), reverse=True)

    subfolders: set[str] = set()
    for fpath in index.get("folders", []):
        nf = normalize_folder_path(fpath)
        if target == "/":
            top = nf.strip("/").split("/")[0]
            if top:
                subfolders.add("/" + top)
        elif nf.startswith(prefix):
            rest = nf[len(prefix) :]
            if rest:
                child = rest.split("/")[0]
                subfolders.add(prefix + child)
    return {
        "path": target,
        "folders": sorted(subfolders),
        "files": files,
    }


def search_entries(
    index: dict[str, Any],
    *,
    query: str = "",
    folder: Optional[str] = None,
    tag: Optional[str] = None,
    limit: int = 100,
) -> list[dict[str, Any]]:
    q = query.strip().lower()
    t = tag.strip().lower() if tag else ""
    target = normalize_folder_path(folder) if folder else None
    prefix = "/" if (not target or target == "/") else target + "/"

    results: list[dict[str, Any]] = []
    for entry in index.get("files", {}).values():
        ep = normalize_folder_path(entry.get("path", "/"))
        if target and target != "/" and ep != target and not ep.startswith(prefix):
            continue
        tags = [str(x).lower() for x in entry.get("tags", [])]
        if t and t not in tags:
            continue
        if q:
            haystack = " ".join(
                [
                    str(entry.get("name", "")),
                    ep,
                    str(entry.get("id", "")),
                    str(entry.get("note", "")),
                    " ".join(tags),
                ]
            ).lower()
            if q not in haystack:
                continue
        results.append(entry)
    results.sort(key=lambda e: int(e.get("updated_at") or e.get("created_at") or 0), reverse=True)
    return results[: max(1, limit)]


def rebuild_index_from_messages(
    messages: list[dict[str, Any]],
    *,
    channel_id: str,
    tool: str,
    min_rev: int = 0,
    now: Optional[int] = None,
) -> tuple[dict[str, Any], dict[str, Any]]:
    """Reconstruct a complete index.json from scanned channel message captions."""
    ts = int(now if now is not None else time.time())
    grouped: dict[str, dict[str, Any]] = {}
    max_seen_rev = max(0, int(min_rev))
    old_index_msg_ids: list[int] = []
    skipped = 0

    for m in messages:
        msg_id = int(m["msg_id"])
        caption = m.get("caption") or ""
        idx_meta = decode_index_caption(caption)
        if idx_meta is not None or m.get("file_name") == INDEX_FILE_NAME:
            old_index_msg_ids.append(msg_id)
            if idx_meta is not None:
                try:
                    max_seen_rev = max(max_seen_rev, int(idx_meta.get("rev") or 0))
                except Exception:
                    pass
            continue
        decoded = decode_file_caption(caption)
        if not decoded:
            skipped += 1
            continue
        fid = decoded["id"]
        slot = grouped.setdefault(fid, {"meta": decoded, "parts": {}, "expected_count": 1})
        # Prefer newest caption metadata if a file was renamed/moved
        if decoded["updated_at"] >= slot["meta"]["updated_at"]:
            slot["meta"] = decoded
        p = decoded["part"]
        if p is None:
            slot["expected_count"] = 1
            slot["parts"][0] = {
                "idx": 0,
                "msg_id": msg_id,
                "off": 0,
                "size": decoded["size"],
                "sha256": decoded["sha256"],
            }
        else:
            slot["expected_count"] = max(slot["expected_count"], int(p["count"]))
            slot["parts"][int(p["idx"])] = {
                "idx": int(p["idx"]),
                "msg_id": msg_id,
                "off": int(p["off"]),
                "size": int(p["size"]),
                "sha256": p["sha256"],
            }

    files: dict[str, Any] = {}
    folders: set[str] = set()
    incomplete = 0
    for fid, slot in grouped.items():
        expected = int(slot["expected_count"])
        parts_map: dict[int, dict[str, Any]] = slot["parts"]
        if len(parts_map) < expected:
            incomplete += 1
            continue
        meta = slot["meta"]
        ordered_parts = [parts_map[i] for i in sorted(parts_map.keys())[:expected]]
        norm_path = normalize_folder_path(meta["path"])
        for parent in expand_parent_folders(norm_path):
            folders.add(parent)
        files[fid] = {
            "id": fid,
            "name": meta["name"],
            "path": norm_path,
            "tg_name": make_tg_code_name(fid, meta["name"], 0, 1) if expected == 1 else f"sv_{fid[2:]}.multi",
            "size": meta["size"],
            "sha256": meta["sha256"],
            "mime": meta["mime"],
            "tags": meta["tags"],
            "note": meta["note"],
            "part_count": expected,
            "parts": ordered_parts,
            "created_at": meta["updated_at"] or ts,
            "updated_at": meta["updated_at"] or ts,
        }

    rebuilt = {
        "v": INDEX_VERSION,
        "rev": max_seen_rev + 1,
        "channel_id": str(channel_id),
        "tool": str(tool),
        "updated_at": ts,
        "folders": sorted(f for f in folders if f != "/"),
        "files": files,
        "tombstones": {},
    }
    stats = {
        "scanned_messages": len(messages),
        "recovered_files": len(files),
        "incomplete_skipped": incomplete,
        "non_saltvault_skipped": skipped,
        "old_index_msg_ids": sorted(set(old_index_msg_ids)),
    }
    return rebuilt, stats


@dataclass
class IndexSnapshot:
    index: dict[str, Any]
    msg_id: Optional[int]
    from_cache: bool = False


class LocalIndexCache:
    """Atomic local disk cache for channel index.json snapshots."""

    def __init__(self, cache_dir: Path, ttl_sec: int = 60):
        self.cache_dir = Path(cache_dir)
        self.ttl_sec = max(0, int(ttl_sec))

    def _path(self, channel_id: str) -> Path:
        safe = "".join(c for c in str(channel_id) if c.isalnum() or c in "-_")
        return self.cache_dir / f"index_{safe}.json"

    def load(self, channel_id: str, *, allow_stale: bool = False) -> Optional[IndexSnapshot]:
        p = self._path(channel_id)
        if not p.exists():
            return None
        try:
            wrapper = json.loads(p.read_text(encoding="utf-8"))
            fetched_at = float(wrapper.get("fetched_at") or 0)
            if not allow_stale and self.ttl_sec > 0 and (time.time() - fetched_at) > self.ttl_sec:
                return None
            idx = validate_index(wrapper["index"], channel_id=channel_id)
            msg_id = wrapper.get("msg_id")
            return IndexSnapshot(index=idx, msg_id=int(msg_id) if msg_id is not None else None, from_cache=True)
        except Exception:
            return None

    def save(self, channel_id: str, index: dict[str, Any], msg_id: Optional[int]) -> None:
        self.cache_dir.mkdir(parents=True, exist_ok=True)
        p = self._path(channel_id)
        payload = json.dumps(
            {"msg_id": msg_id, "fetched_at": time.time(), "index": index},
            separators=(",", ":"),
            ensure_ascii=False,
        ).encode("utf-8")
        fd, tmp_name = tempfile.mkstemp(prefix=".idx_", suffix=".tmp", dir=str(self.cache_dir))
        try:
            with os.fdopen(fd, "wb") as fh:
                fh.write(payload)
                fh.flush()
                os.fsync(fh.fileno())
            os.replace(tmp_name, p)
        except Exception:
            try:
                os.unlink(tmp_name)
            except OSError:
                pass
            raise

    def clear(self, channel_id: str) -> None:
        p = self._path(channel_id)
        p.unlink(missing_ok=True)


async def load_channel_index(
    backend: Any,
    *,
    channel_id: str,
    access_hash: Optional[str],
    tool: str,
    cache: Optional[LocalIndexCache] = None,
    use_cache: bool = True,
) -> IndexSnapshot:
    """Load the pinned index.json from Telegram (or fresh local cache)."""
    if use_cache and cache is not None:
        cached = cache.load(channel_id)
        if cached is not None:
            return cached

    pinned = await backend.get_pinned_index_message(channel_id, access_hash)
    if pinned is None:
        return IndexSnapshot(index=empty_index(channel_id, tool), msg_id=None, from_cache=False)

    msg_id, raw_bytes = pinned
    parsed = parse_index_bytes(raw_bytes, channel_id=channel_id)
    if not parsed.get("tool"):
        parsed["tool"] = tool
    if cache is not None:
        cache.save(channel_id, parsed, msg_id)
    return IndexSnapshot(index=parsed, msg_id=msg_id, from_cache=False)


async def commit_channel_index(
    backend: Any,
    *,
    channel_id: str,
    access_hash: Optional[str],
    tool: str,
    mutate_fn: Callable[[dict[str, Any]], dict[str, Any]],
    cache: Optional[LocalIndexCache] = None,
    max_retries: int = 3,
    extra_old_msg_ids: Optional[list[int]] = None,
) -> IndexSnapshot:
    """Read-merge-upload-pin-cleanup commit for a channel's pinned index.json.

    Never drops entries on retry: each retry re-reads the latest pinned index
    from Telegram and re-applies `mutate_fn` on top of it.
    """
    last_err: Optional[Exception] = None
    for attempt in range(max(1, max_retries)):
        try:
            remote_snap = await load_channel_index(
                backend,
                channel_id=channel_id,
                access_hash=access_hash,
                tool=tool,
                cache=cache,
                use_cache=False,
            )
            base = remote_snap.index
            old_ids: list[int] = list(extra_old_msg_ids or [])
            if remote_snap.msg_id is not None:
                old_ids.append(remote_snap.msg_id)

            updated = mutate_fn(base)
            now = int(time.time())
            new_rev = max(int(base.get("rev", 0)), int(updated.get("rev", 0))) + 1
            updated["v"] = INDEX_VERSION
            updated["rev"] = new_rev
            updated["channel_id"] = str(channel_id)
            updated["tool"] = str(tool)
            updated["updated_at"] = now

            raw = serialize_index_bytes(updated)
            cap = encode_index_caption(new_rev, channel_id, tool, now)
            new_msg_id = await backend.upload_index_document(
                tg_channel_id=channel_id,
                tg_access_hash=access_hash,
                content_bytes=raw,
                file_name=INDEX_FILE_NAME,
                caption=cap,
            )
            await backend.pin_message(channel_id, access_hash, new_msg_id)

            # Only remove old index message(s) AFTER new index is safely pinned
            to_delete = sorted({int(mid) for mid in old_ids if int(mid) != int(new_msg_id)})
            if to_delete:
                try:
                    await backend.delete_messages(channel_id, access_hash, to_delete)
                except Exception:
                    # Leaving an unpinned older index message is harmless because pinned/highest rev wins
                    pass

            if cache is not None:
                cache.save(channel_id, updated, new_msg_id)
            return IndexSnapshot(index=updated, msg_id=new_msg_id, from_cache=False)
        except IndexCorruptError:
            raise
        except Exception as exc:
            last_err = exc
            if attempt + 1 >= max_retries:
                break
    raise IndexConflictError(f"Failed to commit channel index after {max_retries} attempts: {last_err}")
