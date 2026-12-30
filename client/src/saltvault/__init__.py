"""SaltVault Python client & CLI (Round 2: per-tool channels + Telegram-resident index)."""

from .api import LeaseLostError, SaltVaultAPI, SaltVaultError
from .config import SaltVaultConfig
from .tg_index import (
    CAPTION_PREFIX,
    INDEX_CAPTION_PREFIX,
    INDEX_FILE_NAME,
    INDEX_VERSION,
    IndexConflictError,
    IndexCorruptError,
    LocalIndexCache,
    decode_file_caption,
    encode_file_caption,
    make_tg_code_name,
    normalize_folder_path,
    rebuild_index_from_messages,
)
from .transfers import SaltVaultClient

__all__ = [
    "CAPTION_PREFIX",
    "INDEX_CAPTION_PREFIX",
    "INDEX_FILE_NAME",
    "INDEX_VERSION",
    "IndexConflictError",
    "IndexCorruptError",
    "LeaseLostError",
    "LocalIndexCache",
    "SaltVaultAPI",
    "SaltVaultClient",
    "SaltVaultConfig",
    "SaltVaultError",
    "decode_file_caption",
    "encode_file_caption",
    "make_tg_code_name",
    "normalize_folder_path",
    "rebuild_index_from_messages",
]
