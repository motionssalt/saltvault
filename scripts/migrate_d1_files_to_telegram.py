#!/usr/bin/env python3
"""Backup and migrate legacy D1 `files`/`file_parts` rows into Telegram `index.json` format.

Round 2 removes file tables from Cloudflare D1. Before running `002_drop_file_tables.sql`,
run this script (or confirm live D1 has 0 rows in `files` and `file_parts`).
Never reads or outputs `slots.session_enc` or any secret columns.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.request
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "client" / "src"))

from saltvault.tg_index import (  # noqa: E402
    INDEX_VERSION,
    expand_parent_folders,
    make_tg_code_name,
    normalize_folder_path,
    serialize_index_bytes,
)


def build_indexes_from_d1_rows(
    spaces: list[dict[str, Any]],
    files: list[dict[str, Any]],
    parts: list[dict[str, Any]],
) -> dict[str, dict[str, Any]]:
    space_by_id = {str(s["id"]): s for s in spaces}
    parts_by_file: dict[str, list[dict[str, Any]]] = {}
    for p in parts:
        parts_by_file.setdefault(str(p["file_id"]), []).append(p)

    per_channel: dict[str, dict[str, Any]] = {}
    now = int(time.time())

    for f in files:
        if f.get("status") != "ready":
            continue
        sp = space_by_id.get(str(f.get("space_id")))
        if not sp or not sp.get("tg_channel_id"):
            continue
        ch_id = str(sp["tg_channel_id"])
        idx_doc = per_channel.setdefault(
            ch_id,
            {
                "v": INDEX_VERSION,
                "rev": 1,
                "channel_id": ch_id,
                "tool": str(sp.get("slug") or "legacy"),
                "updated_at": now,
                "folders": [],
                "files": {},
                "tombstones": {},
            },
        )
        fid = str(f["id"])
        f_parts = sorted(parts_by_file.get(fid, []), key=lambda p: int(p["part_index"]))
        ordered_parts = [
            {
                "idx": int(p["part_index"]),
                "msg_id": int(p["tg_message_id"]),
                "off": int(p["byte_offset"]),
                "size": int(p["byte_size"]),
                "sha256": str(p["sha256"]).lower(),
            }
            for p in f_parts
        ]
        norm_path = normalize_folder_path(f.get("relative_path") or "/")
        try:
            tags = json.loads(f.get("tags_json") or "[]")
        except Exception:
            tags = []
        idx_doc["files"][fid] = {
            "id": fid,
            "name": str(f["name"]),
            "path": norm_path,
            "tg_name": make_tg_code_name(fid, str(f["name"]), 0, 1) if len(ordered_parts) <= 1 else f"sv_{fid[2:]}.multi",
            "size": int(f["total_size"]),
            "sha256": str(f["sha256"]).lower(),
            "mime": str(f.get("mime_type") or "application/octet-stream"),
            "tags": tags if isinstance(tags, list) else [],
            "note": str(f.get("caption") or "")[:240],
            "part_count": max(1, len(ordered_parts)),
            "parts": ordered_parts,
            "created_at": int(f.get("created_at") or now),
            "updated_at": int(f.get("updated_at") or now),
        }
        folders = set(idx_doc["folders"])
        for parent in expand_parent_folders(norm_path):
            folders.add(parent)
        idx_doc["folders"] = sorted(folders)

    return per_channel


def d1_query(account_id: str, db_id: str, token: str, sql: str) -> list[dict[str, Any]]:
    url = f"https://api.cloudflare.com/client/v4/accounts/{account_id}/d1/database/{db_id}/query"
    req = urllib.request.Request(
        url,
        data=json.dumps({"sql": sql}).encode("utf-8"),
        headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    if not data.get("success"):
        raise RuntimeError(f"D1 query failed: {data.get('errors')}")
    return data["result"][0].get("results", [])


def main() -> int:
    ap = argparse.ArgumentParser(description="Export legacy D1 file rows to backup + Telegram index.json files.")
    ap.add_argument("--input-json", help="Offline JSON bundle with {spaces, files, file_parts} for dry-run")
    ap.add_argument("--out-dir", default="reports/d1_migration_export")
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    if args.input_json:
        bundle = json.loads(Path(args.input_json).read_text(encoding="utf-8"))
        spaces = bundle.get("spaces", [])
        files = bundle.get("files", [])
        parts = bundle.get("file_parts", [])
    else:
        import os

        acct = os.environ["CLOUDFLARE_ACCOUNT_ID"].strip()
        tok = os.environ["CLOUDFLARE_API_TOKEN"].strip()
        db_id = os.environ.get("SALT_D1_DB_ID", "31ffcdfb-ddaa-463d-9330-373914eafaa1").strip()
        spaces = d1_query(acct, db_id, tok, "SELECT id, slug, name, tg_channel_id, status FROM spaces;")
        files = d1_query(acct, db_id, tok, "SELECT * FROM files;")
        parts = d1_query(acct, db_id, tok, "SELECT * FROM file_parts;")

    (out_dir / "legacy_backup.json").write_text(
        json.dumps({"spaces": spaces, "files": files, "file_parts": parts}, indent=2),
        encoding="utf-8",
    )
    indexes = build_indexes_from_d1_rows(spaces, files, parts)
    for ch_id, doc in indexes.items():
        (out_dir / f"index_{ch_id}.json").write_bytes(serialize_index_bytes(doc))

    print(
        json.dumps(
            {
                "ok": True,
                "spaces": len(spaces),
                "legacy_files": len(files),
                "legacy_parts": len(parts),
                "indexes_generated": len(indexes),
                "out_dir": str(out_dir),
            },
            indent=2,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
