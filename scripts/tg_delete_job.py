#!/usr/bin/env python3
"""
Drains pending Telegram delete requests queued from the /library page.
Acquires a single leased slot, deletes referenced messages, confirms on Worker, and releases slot.
"""

from __future__ import annotations

import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "client", "src"))

from saltvault.api import SaltVaultAPI  # noqa: E402
from saltvault.config import SaltVaultConfig  # noqa: E402
from saltvault.transfers import SaltVaultClient  # noqa: E402


def main() -> int:
    cfg = SaltVaultConfig.from_env()
    if not cfg.base_url or not cfg.api_key:
        print("Missing SALTVAULT_URL or SALTVAULT_API_KEY.", file=sys.stderr)
        return 1

    api = SaltVaultAPI(cfg.base_url, cfg.api_key)
    pending = api.get_pending_deletes()
    if not pending:
        print("No pending deletes.")
        return 0

    svc = SaltVaultClient(cfg)
    count = svc.process_pending_deletes()
    print(f"Processed {count} pending delete(s).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
