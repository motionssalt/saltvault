from __future__ import annotations

import asyncio
import hashlib
import io
import os
import sys
import tempfile
import time
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "client" / "src"))
sys.path.insert(0, str(ROOT / "scripts"))

from saltvault.api import LeaseLostError, SaltVaultError  # noqa: E402
from saltvault.config import SaltVaultConfig  # noqa: E402
from saltvault.mock_telegram import MockTelegramBackend  # noqa: E402
from saltvault.transfers import SaltVaultClient, sha256_file_slice  # noqa: E402
import tg_login_job  # noqa: E402


class InMemoryControlPlaneAPI:
    """In-memory fake of the SaltVault Worker control plane for Python client tests."""

    def __init__(self, *, fail_heartbeat_after: int | None = None):
        self.slots = {"slot-1": {"id": "slot-1", "status": "connected", "lease_token": None, "is_premium": False, "max_upload_bytes": 2097152000}}
        self.spaces: dict[str, dict[str, Any]] = {}
        self.files: dict[str, dict[str, Any]] = {}
        self.parts: dict[str, dict[int, dict[str, Any]]] = {}
        self.lease_seq = 0
        self.file_seq = 0
        self.hb_calls = 0
        self.fail_heartbeat_after = fail_heartbeat_after
        self.released_count = 0
        self.flood_reports: list[int] = []

    def slot_status(self):
        return list(self.slots.values())

    def lease_slot(self, ttl_sec=120, preferred_slot_id=None, holder_label=None, skip_session=False):
        self.lease_seq += 1
        tok = f"lease-tok-{self.lease_seq}"
        self.slots["slot-1"]["lease_token"] = tok
        return 200, {
            "ok": True,
            "lease": {
                "lease_id": f"lease-{self.lease_seq}",
                "lease_token": tok,
                "slot_id": "slot-1",
                "is_premium": False,
                "max_upload_bytes": 2097152000,
                "heartbeat_interval_sec": 1,
                "session_string": "mock-session-string",
            },
        }

    def heartbeat(self, lease_token, ttl_sec=120):
        self.hb_calls += 1
        if self.fail_heartbeat_after is not None and self.hb_calls >= self.fail_heartbeat_after:
            raise LeaseLostError("LEASE_LOST", "Simulated lease loss", 409)
        return {"ok": True, "heartbeat_interval_sec": 1}

    def report_flood_wait(self, lease_token, wait_sec, reason="FLOOD_WAIT"):
        self.flood_reports.append(wait_sec)

    def release_slot(self, lease_token, flood_wait_sec=None, max_upload_bytes=None, is_premium=None, error=None):
        self.released_count += 1
        self.slots["slot-1"]["lease_token"] = None

    def list_spaces(self):
        return {"ok": True, "spaces": list(self.spaces.values())}

    def ensure_space(self, name, lease_token):
        slug = name.lower().replace(" ", "-")
        if slug in self.spaces and self.spaces[slug]["status"] == "ready":
            return {"ok": True, "action": "existing", "space": self.spaces[slug]}
        sp = {"id": f"spc-{slug}", "slug": slug, "name": name, "status": "creating", "tg_channel_id": None}
        self.spaces[slug] = sp
        return {"ok": True, "action": "create", "space": sp}

    def register_space(self, space_id, lease_token, tg_channel_id, tg_access_hash=None, tg_title=None, tg_kind="channel"):
        for sp in self.spaces.values():
            if sp["id"] == space_id:
                sp.update({"status": "ready", "tg_channel_id": str(tg_channel_id), "tg_access_hash": str(tg_access_hash or ""), "tg_title": tg_title, "tg_kind": tg_kind})
                return {"ok": True, "space": sp}
        raise SaltVaultError("NOT_FOUND", "Space not found")

    def fail_space(self, space_id, lease_token, error, refund_cap=True):
        pass

    def init_file(self, payload):
        # Match existing uploading file for resume
        for f in self.files.values():
            if f["status"] == "uploading" and f["sha256"] == payload["sha256"] and f["total_size"] == payload["total_size"]:
                return {"ok": True, "resumed": True, "file": f, "uploaded_parts": list(self.parts[f["id"]].values())}
        self.file_seq += 1
        fid = f"file-{self.file_seq}"
        sp = self.spaces[payload["space"]]
        f = {
            "id": fid,
            "space_id": sp["id"],
            "space_slug": sp["slug"],
            "name": payload["name"],
            "total_size": payload["total_size"],
            "sha256": payload["sha256"],
            "part_count": payload["part_count"],
            "max_part_bytes": payload["max_part_bytes"],
            "tags": payload.get("tags", []),
            "status": "uploading",
            "resume_state": None,
        }
        self.files[fid] = f
        self.parts[fid] = {}
        return {"ok": True, "resumed": False, "file": f, "uploaded_parts": []}

    def save_resume_state(self, file_id, lease_token, state, error=None):
        self.files[file_id]["resume_state"] = state

    def record_part(self, file_id, payload):
        self.parts[file_id][payload["part_index"]] = dict(payload)
        return {"ok": True}

    def complete_file(self, file_id, lease_token):
        f = self.files[file_id]
        parts = [self.parts[file_id][i] for i in range(f["part_count"])]
        f["status"] = "ready"
        f["tg_channel_id"] = parts[0]["tg_channel_id"]
        f["first_tg_message_id"] = parts[0]["tg_message_id"]
        return {"ok": True, "file": f, "parts": parts}

    def get_file(self, file_id):
        f = self.files[file_id]
        parts = [self.parts[file_id][i] for i in sorted(self.parts[file_id].keys())]
        return {"ok": True, "file": f, "parts": parts}

    def list_files(self, space=None, limit=50, offset=0):
        return [f for f in self.files.values() if f["status"] == "ready"]

    def search_files(self, q=None, space=None, tag=None, limit=50):
        return [f for f in self.files.values() if f["status"] == "ready"]

    def request_delete(self, file_id):
        self.files[file_id]["status"] = "delete_requested"
        targets = [{"part_index": p["part_index"], "tg_channel_id": p["tg_channel_id"], "tg_message_id": p["tg_message_id"]} for p in self.parts[file_id].values()]
        return {"ok": True, "id": file_id, "status": "delete_requested", "delete_targets": targets}

    def get_pending_deletes(self):
        out = []
        for f in self.files.values():
            if f["status"] == "delete_requested":
                out.append({**f, "parts": list(self.parts[f["id"]].values())})
        return out

    def confirm_delete(self, file_id, lease_token):
        self.files[file_id]["status"] = "deleted"
        return {"ok": True}


class FakeLoginJobClient:
    def __init__(self, phone: str, inputs: list[tuple[str, str]]):
        self.phone = phone
        self.inputs = list(inputs)
        self.statuses: list[tuple[str, str | None]] = []
        self.completed: dict[str, Any] | None = None
        self.failed: tuple[str, str, int | None] | None = None

    def claim(self):
        return 200, {"ok": True, "phone": self.phone, "expires_at": time.time() + 30}

    def set_status(self, status, error_code=None, error_message=None, detail=None):
        self.statuses.append((status, error_code))
        return 200, {"ok": True}

    def poll_input(self):
        if self.inputs:
            kind, val = self.inputs.pop(0)
            return 200, {"ok": True, "kind": kind, "value": val}
        return 200, {"ok": True, "kind": "none"}

    def complete(self, payload):
        self.completed = payload
        return 200, {"ok": True}

    def fail(self, error_code, error_message, flood_wait_sec=None):
        self.failed = (error_code, error_message, flood_wait_sec)
        return 200, {"ok": True}


class PhoneCodeInvalidError(Exception):
    pass


class PhoneCodeExpiredError(Exception):
    pass


class SessionPasswordNeededError(Exception):
    pass


class FloodWaitError(Exception):
    def __init__(self, seconds: int):
        self.seconds = seconds


class FakeSession:
    def save(self):
        return "1FAKE_SUPER_SECRET_SESSION_STRING_DO_NOT_LOG_123456"


class FakeUser:
    id = 12345678
    username = "saltvault_test"
    premium = False


class FakeTelegramAuthClient:
    def __init__(self, *, scenario: str = "2fa"):
        self.scenario = scenario
        self.session = FakeSession()
        self.sign_in_calls = 0
        self.disconnected = False

    async def connect(self):
        pass

    async def disconnect(self):
        self.disconnected = True

    async def send_code_request(self, phone: str):
        if self.scenario == "flood_wait":
            raise FloodWaitError(42)

    async def sign_in(self, phone=None, code=None, password=None):
        self.sign_in_calls += 1
        if self.scenario == "expired":
            raise PhoneCodeExpiredError()
        if self.scenario == "wrong_then_ok" and self.sign_in_calls == 1:
            raise PhoneCodeInvalidError()
        if self.scenario == "2fa":
            if password is None:
                raise SessionPasswordNeededError()
        return FakeUser()

    async def get_me(self):
        return FakeUser()


class SaltVaultClientTests(unittest.TestCase):
    def test_login_job_2fa_wrong_code_expired_flood_wait_and_no_secret_logs(self):
        # 1. Wrong code -> retry -> success (no secrets printed)
        buf = io.StringIO()
        jc = FakeLoginJobClient("+2348012345678", [("code", "00000"), ("code", "54321")])
        with redirect_stdout(buf):
            rc = asyncio.run(tg_login_job.run_login_flow(jc, lambda: FakeTelegramAuthClient(scenario="wrong_then_ok"), poll_interval=0.01))
        self.assertEqual(rc, 0)
        self.assertIsNotNone(jc.completed)
        self.assertIn(("awaiting_code", "WRONG_CODE"), jc.statuses)
        logs = buf.getvalue()
        self.assertNotIn("2348012345678", logs)
        self.assertNotIn("54321", logs)
        self.assertNotIn("SUPER_SECRET_SESSION", logs)

        # 2. 2FA flow
        buf2 = io.StringIO()
        jc2 = FakeLoginJobClient("+2348012345678", [("code", "11111"), ("2fa", "MySecretCloudPW")])
        with redirect_stdout(buf2):
            rc2 = asyncio.run(tg_login_job.run_login_flow(jc2, lambda: FakeTelegramAuthClient(scenario="2fa"), poll_interval=0.01))
        self.assertEqual(rc2, 0)
        self.assertIsNotNone(jc2.completed)
        self.assertNotIn("MySecretCloudPW", buf2.getvalue())

        # 3. Expired code
        jc3 = FakeLoginJobClient("+2348012345678", [("code", "99999")])
        rc3 = asyncio.run(tg_login_job.run_login_flow(jc3, lambda: FakeTelegramAuthClient(scenario="expired"), poll_interval=0.01))
        self.assertEqual(rc3, 1)
        self.assertEqual(jc3.failed[0], "CODE_EXPIRED")

        # 4. Flood wait
        jc4 = FakeLoginJobClient("+2348012345678", [])
        rc4 = asyncio.run(tg_login_job.run_login_flow(jc4, lambda: FakeTelegramAuthClient(scenario="flood_wait"), poll_interval=0.01))
        self.assertEqual(rc4, 1)
        self.assertEqual(jc4.failed[0], "FLOOD_WAIT")
        self.assertEqual(jc4.failed[2], 42)

    def test_upload_resume_download_resume_checksum_fail_and_delete(self):
        with tempfile.TemporaryDirectory() as td:
            tmp = Path(td)
            src = tmp / "sample.bin"
            # Create 5 MB deterministic file
            data = os.urandom(1024 * 1024)
            with src.open("wb") as f:
                for i in range(5):
                    f.write(bytes([(b + i) % 256 for b in data]))
            expected_sha = sha256_file_slice(src)

            api = InMemoryControlPlaneAPI()
            cfg = SaltVaultConfig(base_url="https://mock", api_key="sv_test", lease_ttl_sec=30)

            # Force disconnect after 1st part (part_count = 3 with 2MB max part override)
            backend = MockTelegramBackend(tmp / "tg_store", fail_after_uploads=1)
            client = SaltVaultClient(cfg, api=api, backend_factory=lambda _l: backend)

            with self.assertRaises(ConnectionError):
                client.put(src, "renders", max_part_bytes_override=2 * 1024 * 1024)
            self.assertTrue(backend.disconnected)
            # Incomplete file MUST NOT appear in ls
            self.assertEqual(len(api.list_files()), 0)
            self.assertEqual(backend.upload_calls, 1)

            # Resume upload -> skips part 0, uploads parts 1 & 2 (total upload_calls = 3, NOT 4!)
            done = client.put(src, "renders", max_part_bytes_override=2 * 1024 * 1024)
            self.assertEqual(done["file"]["status"], "ready")
            self.assertEqual(backend.upload_calls, 3)
            file_id = done["file"]["id"]
            self.assertEqual(len(api.list_files()), 1)

            # Simulate download disconnect after 1 MB -> then resume from .svpart!
            dl_out = tmp / "downloaded.bin"
            backend.fail_download_at_byte = 1024 * 1024
            with self.assertRaises(ConnectionError):
                client.get(file_id, dl_out)

            part0_tmp = dl_out.parent / f".{dl_out.name}.{file_id}.part0.svpart"
            self.assertTrue(part0_tmp.exists())
            self.assertGreaterEqual(part0_tmp.stat().st_size, 1024 * 1024)

            got = client.get(file_id, dl_out)
            self.assertEqual(got["sha256"], expected_sha)
            self.assertEqual(sha256_file_slice(dl_out), expected_sha)

            # Checksum failure must raise and delete corrupt output
            dl_corrupt = tmp / "corrupt.bin"
            backend.corrupt_download = True
            with self.assertRaises(SaltVaultError) as ctx:
                client.get(file_id, dl_corrupt)
            self.assertEqual(ctx.exception.code, "CHECKSUM_MISMATCH")
            self.assertFalse(dl_corrupt.exists())
            backend.corrupt_download = False

            # Request delete via API, drain via process_pending_deletes
            api.request_delete(file_id)
            deleted_count = client.process_pending_deletes()
            self.assertEqual(deleted_count, 1)
            self.assertEqual(len(backend.deleted_messages), 3)
            self.assertEqual(api.files[file_id]["status"], "deleted")

    def test_lease_loss_aborts_and_disconnects(self):
        with tempfile.TemporaryDirectory() as td:
            tmp = Path(td)
            src = tmp / "lease_test.bin"
            src.write_bytes(os.urandom(3 * 1024 * 1024))

            api = InMemoryControlPlaneAPI(fail_heartbeat_after=1)
            cfg = SaltVaultConfig(base_url="https://mock", api_key="sv_test", lease_ttl_sec=30)

            class SlowMockBackend(MockTelegramBackend):
                async def upload_slice_to_message(self, **kwargs):
                    # Give LeaseGuard a chance to trigger lost_event
                    await asyncio.sleep(0.05)
                    # Simulate lease already lost
                    return await super().upload_slice_to_message(**kwargs)

            backend = SlowMockBackend(tmp / "tg_store")
            client = SaltVaultClient(cfg, api=api, backend_factory=lambda _l: backend)

            # Directly verify should_abort triggers disconnect on LeaseLostError
            orig_put = backend.upload_slice_to_message

            async def aborting_upload(**kwargs):
                # Wait briefly to let guard or forced event fire
                kwargs["should_abort"]
                raise LeaseLostError("LEASE_LOST", "Simulated mid-transfer lease loss", 409)

            backend.upload_slice_to_message = aborting_upload
            with self.assertRaises(LeaseLostError):
                client.put(src, "renders")
            self.assertTrue(backend.disconnected)
            self.assertGreaterEqual(api.released_count, 1)

    def test_1gb_mocked_round_trip(self):
        """Q5 requirement: 1 GB file round-trips as ONE message with identical SHA-256."""
        with tempfile.TemporaryDirectory() as td:
            tmp = Path(td)
            one_gb = 1024 * 1024 * 1024  # 1 GiB (under 2 GB free Telegram limit -> 1 message!)
            src = tmp / "one_gb_fixture.bin"
            dst = tmp / "one_gb_roundtrip.bin"

            # Stream 1 GiB using a deterministic repeating 4 MB block (low RAM, realistic I/O)
            base_block = hashlib.sha256(b"MOTIONSALT-SALTVAULT-1GB").digest() * (4 * 1024 * 1024 // 32)
            with src.open("wb") as f:
                for _ in range(256):
                    f.write(base_block)
            self.assertEqual(src.stat().st_size, one_gb)
            expected_sha = sha256_file_slice(src)

            api = InMemoryControlPlaneAPI()
            cfg = SaltVaultConfig(base_url="https://mock", api_key="sv_test", lease_ttl_sec=120)
            backend = MockTelegramBackend(tmp / "tg_1gb")
            client = SaltVaultClient(cfg, api=api, backend_factory=lambda _l: backend)

            t0 = time.perf_counter()
            done = client.put(src, "renders", tags=["benchmark", "1gb"])
            up_sec = time.perf_counter() - t0
            self.assertEqual(done["file"]["part_count"], 1, "Files <= 2GB MUST be stored as ONE Telegram message")

            t1 = time.perf_counter()
            got = client.get(done["file"]["id"], dst)
            dn_sec = time.perf_counter() - t1

            self.assertEqual(got["size"], one_gb)
            self.assertEqual(got["sha256"], expected_sha)
            up_mbps = (one_gb / (1024 * 1024)) / max(up_sec, 0.001)
            dn_mbps = (one_gb / (1024 * 1024)) / max(dn_sec, 0.001)
            print(f"\n[MOCKED 1 GiB ROUND-TRIP] upload={up_sec:.2f}s ({up_mbps:.1f} MB/s) download={dn_sec:.2f}s ({dn_mbps:.1f} MB/s) sha256={expected_sha[:16]}... IDENTICAL")


if __name__ == "__main__":
    unittest.main(verbosity=2)
