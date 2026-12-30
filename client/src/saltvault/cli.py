from __future__ import annotations

import argparse
import json
import sys

from .api import SaltVaultAPI, SaltVaultError
from .config import SaltVaultConfig
from .transfers import SaltVaultClient


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="saltvault", description="SaltVault Telegram MTProto storage CLI")
    p.add_argument("--url", help="Override SALTVAULT_URL")
    p.add_argument("--api-key", help="Override SALTVAULT_API_KEY")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status", help="Show non-secret slot and space status")

    sp_ensure = sub.add_parser("ensure-space", help="Return or create a private Telegram space channel")
    sp_ensure.add_argument("name")

    sp_attach = sub.add_parser("attach-space", help="Attach an existing Telegram channel or group")
    sp_attach.add_argument("name")
    sp_attach.add_argument("channel_id")
    sp_attach.add_argument("--kind", choices=["channel", "supergroup", "group"], default="channel")

    sp_put = sub.add_parser("put", help="Upload a file to a space")
    sp_put.add_argument("path")
    sp_put.add_argument("--space", required=True)
    sp_put.add_argument("--name", help="Override remote filename")
    sp_put.add_argument("--tag", action="append", default=[])
    sp_put.add_argument("--caption")

    sp_get = sub.add_parser("get", help="Download a file by ID")
    sp_get.add_argument("file_id")
    sp_get.add_argument("out_path")

    sp_ls = sub.add_parser("ls", help="List ready files")
    sp_ls.add_argument("--space")
    sp_ls.add_argument("--limit", type=int, default=50)

    sp_search = sub.add_parser("search", help="Search ready files")
    sp_search.add_argument("query", nargs="?", default="")
    sp_search.add_argument("--space")
    sp_search.add_argument("--tag")

    sp_rm = sub.add_parser("rm", help="Request deletion and remove from Telegram")
    sp_rm.add_argument("file_id")

    sub.add_parser("process-deletes", help="Process queued deletions from Library page")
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
            out = client.put(args.path, args.space, remote_name=args.name, tags=args.tag, caption=args.caption)
        elif args.cmd == "get":
            out = {"ok": True, **client.get(args.file_id, args.out_path)}
        elif args.cmd == "ls":
            out = {"ok": True, "files": api.list_files(space=args.space, limit=args.limit)}
        elif args.cmd == "search":
            out = {"ok": True, "files": api.search_files(q=args.query, space=args.space, tag=args.tag)}
        elif args.cmd == "rm":
            out = {"ok": True, **client.rm(args.file_id)}
        elif args.cmd == "process-deletes":
            out = {"ok": True, "deleted_count": client.process_pending_deletes()}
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
