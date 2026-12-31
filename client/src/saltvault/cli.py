from __future__ import annotations

import argparse
import json
import sys

from .api import SaltVaultAPI, SaltVaultError
from .config import SaltVaultConfig
from .transfers import SaltVaultClient


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="saltvault", description="SaltVault Telegram MTProto storage CLI (Round 2)")
    p.add_argument("--url", help="Override SALTVAULT_URL")
    p.add_argument("--api-key", help="Override SALTVAULT_API_KEY")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status", help="Show non-secret slot and tool channel status")

    sp_ensure = sub.add_parser("ensure-space", help="Return or create this tool's private Telegram channel")
    sp_ensure.add_argument("name", nargs="?")

    sp_attach = sub.add_parser("attach-space", help="Attach an existing Telegram channel or group")
    sp_attach.add_argument("name")
    sp_attach.add_argument("channel_id")
    sp_attach.add_argument("--kind", choices=["channel", "supergroup", "group"], default="channel")

    sp_put = sub.add_parser("put", help="Upload a file to this tool's channel")
    sp_put.add_argument("path")
    sp_put.add_argument("--space", help="Channel slug (optional if key is scoped to one tool)")
    sp_put.add_argument("--folder", default="/", help="Logical folder path (e.g. /renders/2026)")
    sp_put.add_argument("--name", help="Override remote filename")
    sp_put.add_argument("--tag", action="append", default=[])
    sp_put.add_argument("--note", help="Optional note")

    sp_get = sub.add_parser("get", help="Download a file by ID (with SHA-256 verify & resume)")
    sp_get.add_argument("file_id")
    sp_get.add_argument("out_path")
    sp_get.add_argument("--space")

    sp_ls = sub.add_parser("ls", help="List folders and files from pinned Telegram index.json")
    sp_ls.add_argument("--space")
    sp_ls.add_argument("--folder", default=None)
    sp_ls.add_argument("--recursive", action="store_true")
    sp_ls.add_argument("--refresh", action="store_true")

    sp_search = sub.add_parser("search", help="Search local cached Telegram index.json")
    sp_search.add_argument("query", nargs="?", default="")
    sp_search.add_argument("--space")
    sp_search.add_argument("--folder")
    sp_search.add_argument("--tag")
    sp_search.add_argument("--limit", type=int, default=100)
    sp_search.add_argument("--refresh", action="store_true")

    sp_mv = sub.add_parser("mv", help="Rename, move, or retag a file without re-uploading")
    sp_mv.add_argument("file_id")
    sp_mv.add_argument("--space")
    sp_mv.add_argument("--name", dest="new_name")
    sp_mv.add_argument("--folder", dest="new_folder")
    sp_mv.add_argument("--tag", action="append", default=None, dest="new_tags")
    sp_mv.add_argument("--note", dest="new_note")

    sp_mkdir = sub.add_parser("mkdir", help="Create a logical folder inside the channel index")
    sp_mkdir.add_argument("folder")
    sp_mkdir.add_argument("--space")

    sp_rm = sub.add_parser("rm", help="Delete file from Telegram and update pinned index.json")
    sp_rm.add_argument("file_id")
    sp_rm.add_argument("--space")

    sp_rebuild = sub.add_parser("rebuild-index", help="Rebuild pinned index.json from SV1| captions")
    sp_rebuild.add_argument("--space")

    return p


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    cfg = SaltVaultConfig.from_env()
    if args.url:
        cfg.base_url = args.url.rstrip("/")
    if args.api_key:
        cfg.api_key = args.api_key.strip()
    if not cfg.api_key:
        print(json.dumps({"ok": False, "error": "Missing SALTVAULT_API_KEY"}), file=sys.stderr)
        return 2

    api = SaltVaultAPI(cfg.base_url, cfg.api_key)
    client = SaltVaultClient(cfg, api=api)

    try:
        if args.cmd == "status":
            out = {"ok": True, "slots": api.slot_status(), "spaces": api.list_spaces()}
        elif args.cmd == "ensure-space":
            out = {"ok": True, "space": client.ensure_space(args.name)}
        elif args.cmd == "attach-space":
            out = api.attach_space(args.name, args.channel_id, tg_kind=args.kind)
        elif args.cmd == "put":
            out = client.put(
                args.path,
                space=args.space,
                folder=args.folder,
                remote_name=args.name,
                tags=args.tag,
                note=args.note,
            )
        elif args.cmd == "get":
            out = client.get(args.file_id, args.out_path, space=args.space)
        elif args.cmd == "ls":
            out = client.ls(space=args.space, folder=args.folder, recursive=args.recursive, refresh=args.refresh)
        elif args.cmd == "search":
            out = client.search(
                query=args.query,
                space=args.space,
                folder=args.folder,
                tag=args.tag,
                limit=args.limit,
                refresh=args.refresh,
            )
        elif args.cmd == "mv":
            out = client.mv(
                args.file_id,
                space=args.space,
                new_name=args.new_name,
                new_folder=args.new_folder,
                new_tags=args.new_tags,
                new_note=args.new_note,
            )
        elif args.cmd == "mkdir":
            out = client.mkdir(args.folder, space=args.space)
        elif args.cmd == "rm":
            out = client.rm(args.file_id, space=args.space)
        elif args.cmd == "rebuild-index":
            out = client.rebuild_index(space=args.space)
        else:
            parser.error("Unknown command")
            return 2
        print(json.dumps(out, indent=2))
        return 0
    except SaltVaultError as exc:
        print(json.dumps({"ok": False, "error": {"code": exc.code, "message": exc.message}}), file=sys.stderr)
        return 1
    except Exception as exc:
        print(json.dumps({"ok": False, "error": {"code": type(exc).__name__, "message": str(exc)}}), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
