"""Session token dan helper login (hanya stdlib, tanpa dependensi tambahan).

Token sesi ditandatangani dengan HMAC-SHA256 memakai ``SESSION_SECRET``.
Kredensial login dibaca dari ``LOGIN_USERNAME`` / ``LOGIN_PASSWORD``.
"""

import base64
import hashlib
import hmac
import json
import logging
import os
import secrets
import threading
import time

log = logging.getLogger(__name__)

COOKIE_NAME = "pdfsign_session"
DEFAULT_TTL_HOURS = 4
MAX_FAILURES = 10
LOCKOUT_SECONDS = 15 * 60
FAILURE_WINDOW_SECONDS = 15 * 60
MAX_THROTTLE_ENTRIES = 10_000

# Dipakai hanya bila SESSION_SECRET tidak diatur (sesi hilang saat restart).
_EPHEMERAL_SECRET = secrets.token_bytes(32)
_secret_warned = False


def _b64e(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _b64d(data: str) -> bytes:
    return base64.urlsafe_b64decode(data + "=" * (-len(data) % 4))


def login_credentials() -> tuple[str, str]:
    return (
        os.environ.get("LOGIN_USERNAME", "").strip(),
        os.environ.get("LOGIN_PASSWORD", ""),
    )


def login_enabled() -> bool:
    username, password = login_credentials()
    return bool(username and password)


def session_ttl_seconds() -> int:
    raw = os.environ.get("SESSION_TTL_HOURS", str(DEFAULT_TTL_HOURS))
    try:
        hours = int(raw)
    except ValueError:
        hours = DEFAULT_TTL_HOURS
    return max(1, hours) * 3600


def is_secure_cookie() -> bool:
    """Kuki ditandai Secure hanya di produksi (wajib sudah HTTPS)."""
    return os.environ.get("APP_ENV", "development").lower() == "production"


def session_secret() -> bytes:
    global _secret_warned
    raw = os.environ.get("SESSION_SECRET", "").strip()
    if raw:
        return raw.encode("utf-8")
    if login_enabled() and not _secret_warned:
        _secret_warned = True
        log.warning(
            "SESSION_SECRET belum diatur: semua sesi akan hilang saat server "
            "restart. Hasilkan dengan: python3 -c \"import secrets; "
            "print(secrets.token_hex(32))\""
        )
    return _EPHEMERAL_SECRET


def sign_session(payload: dict, ttl: int | None = None) -> str:
    now = int(time.time())
    body = dict(payload)
    body.setdefault("iat", now)
    body["exp"] = now + (ttl if ttl is not None else session_ttl_seconds())
    encoded = _b64e(json.dumps(body, separators=(",", ":"), sort_keys=True).encode("utf-8"))
    signature = hmac.new(session_secret(), encoded.encode("ascii"), hashlib.sha256).digest()
    return f"{encoded}.{_b64e(signature)}"


def verify_session(token: str | None) -> dict | None:
    """Kembalikan payload bila tanda tangan valid dan belum kedaluwarsa."""
    if not token or "." not in token:
        return None
    encoded, _, signature = token.partition(".")
    if not encoded or not signature:
        return None
    try:
        expected = hmac.new(
            session_secret(), encoded.encode("ascii"), hashlib.sha256
        ).digest()
        provided = _b64d(signature)
    except (ValueError, TypeError):
        return None
    if not hmac.compare_digest(expected, provided):
        return None
    try:
        payload = json.loads(_b64d(encoded))
    except (ValueError, TypeError):
        return None
    if not isinstance(payload, dict):
        return None
    exp = payload.get("exp")
    if not isinstance(exp, (int, float)) or exp < time.time():
        return None
    return payload


def set_session_cookie(response, username: str, ttl: int | None = None, secure: bool | None = None) -> str:
    """Tulis kuki sesi.

    ``secure`` dihitung dari skema permintaan sungguhan (http/https, sudah
    memperhitungkan ``--proxy-headers``), bukan dari ``APP_ENV`` — menebak
    salah membuat login gagal diam-diam (browser menolak kuki ``Secure``
    yang datang lewat http, atau melewatkan flag di deployment tanpa TLS).
    """
    token = sign_session({"sub": username}, ttl)
    response.set_cookie(
        key=COOKIE_NAME,
        value=token,
        max_age=ttl if ttl is not None else session_ttl_seconds(),
        path="/",
        httponly=True,
        samesite="lax",
        secure=is_secure_cookie() if secure is None else secure,
    )
    return token


def clear_session_cookie(response) -> None:
    response.delete_cookie(key=COOKIE_NAME, path="/", samesite="lax")


def _fingerprint(value: str) -> bytes:
    """Hash berukuran tetap agar perbandingan tidak bocor lewat panjang input."""
    return hashlib.sha256(value.encode("utf-8", "surrogatepass")).digest()


def credentials_match(username: str, password: str) -> bool:
    expected_user, expected_password = login_credentials()
    user_ok = secrets.compare_digest(_fingerprint(username), _fingerprint(expected_user))
    pass_ok = secrets.compare_digest(_fingerprint(password), _fingerprint(expected_password))
    return user_ok and pass_ok


class LoginThrottle:
    """Penguncian per-IP setelah terlalu banyak percobaan login gagal.

    Hanya IP penyerang yang dikunci — bukan seluruh kantor.
    """

    def __init__(
        self,
        max_failures: int = MAX_FAILURES,
        lockout_seconds: int = LOCKOUT_SECONDS,
        window_seconds: int = FAILURE_WINDOW_SECONDS,
    ):
        self.max_failures = max_failures
        self.lockout_seconds = lockout_seconds
        self.window_seconds = window_seconds
        self._lock = threading.Lock()
        self._entries: dict[str, dict] = {}

    def _prune_locked(self, now: float) -> None:
        if len(self._entries) < 512:
            return
        expired = [
            key
            for key, entry in self._entries.items()
            if entry["locked_until"] <= now
            and now - entry["window_start"] > self.window_seconds
        ]
        for key in expired:
            self._entries.pop(key, None)
        if len(self._entries) > MAX_THROTTLE_ENTRIES:
            self._entries.clear()

    def is_locked(self, key: str, now: float | None = None) -> bool:
        now = time.time() if now is None else now
        with self._lock:
            self._prune_locked(now)
            entry = self._entries.get(key)
            return bool(entry and entry["locked_until"] > now)

    def record_failure(self, key: str, now: float | None = None) -> bool:
        now = time.time() if now is None else now
        with self._lock:
            entry = self._entries.get(key)
            if entry is None or now - entry["window_start"] > self.window_seconds:
                entry = {"failures": 0, "window_start": now, "locked_until": 0.0}
                self._entries[key] = entry
            entry["failures"] += 1
            if entry["failures"] >= self.max_failures:
                entry["locked_until"] = now + self.lockout_seconds
                entry["failures"] = 0
                entry["window_start"] = now
            return entry["locked_until"] > now

    def reset(self, key: str) -> None:
        with self._lock:
            self._entries.pop(key, None)


login_throttle = LoginThrottle()
