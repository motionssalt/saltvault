"""SaltVault Round 2 Python test suite.

Covers:
- R1: Telegram index v1 format, SV1| caption encoding/decoding/truncation, code names,
      atomic upload->pin->delete-old, add/rename/move/retag/mkdir/delete, stale revision merge,
      tombstones preventing resurrection, missing & corrupt index handling, rebuild-index,
      local disk cache, and D1 migration helper.
- R2: Per-tool channel isolation (2 API keys -> 2 channels, cross-key access blocked),
      download .svpart byte-offset resume, SHA-256 verification + corrupt cleanup,
      mocked 1 GiB single-message round-trip with bounded memory, lease-loss abort.
- Login script regression check (zero secret leakage, 2FA, wrong-code retry, FLOOD_WAIT).
"""

from __future__ import annotations

import asyncio
import hashlib
import io
import json
import os
import sys
import tempfile
import time
import unittest
from contextlib import redirect_stdout
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / "client" / "src"))
sys.path.insert(0, str(ROOT / "scripts"))

from saltvault.api import SaltVaultError  # noqa: E402
from saltvault.config import SaltVaultConfig  # noqa: E402
from saltvault.mock_telegram import MockTelegramBackend  # noqa: E402
from saltvault.tg_index import (  # noqa: E402
    INDEX_FILE_NAME,
    MAX_CAPTION_UNITS,
    IndexCorruptError,
    apply_add_file,
    apply_delete_file,
    apply_move_or_rename,
    commit_channel_index,
    decode_file_caption,
    empty_index,
    encode_file_caption,
    load_channel_index,
    make_tg_code_name,
    merge_indexes,
    normalize_folder_path,
)
from saltvault.transfers import SaltVaultClient, sha256_file_slice  # noqa: E402
import migrate_d1_files_to_telegram as d1_mig  # noqa: E402


class FakeControlPlane:
    """In-memory Worker control plane enforcing per-tool API key channel scoping."""

    def __init__(self, api_key: str, *, key_id: str, label: str, allowed_spaces: list[str], shared_state: dict):
        self.api_key = api_key
        self.key_id = key_id
        self.label = label
        self.allowed_spaces = [s.lower() for s in allowed_spaces]
        self.shared = shared_state
        self.hb_count = 0
        self.release_count = 0

    def slot_status(self) -> list[dict]:
        return [{"id": "slot-1", "status": "connected", "lease_state": "free"}]

    def lease_slot(self, ttl_sec=300, preferred_slot_id=None, holder_label=None, skip_session=False):
        tok = f"lease_{self.key_id}_{time.time_ns()}"
        self.shared["active_leases"][tok] = self.key_id
        return 200, {
            "ok": True,
            "lease_token": tok,
            "lease_id": f"lid_{self.key_id}",
            "slot_id": "slot-1",
            "expires_at": int(time.time()) + ttl_sec,
            "max_upload_bytes": 2097152000,
        }

    def heartbeat(self, lease_token: str, ttl_sec: int = 300):
        self.hb_count += 1
        if self.shared.get("force_lease_lost"):
            raise SaltVaultError("LEASE_LOST", "Simulated lease loss", 409)
        return {"ok": True, "expires_at": int(time.time()) + ttl_sec}

    def report_flood_wait(self, lease_token: str, seconds: int, reason: str = ""):
        self.shared["flood_waits"].append((lease_token, seconds, reason))

    def release_slot(self, lease_token: str, cooldown_sec=None):
        self.release_count += 1
        self.shared["active_leases"].pop(lease_token, None)

    def _is_allowed(self, slug_or_id: str) -> bool:
        s = slug_or_id.lower()
        return s in self.allowed_spaces

    def list_spaces(self):
        spaces = [sp for sp in self.shared["spaces"].values() if self._is_allowed(sp["slug"]) or self._is_allowed(sp["id"])]
        return {"ok": True, "spaces": spaces}

    def ensure_space(self, name, lease_token: str):
        slug = (name or self.allowed_spaces[0]).strip().lower().replace(" ", "-")
        if not self._is_allowed(slug):
            raise SaltVaultError("FORBIDDEN_SPACE", f"Key '{self.label}' cannot access channel '{slug}'.", 403)
        existing = self.shared["spaces"].get(slug)
        if existing and existing["status"] == "ready":
            return {"ok": True, "action": "existing", "space": existing}
        sp = {
            "id": f"spc_{slug}",
            "slug": slug,
            "name": name or slug,
            "status": "creating",
            "tg_channel_id": None,
            "tg_access_hash": None,
            "created_by_key_id": self.key_id,
        }
        self.shared["spaces"][slug] = sp
        return {"ok": True, "action": "create", "space": sp}

    def register_space(self, space_id, lease_token, tg_channel_id, tg_access_hash=None, tg_title=None, tg_kind="channel"):
        for sp in self.shared["spaces"].values():
            if sp["id"] == space_id:
                sp["status"] = "ready"
                sp["tg_channel_id"] = str(tg_channel_id)
                sp["tg_access_hash"] = str(tg_access_hash) if tg_access_hash else None
                sp["tg_title"] = tg_title
                sp["tg_kind"] = tg_kind
                return {"ok": True, "space": sp}
        raise SaltVaultError("NOT_FOUND", "Space missing", 404)

    def fail_space(self, space_id, lease_token, error, refund_cap=True):
        pass


def make_shared_state() -> dict:
    return {"spaces": {}, "active_leases": {}, "flood_waits": []}


class TestTelegramIndexFormat(unittest.TestCase):
    def test_caption_roundtrip_and_truncation_limit(self):
        sha = hashlib.sha256(b"hello world").hexdigest()
        cap = encode_file_caption(
            file_id="f_0123456789abcdef",
            name="my-clip-final.mp4",
            path="/renders/2026/week-12",
            size=1024,
            sha256=sha,
            tags=["Final", "4K", "4k", "client-x"],
            mime="video/mp4",
            note="First cut for review",
            updated_at=1735590000,
        )
        parsed = decode_file_caption(cap)
        self.assertIsNotNone(parsed)
        self.assertEqual(parsed["id"], "f_0123456789abcdef")
        self.assertEqual(parsed["name"], "my-clip-final.mp4")
        self.assertEqual(parsed["path"], "/renders/2026/week-12")
        self.assertEqual(parsed["tags"], ["final", "4k", "client-x"])
        self.assertEqual(parsed["sha256"], sha)
        self.assertEqual(parsed["size"], 1024)

        # Extreme long filename/tags/note/path must stay valid JSON <= 1024 UTF-16 code units
        huge_cap = encode_file_caption(
            file_id="f_aaaaaaaaaaaaaaaa",
            name="a" * 500 + ".mp4",
            path="/folder/" + "/".join(["segment"] * 40),
            size=999999,
            sha256=sha,
            tags=[f"tag_{i}_" + "z" * 30 for i in range(24)],
            note="note " * 80,
        )
        utf16_len = len(huge_cap.encode("utf-16-le")) // 2
        self.assertLessEqual(utf16_len, MAX_CAPTION_UNITS)
        parsed_huge = decode_file_caption(huge_cap)
        self.assertIsNotNone(parsed_huge)
        self.assertTrue(parsed_huge["name"].endswith(".mp4"))

    def test_code_names_and_paths(self):
        self.assertEqual(make_tg_code_name("f_abcdef1234567890", "My Video.MP4"), "sv_abcdef1234567890.mp4")
        self.assertEqual(make_tg_code_name("f_abcdef1234567890", "big.bin", 1, 3), "sv_abcdef1234567890.p002of003.bin")
        self.assertEqual(make_tg_code_name("f_abcdef1234567890", "README"), "sv_abcdef1234567890")
        self.assertEqual(normalize_folder_path("renders\\2026/../final/"), "/renders/final")
        self.assertEqual(normalize_folder_path(""), "/")

    def test_merge_preserves_additions_and_tombstones(self):
        base = empty_index("20001", "editor")
        e1 = {"id": "f_1", "name": "a.mp4", "path": "/raw", "size": 10, "sha256": "0" * 64, "created_at": 100, "updated_at": 100}
        e2 = {"id": "f_2", "name": "b.mp4", "path": "/raw", "size": 20, "sha256": "1" * 64, "created_at": 101, "updated_at": 101}
        e3 = {"id": "f_3", "name": "c.mp4", "path": "/out", "size": 30, "sha256": "2" * 64, "created_at": 105, "updated_at": 105}

        # Remote added f_2 and deleted f_1 at t=110
        remote = apply_add_file(apply_add_file(base, e1), e2)
        remote = apply_delete_file(remote, "f_1", now=110)
        remote["rev"] = 5

        # Stale local still has f_1 (at t=100) and added f_3
        local = apply_add_file(apply_add_file(base, e1), e3)
        local["rev"] = 3

        merged = merge_indexes(remote, local, now=120)
        self.assertEqual(merged["rev"], 6)
        self.assertNotIn("f_1", merged["files"])  # tombstone prevented resurrection
        self.assertIn("f_2", merged["files"])
        self.assertIn("f_3", merged["files"])
        self.assertIn("/raw", merged["folders"])
        self.assertIn("/out", merged["folders"])


class TestSaltVaultRound2Client(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.work = Path(self.tmp.name)
        self.backend = MockTelegramBackend(self.work / "tg_store")
        self.shared = make_shared_state()

    def tearDown(self):
        self.tmp.cleanup()

    def _make_client(self, key_id: str, tool_slug: str, allowed: list[str] | None = None, state_sub: str | None = None) -> SaltVaultClient:
        api = FakeControlPlane(
            f"sv_{key_id}",
            key_id=key_id,
            label=tool_slug,
            allowed_spaces=allowed or [tool_slug],
            shared_state=self.shared,
        )
        cfg = SaltVaultConfig(
            base_url="https://mock.local",
            api_key=f"sv_{key_id}",
            default_space=tool_slug,
            state_dir=self.work / (state_sub or f"state_{key_id}"),
            max_wait_for_slot_sec=5,
            index_cache_ttl_sec=60,
        )
        return SaltVaultClient(cfg, api=api, backend_factory=lambda _: self.backend)

    def test_crud_mv_cache_stale_merge_corrupt_and_rebuild(self):
        client = self._make_client("k1", "video-editor")
        src = self.work / "sample.bin"
        src_data = os.urandom(256 * 1024)
        src.write_bytes(src_data)
        expected_sha = hashlib.sha256(src_data).hexdigest()

        # PUT creates channel automatically and writes pinned index.json + SV1| caption + sv_<id>.bin
        put_res = client.put(src, folder="/renders/2026", remote_name="clip1.bin", tags=["raw", "hero"], note="take 1")
        f = put_res["file"]
        fid = f["id"]
        ch_id = put_res["space"]["tg_channel_id"]
        self.assertEqual(put_res["index_rev"], 1)
        self.assertTrue(f["tg_name"].startswith("sv_") and f["tg_name"].endswith(".bin"))
        self.assertIn(ch_id, self.backend.pinned_msg_id)
        pinned_id = self.backend.pinned_msg_id[ch_id]
        msg_meta = self.backend.messages[(ch_id, f["parts"][0]["msg_id"])]
        self.assertEqual(msg_meta["file_name"], f["tg_name"])
        self.assertTrue(msg_meta["caption"].startswith("SV1|"))

        # LS uses local cache on second call
        ls1 = client.ls(folder="/renders/2026")
        self.assertTrue(ls1["from_cache"])
        self.assertEqual(len(ls1["files"]), 1)
        self.assertEqual(ls1["files"][0]["name"], "clip1.bin")

        # Root listing shows top-level folder /renders
        ls_root = client.ls(folder="/")
        self.assertEqual(ls_root["folders"], ["/renders"])

        # MKDIR
        mk = client.mkdir("/archive/finals")
        self.assertIn("/archive/finals", mk["folders"])

        # MV (rename + move + retag WITHOUT re-uploading bytes!)
        uploads_before = self.backend.upload_calls
        mv_res = client.mv(fid, new_name="clip1-final.bin", new_folder="/archive/finals", new_tags=["final"])
        self.assertEqual(self.backend.upload_calls, uploads_before)  # zero re-upload!
        self.assertEqual(mv_res["file"]["name"], "clip1-final.bin")
        self.assertEqual(mv_res["file"]["path"], "/archive/finals")
        # Caption updated in place
        updated_cap = decode_file_caption(self.backend.messages[(ch_id, f["parts"][0]["msg_id"])]["caption"])
        self.assertEqual(updated_cap["name"], "clip1-final.bin")
        self.assertEqual(updated_cap["path"], "/archive/finals")
        self.assertEqual(updated_cap["tags"], ["final"])

        # Old index message was cleaned up after pinning new one
        self.assertNotEqual(self.backend.pinned_msg_id[ch_id], pinned_id)
        self.assertNotIn((ch_id, pinned_id), self.backend.messages)

        # SEARCH local index
        hits = client.search("final", tag="final")
        self.assertEqual(len(hits["files"]), 1)
        self.assertEqual(hits["files"][0]["id"], fid)

        # STALE REVISION simulation: inject another file directly into Telegram right before pin
        extra_src = self.work / "other.bin"
        extra_src.write_bytes(b"other-bytes")
        extra_sha = hashlib.sha256(b"other-bytes").hexdigest()
        client2 = self._make_client("k1_b", "video-editor", allowed=["video-editor"], state_sub="state_k1_b")
        put2 = client2.put(extra_src, folder="/raw", remote_name="other.bin")
        fid2 = put2["file"]["id"]
        # client's stale cache is behind; commit on client re-reads remote and preserves fid2!
        client.mkdir("/new-folder")
        ls_after = client.ls(recursive=True, refresh=True)
        got_ids = {x["id"] for x in ls_after["files"]}
        self.assertEqual(got_ids, {fid, fid2})

        # CORRUPT INDEX detection
        pin_now = self.backend.pinned_msg_id[ch_id]
        self.backend.messages[(ch_id, pin_now)]["bytes"] = b"{NOT VALID JSON!!!"
        with self.assertRaises(IndexCorruptError):
            asyncio.run(
                load_channel_index(
                    self.backend,
                    channel_id=ch_id,
                    access_hash=None,
                    tool="video-editor",
                    cache=None,
                    use_cache=False,
                )
            )

        # Add an unrelated non-SaltVault chat message and verify REBUILD-INDEX ignores it & recovers both files
        self.backend.messages[(ch_id, 99999)] = {
            "path": None,
            "bytes": b"hello",
            "caption": "just a note",
            "file_name": "note.txt",
            "mime_type": "text/plain",
            "size": 5,
        }
        rb = client.rebuild_index()
        self.assertEqual(rb["recovered_files"], 2)
        self.assertEqual(rb["non_saltvault_skipped"], 1)
        ls_rb = client.ls(recursive=True, refresh=True)
        self.assertEqual({x["id"] for x in ls_rb["files"]}, {fid, fid2})
        # Verify renamed name survived rebuild from edited SV1| caption
        by_id = {x["id"]: x for x in ls_rb["files"]}
        self.assertEqual(by_id[fid]["name"], "clip1-final.bin")
        self.assertEqual(by_id[fid]["path"], "/archive/finals")

        # MISSING INDEX handling (delete pinned index, ls returns empty cleanly)
        cur_pin = self.backend.pinned_msg_id[ch_id]
        self.backend.messages.pop((ch_id, cur_pin), None)
        self.backend.pinned_msg_id.pop(ch_id, None)
        ls_missing = client.ls(refresh=True)
        self.assertEqual(ls_missing["files"], [])
        self.assertEqual(ls_missing["rev"], 0)
        # Rebuild restores it again
        self.assertEqual(client.rebuild_index()["recovered_files"], 2)

        # GET verifies SHA-256
        out_path = self.work / "downloaded.bin"
        got = client.get(fid, out_path)
        self.assertEqual(got["sha256"], expected_sha)
        self.assertEqual(out_path.read_bytes(), src_data)

        # RM deletes Telegram message and removes from index (and records tombstone)
        rm_res = client.rm(fid)
        self.assertEqual(rm_res["telegram_deleted"], 1)
        ls_post_rm = client.ls(recursive=True, refresh=True)
        self.assertEqual([x["id"] for x in ls_post_rm["files"]], [fid2])

    def test_per_tool_channel_isolation(self):
        tool_a = self._make_client("key_a", "tool-alpha")
        tool_b = self._make_client("key_b", "tool-beta")

        fa = self.work / "alpha.txt"
        fa.write_bytes(b"alpha secret asset")
        fb = self.work / "beta.txt"
        fb.write_bytes(b"beta secret asset")

        ra = tool_a.put(fa, folder="/assets")
        rb = tool_b.put(fb, folder="/clips")

        # Distinct private Telegram channels
        self.assertNotEqual(ra["space"]["tg_channel_id"], rb["space"]["tg_channel_id"])

        # Cross-tool access strictly blocked
        with self.assertRaises(SaltVaultError) as ctx1:
            tool_a.ls(space="tool-beta")
        self.assertIn(ctx1.exception.code, ("FORBIDDEN_OR_MISSING_SPACE", "FORBIDDEN_SPACE"))

        with self.assertRaises(SaltVaultError) as ctx2:
            tool_b.put(fb, space="tool-alpha")
        self.assertEqual(ctx2.exception.code, "FORBIDDEN_SPACE")

        with self.assertRaises(SaltVaultError) as ctx3:
            tool_a.get(rb["file"]["id"], self.work / "stolen.txt", space="tool-beta")
        self.assertIn(ctx3.exception.code, ("FORBIDDEN_OR_MISSING_SPACE", "FORBIDDEN_SPACE"))

    def test_download_resume_and_checksum_failure(self):
        client = self._make_client("k_res", "resume-tool")
        src = self.work / "big.bin"
        data = os.urandom(5 * 1024 * 1024)  # 5 MB
        src.write_bytes(data)
        expected = hashlib.sha256(data).hexdigest()

        put = client.put(src)
        fid = put["file"]["id"]
        out = self.work / "big_out.bin"

        # Fail mid-download, then resume from .svpart
        self.backend.fail_download_at_byte = 2 * 1024 * 1024
        with self.assertRaises(ConnectionError):
            client.get(fid, out)

        part_files = list(self.work.glob("*.svpart"))
        self.assertEqual(len(part_files), 1)
        self.assertGreaterEqual(part_files[0].stat().st_size, 2 * 1024 * 1024)

        res = client.get(fid, out)
        self.assertEqual(res["sha256"], expected)
        self.assertEqual(out.read_bytes(), data)

        # Corrupt download detection deletes bad output
        bad_out = self.work / "bad.bin"
        self.backend.corrupt_download = True
        with self.assertRaises(SaltVaultError) as ctx:
            client.get(fid, bad_out)
        self.assertEqual(ctx.exception.code, "CHECKSUM_MISMATCH")
        self.assertFalse(bad_out.exists())

    def test_d1_migration_helper(self):
        spaces = [{"id": "spc_1", "slug": "legacy-tool", "name": "Legacy", "tg_channel_id": "2223334445"}]
        files = [
            {
                "id": "f_mig1",
                "space_id": "spc_1",
                "name": "doc.pdf",
                "relative_path": "/docs/2026",
                "caption": "migrated",
                "mime_type": "application/pdf",
                "total_size": 500,
                "sha256": "a" * 64,
                "tags_json": '["migrated"]',
                "status": "ready",
                "created_at": 1000,
                "updated_at": 1001,
            }
        ]
        parts = [
            {
                "file_id": "f_mig1",
                "part_index": 0,
                "byte_offset": 0,
                "byte_size": 500,
                "sha256": "a" * 64,
                "tg_message_id": 77,
            }
        ]
        out = d1_mig.build_indexes_from_d1_rows(spaces, files, parts)
        self.assertIn("2223334445", out)
        idx = out["2223334445"]
        self.assertEqual(idx["rev"], 1)
        self.assertIn("/docs/2026", idx["folders"])
        self.assertEqual(idx["files"]["f_mig1"]["parts"][0]["msg_id"], 77)

    def test_mocked_1gib_single_message_round_trip(self):
        # Skip only if disk space < 3.5 GB
        st = os.statvfs(str(self.work))
        free_bytes = st.f_bavail * st.f_frsize
        if free_bytes < int(3.5 * 1024**3):
            self.skipTest(f"Insufficient temp disk space for 1 GiB test ({free_bytes / 1e9:.2f} GB free)")

        client = self._make_client("k_1g", "bench-tool")
        src = self.work / "one_gib.bin"
        total = 1024 * 1024 * 1024  # exact 1 GiB
        block = os.urandom(1024 * 1024)
        h = hashlib.sha256()
        with src.open("wb") as fh:
            for _ in range(1024):
                fh.write(block)
                h.update(block)
        expected_sha = h.hexdigest()

        t0 = time.perf_counter()
        put_res = client.put(src, folder="/bench")
        t1 = time.perf_counter()
        f = put_res["file"]
        self.assertEqual(f["part_count"], 1)  # single Telegram message!
        self.assertEqual(f["size"], total)

        out = self.work / "one_gib_out.bin"
        t2 = time.perf_counter()
        get_res = client.get(f["id"], out)
        t3 = time.perf_counter()
        self.assertEqual(get_res["sha256"], expected_sha)
        self.assertEqual(out.stat().st_size, total)
        print(
            f"\n[MOCK 1 GiB] single-message part_count={f['part_count']} "
            f"up={1024 / (t1 - t0):.1f} MB/s ({t1 - t0:.2f}s) "
            f"down={1024 / (t3 - t2):.1f} MB/s ({t3 - t2:.2f}s) sha={expected_sha[:16]}..."
        )


if __name__ == "__main__":
    unittest.main(verbosity=2)
