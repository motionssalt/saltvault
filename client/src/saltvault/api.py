from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
from typing import Any, Optional


class SaltVaultError(RuntimeError):
    def __init__(self, code: str, message: str, status: int = 0, extra: Optional[dict[str, Any]] = None):
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message
        self.status = status
        self.extra = extra or {}


class LeaseLostError(SaltVaultError):
    """Raised when the slot lease expires, is revoked, or heartbeat returns 409."""


class SaltVaultAPI:
    def __init__(self, base_url: str, api_key: str, timeout: float = 30.0):
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.timeout = timeout

    def _request(
        self,
        method: str,
        path: str,
        payload: Optional[dict[str, Any]] = None,
        params: Optional[dict[str, Any]] = None,
    ) -> tuple[int, dict[str, Any]]:
        url = f"{self.base_url}{path}"
        if params:
            qs = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None and v != ""})
            if qs:
                url = f"{url}?{qs}"
        headers = {
            "Authorization": f"Bearer {self.api_key}",
            "Accept": "application/json",
            "User-Agent": "saltvault-python/0.2.0",
        }
        data = None
        if payload is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data, headers=headers, method=method.upper())
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                raw = resp.read().decode("utf-8")
                return resp.status, json.loads(raw) if raw else {"ok": True}
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", errors="replace")
            try:
                body = json.loads(raw)
            except Exception:
                body = {"ok": False, "error": {"code": f"HTTP_{e.code}", "message": raw[:200]}}
            return e.code, body

    def _unwrap(self, status: int, body: dict[str, Any], allow_statuses: tuple[int, ...] = ()) -> dict[str, Any]:
        if status in allow_statuses or (200 <= status < 300 and body.get("ok", True)):
            return body
        err = body.get("error") or {}
        code = str(err.get("code") or f"HTTP_{status}")
        msg = str(err.get("message") or "Request failed")
        if code == "LEASE_LOST":
            raise LeaseLostError(code, msg, status, err)
        raise SaltVaultError(code, msg, status, err)

    # --- Key identity & tool channel metadata ---
    def whoami(self) -> dict[str, Any]:
        st, body = self._request("GET", "/api/v1/whoami")
        return self._unwrap(st, body)

    # --- Slots ---
    def slot_status(self) -> list[dict[str, Any]]:
        st, body = self._request("GET", "/api/v1/slots/status")
        return self._unwrap(st, body).get("slots", [])

    def lease_slot(
        self,
        ttl_sec: int = 300,
        preferred_slot_id: Optional[str] = None,
        holder_label: Optional[str] = None,
        skip_session: bool = False,
    ) -> tuple[int, dict[str, Any]]:
        payload: dict[str, Any] = {"ttl_sec": ttl_sec, "skip_session": skip_session}
        if preferred_slot_id:
            payload["preferred_slot_id"] = preferred_slot_id
        if holder_label:
            payload["holder_label"] = holder_label
        return self._request("POST", "/api/v1/slots/lease", payload)

    def heartbeat(self, lease_token: str, ttl_sec: int = 300) -> dict[str, Any]:
        st, body = self._request("POST", "/api/v1/slots/heartbeat", {"lease_token": lease_token, "ttl_sec": ttl_sec})
        return self._unwrap(st, body)

    def report_flood_wait(self, lease_token: str, seconds: int, reason: str = "") -> None:
        self._request(
            "POST",
            "/api/v1/slots/flood-wait",
            {"lease_token": lease_token, "seconds": int(seconds), "reason": reason[:160]},
        )

    def release_slot(self, lease_token: str, cooldown_sec: Optional[int] = None) -> None:
        payload: dict[str, Any] = {"lease_token": lease_token}
        if cooldown_sec is not None:
            payload["cooldown_sec"] = int(cooldown_sec)
        self._request("POST", "/api/v1/slots/release", payload)

    # --- Spaces (per-tool private channels) ---
    def list_spaces(self) -> dict[str, Any]:
        st, body = self._request("GET", "/api/v1/spaces")
        return self._unwrap(st, body)

    def ensure_space(self, name: Optional[str], lease_token: str) -> dict[str, Any]:
        payload: dict[str, Any] = {"lease_token": lease_token}
        if name:
            payload["name"] = name
        st, body = self._request("POST", "/api/v1/spaces/ensure", payload)
        return self._unwrap(st, body, allow_statuses=(202,))

    def register_space(
        self,
        space_id: str,
        lease_token: str,
        tg_channel_id: str | int,
        tg_access_hash: Optional[str | int] = None,
        tg_title: Optional[str] = None,
        tg_kind: str = "channel",
    ) -> dict[str, Any]:
        st, body = self._request(
            "POST",
            "/api/v1/spaces/register",
            {
                "space_id": space_id,
                "lease_token": lease_token,
                "tg_channel_id": str(tg_channel_id),
                "tg_access_hash": str(tg_access_hash) if tg_access_hash is not None else None,
                "tg_title": tg_title,
                "tg_kind": tg_kind,
            },
        )
        return self._unwrap(st, body)

    def fail_space(self, space_id: str, lease_token: str, error: str, refund_cap: bool = True) -> None:
        self._request(
            "POST",
            "/api/v1/spaces/fail",
            {"space_id": space_id, "lease_token": lease_token, "error": error, "refund_cap": refund_cap},
        )

    def attach_space(
        self,
        name: str,
        tg_channel_id: str | int,
        tg_access_hash: Optional[str | int] = None,
        tg_title: Optional[str] = None,
        tg_kind: str = "channel",
    ) -> dict[str, Any]:
        st, body = self._request(
            "POST",
            "/api/v1/spaces/attach",
            {
                "name": name,
                "tg_channel_id": str(tg_channel_id),
                "tg_access_hash": str(tg_access_hash) if tg_access_hash is not None else None,
                "tg_title": tg_title,
                "tg_kind": tg_kind,
            },
        )
        return self._unwrap(st, body)
