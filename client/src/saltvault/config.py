from __future__ import annotations

import json
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Optional

DEFAULT_BASE_URL = "https://saltvault.motionssalt.workers.dev"
DEFAULT_CONFIG_PATH = Path.home() / ".config" / "saltvault" / "config.json"


@dataclass
class SaltVaultConfig:
    base_url: str = DEFAULT_BASE_URL
    api_key: str = ""
    default_space: str = ""
    telegram_api_id: int = 0
    telegram_api_hash: str = ""
    parallel_chunks: int = 4
    lease_ttl_sec: int = 300
    heartbeat_interval_sec: int = 120
    max_wait_for_slot_sec: int = 300
    index_cache_ttl_sec: int = 60
    state_dir: Path = Path.home() / ".cache" / "saltvault"

    @classmethod
    def from_env(cls, config_path: Optional[Path] = None) -> "SaltVaultConfig":
        file_data: dict = {}
        cfg_file = config_path or DEFAULT_CONFIG_PATH
        if cfg_file.exists():
            try:
                file_data = json.loads(cfg_file.read_text(encoding="utf-8"))
            except Exception:
                file_data = {}

        base_url = (os.environ.get("SALTVAULT_URL") or file_data.get("base_url") or DEFAULT_BASE_URL).rstrip("/")
        api_key = (os.environ.get("SALTVAULT_API_KEY") or file_data.get("api_key") or "").strip()
        default_space = (os.environ.get("SALTVAULT_SPACE") or file_data.get("default_space") or "").strip()
        raw_api_id = os.environ.get("TELEGRAM_API_ID") or file_data.get("telegram_api_id") or 0
        api_hash = (os.environ.get("TELEGRAM_API_HASH") or file_data.get("telegram_api_hash") or "").strip()
        parallel = int(os.environ.get("SALTVAULT_PARALLEL") or file_data.get("parallel_chunks") or 4)
        lease_ttl = int(os.environ.get("SALTVAULT_LEASE_TTL") or file_data.get("lease_ttl_sec") or 300)
        hb_interval = int(os.environ.get("SALTVAULT_HEARTBEAT_SEC") or file_data.get("heartbeat_interval_sec") or 120)
        max_wait = int(os.environ.get("SALTVAULT_MAX_WAIT") or file_data.get("max_wait_for_slot_sec") or 300)
        cache_ttl = int(os.environ.get("SALTVAULT_INDEX_CACHE_TTL") or file_data.get("index_cache_ttl_sec") or 60)
        state_dir = Path(
            os.environ.get("SALTVAULT_STATE_DIR")
            or file_data.get("state_dir")
            or (Path.home() / ".cache" / "saltvault")
        )

        return cls(
            base_url=base_url,
            api_key=api_key,
            default_space=default_space,
            telegram_api_id=int(raw_api_id) if str(raw_api_id).isdigit() else 0,
            telegram_api_hash=api_hash,
            parallel_chunks=max(1, min(16, parallel)),
            lease_ttl_sec=max(60, min(600, lease_ttl)),
            heartbeat_interval_sec=max(30, min(240, hb_interval)),
            max_wait_for_slot_sec=max(0, max_wait),
            index_cache_ttl_sec=max(0, cache_ttl),
            state_dir=state_dir,
        )
