#!/usr/bin/env python3
"""
SaltVault interactive Telegram login job for GitHub Actions.

Security rules:
- Receives ONLY the opaque JOB_ID via workflow_dispatch input.
- Derives per-job bearer token from HMAC-SHA256(JOB_AUTH_SECRET, job_id).
- Fetches phone, verification code, and optional 2FA password exclusively from
  the Worker over HTTPS (where they are stored encrypted and wiped on read).
- NEVER prints phone numbers, codes, 2FA passwords, or session strings to logs.
- Disconnects immediately after uploading the encrypted session string.
"""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request
from typing import Any, Callable, Optional

PART_SIZE_BYTES = 524288  # 512 KB official MTProto max part size
DEFAULT_FREE_MAX_PARTS = 4000
DEFAULT_PREMIUM_MAX_PARTS = 8000


def derive_job_token(secret: str, job_id: str) -> str:
    return hmac.new(secret.encode("utf-8"), job_id.encode("utf-8"), hashlib.sha256).hexdigest()


def mask_phone(phone: str) -> str:
    digits = "".join(ch for ch in phone if ch.isdigit() or ch == "+")
    if len(digits) <= 6:
        return "***"
    return f"{digits[:4]}***{digits[-4:]}"


class WorkerJobClient:
    def __init__(self, base_url: str, job_id: str, job_token: str):
        self.base_url = base_url.rstrip("/")
        self.job_id = job_id
        self.job_token = job_token

    def _req(self, method: str, suffix: str, payload: Optional[dict[str, Any]] = None) -> tuple[int, dict[str, Any]]:
        url = f"{self.base_url}/api/jobs/login/{self.job_id}/{suffix}"
        headers = {
            "Authorization": f"Bearer {self.job_token}",
            "Content-Type": "application/json",
            "User-Agent": "saltvault-login-job/1.0",
        }
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                raw = resp.read().decode("utf-8")
                return resp.status, json.loads(raw) if raw else {"ok": True}
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", errors="replace")
            try:
                return e.code, json.loads(raw)
            except Exception:
                return e.code, {"ok": False, "error": {"message": f"HTTP {e.code}"}}

    def claim(self) -> tuple[int, dict[str, Any]]:
        return self._req("POST", "claim", {})

    def set_status(
        self,
        status: str,
        error_code: Optional[str] = None,
        error_message: Optional[str] = None,
        detail: Optional[dict[str, Any]] = None,
    ) -> tuple[int, dict[str, Any]]:
        return self._req(
            "POST",
            "status",
            {
                "status": status,
                "error_code": error_code,
                "error_message": error_message,
                "detail": detail or {},
            },
        )

    def poll_input(self) -> tuple[int, dict[str, Any]]:
        return self._req("GET", "input")

    def complete(self, payload: dict[str, Any]) -> tuple[int, dict[str, Any]]:
        return self._req("POST", "complete", payload)

    def fail(self, error_code: str, error_message: str, flood_wait_sec: Optional[int] = None) -> tuple[int, dict[str, Any]]:
        body: dict[str, Any] = {"error_code": error_code, "error_message": error_message}
        if flood_wait_sec is not None:
            body["flood_wait_sec"] = int(flood_wait_sec)
        return self._req("POST", "fail", body)


async def fetch_live_max_upload_bytes(client: Any, is_premium: bool) -> int:
    """Queries live Telegram upload_max_fileparts_* from help.getAppConfig."""
    default_parts = DEFAULT_PREMIUM_MAX_PARTS if is_premium else DEFAULT_FREE_MAX_PARTS
    try:
        from telethon.tl.functions.help import GetAppConfigRequest  # type: ignore

        app_cfg = await client(GetAppConfigRequest(hash=0))
        cfg_obj = getattr(app_cfg, "config", app_cfg)
        mapping: dict[str, Any] = {}
        for item in getattr(cfg_obj, "value", []) or []:
            key = getattr(item, "key", None)
            val_obj = getattr(item, "value", None)
            val = getattr(val_obj, "value", None)
            if key and val is not None:
                mapping[key] = val
        parts_key = "upload_max_fileparts_premium" if is_premium else "upload_max_fileparts_default"
        raw_parts = mapping.get(parts_key)
        if isinstance(raw_parts, (int, float)) and raw_parts >= 1000:
            return int(raw_parts) * PART_SIZE_BYTES
    except Exception:
        pass
    return default_parts * PART_SIZE_BYTES


async def wait_for_input(
    job_client: WorkerJobClient,
    expected_kind: str,
    deadline_ts: float,
    poll_interval: float = 2.5,
) -> Optional[str]:
    while time.time() < deadline_ts:
        status, data = job_client.poll_input()
        if status == 410 or data.get("aborted"):
            return None
        if status == 200 and data.get("kind") == expected_kind and data.get("value"):
            return str(data["value"])
        await asyncio.sleep(poll_interval)
    return None


async def run_login_flow(
    job_client: WorkerJobClient,
    make_telegram_client: Callable[[], Any],
    poll_interval: float = 2.5,
) -> int:
    st, claim = job_client.claim()
    if st != 200 or not claim.get("ok"):
        print(f"Login job claim aborted (HTTP {st}).")
        return 1

    phone = str(claim["phone"])
    expires_at = float(claim.get("expires_at") or (time.time() + 300))
    phone_masked = mask_phone(phone)
    print(f"Starting Telegram login flow for {phone_masked} (no secrets logged).")

    tg = make_telegram_client()
    try:
        await tg.connect()
        try:
            await tg.send_code_request(phone)
        except Exception as exc:
            name = type(exc).__name__
            if name == "FloodWaitError":
                wait_sec = int(getattr(exc, "seconds", 60))
                job_client.fail("FLOOD_WAIT", f"Telegram asked to wait {wait_sec}s before requesting another code.", wait_sec)
                print(f"FLOOD_WAIT ({wait_sec}s) during send_code_request.")
                return 1
            if name in ("PhoneNumberInvalidError", "PhoneNumberBannedError"):
                job_client.fail(name, f"Telegram rejected phone number ({name}).")
                print(f"Rejected phone number: {name}")
                return 1
            job_client.fail("SEND_CODE_FAILED", f"Could not request Telegram code ({name}).")
            print(f"send_code_request failed: {name}")
            return 1

        job_client.set_status("awaiting_code")
        print("Code requested. Waiting for user input via encrypted Worker channel.")

        signed_in = False
        code_attempts = 0
        while not signed_in and code_attempts < 3:
            code = await wait_for_input(job_client, "code", expires_at, poll_interval=poll_interval)
            if not code:
                job_client.fail("LOGIN_TIMEOUT", "Timed out waiting for verification code.")
                print("Timed out or cancelled waiting for verification code.")
                return 1

            code_attempts += 1
            try:
                await tg.sign_in(phone=phone, code=code)
                signed_in = True
            except Exception as exc:
                name = type(exc).__name__
                if name == "SessionPasswordNeededError":
                    print("2FA required. Prompting user on /connect page.")
                    job_client.set_status("awaiting_2fa")
                    pw_attempts = 0
                    while not signed_in and pw_attempts < 3:
                        pw = await wait_for_input(job_client, "2fa", expires_at, poll_interval=poll_interval)
                        if not pw:
                            job_client.fail("LOGIN_TIMEOUT", "Timed out waiting for 2FA password.")
                            return 1
                        pw_attempts += 1
                        try:
                            await tg.sign_in(password=pw)
                            signed_in = True
                        except Exception as pw_exc:
                            pw_name = type(pw_exc).__name__
                            if pw_name == "PasswordHashInvalidError" and pw_attempts < 3:
                                job_client.set_status(
                                    "awaiting_2fa",
                                    error_code="WRONG_2FA",
                                    error_message="Incorrect 2FA password. Please try again.",
                                )
                                continue
                            if pw_name == "FloodWaitError":
                                w = int(getattr(pw_exc, "seconds", 60))
                                job_client.fail("FLOOD_WAIT", f"Telegram asked to wait {w}s.", w)
                                return 1
                            job_client.fail(pw_name, f"2FA verification failed ({pw_name}).")
                            return 1
                    break
                if name == "PhoneCodeInvalidError" and code_attempts < 3:
                    job_client.set_status(
                        "awaiting_code",
                        error_code="WRONG_CODE",
                        error_message="Incorrect verification code. Please check Telegram and try again.",
                    )
                    continue
                if name == "PhoneCodeExpiredError":
                    job_client.fail("CODE_EXPIRED", "Verification code expired. Start a new login to get a fresh code.")
                    return 1
                if name == "FloodWaitError":
                    w = int(getattr(exc, "seconds", 60))
                    job_client.fail("FLOOD_WAIT", f"Telegram asked to wait {w}s.", w)
                    return 1
                job_client.fail(name, f"Sign-in failed ({name}).")
                print(f"sign_in failed: {name}")
                return 1

        if not signed_in:
            job_client.fail("TOO_MANY_ATTEMPTS", "Too many invalid attempts. Please start again.")
            return 1

        me = await tg.get_me()
        is_premium = bool(getattr(me, "premium", False))
        max_upload_bytes = await fetch_live_max_upload_bytes(tg, is_premium)
        session_str = tg.session.save()

        comp_status, _ = job_client.complete(
            {
                "session_string": session_str,
                "tg_user_id": getattr(me, "id", None),
                "tg_username": getattr(me, "username", None),
                "is_premium": is_premium,
                "max_upload_bytes": max_upload_bytes,
                "phone_masked": phone_masked,
            }
        )
        if comp_status != 200:
            print(f"Failed to store session on Worker (HTTP {comp_status}).")
            return 1

        print(f"Login succeeded for slot. Premium={is_premium}, max_upload_bytes={max_upload_bytes}.")
        return 0
    finally:
        try:
            await tg.disconnect()
        except Exception:
            pass


def main() -> int:
    base_url = os.environ.get("SALTVAULT_URL", "").strip()
    job_id = os.environ.get("LOGIN_JOB_ID", "").strip()
    job_secret = os.environ.get("JOB_AUTH_SECRET", "").strip()
    api_id = os.environ.get("TELEGRAM_API_ID", "").strip()
    api_hash = os.environ.get("TELEGRAM_API_HASH", "").strip()

    if not all([base_url, job_id, job_secret, api_id, api_hash]):
        print("Missing required environment variables for login job.", file=sys.stderr)
        return 1

    from telethon import TelegramClient  # type: ignore
    from telethon.sessions import StringSession  # type: ignore

    job_token = derive_job_token(job_secret, job_id)
    jc = WorkerJobClient(base_url, job_id, job_token)

    def make_client():
        return TelegramClient(StringSession(), int(api_id), api_hash)

    return asyncio.run(run_login_flow(jc, make_client))


if __name__ == "__main__":
    raise SystemExit(main())
