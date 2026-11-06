import importlib
import json
import os
import sys
import tempfile
import unittest
import uuid
from pathlib import Path
from unittest import mock
from unittest.mock import MagicMock

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

# Setelah sys.path, sebelum import web.security (yang menjalankan autoload
# web/__init__.py): kredensial asli di .env developer tidak boleh bocor
# ke lingkungan test.
os.environ["PDF_SIGNER_NO_DOTENV"] = "1"

# Mock fitz before any module imports it (for CLI test)
sys.modules.setdefault("fitz", MagicMock())

from src.core.models import PLACEHOLDER
from src.core.transparency import make_transparent
from web.security import (
    MAX_IMAGE_PIXELS,
    sanitize_filename,
    validate_pdf_extension,
    validate_pdf_header,
    validate_pdf_size,
)


class SmokeTestCore(unittest.TestCase):
    def test_make_transparent(self):
        image = Image.new("RGB", (120, 80), color=(255, 255, 255))
        for x in range(20, 100):
            for y in range(20, 60):
                image.putpixel((x, y), (0, 0, 0))

        result = make_transparent(image, white_threshold=250, alpha_softness=15)
        self.assertEqual(result.mode, "RGBA")
        alpha_channel = np.array(result.getchannel("A"))
        self.assertEqual(alpha_channel.shape, (80, 120))
        self.assertTrue((alpha_channel == 0).any())

    def test_placeholder_constant(self):
        self.assertEqual(PLACEHOLDER, "{{SIGNATURE}}")

    def test_cli_no_pdfs_exits_gracefully(self):
        from cli.main import main

        with tempfile.TemporaryDirectory() as tmpdir:
            input_dir = Path(tmpdir) / "input"
            output_dir = Path(tmpdir) / "output"
            input_dir.mkdir()
            output_dir.mkdir()

            signature_path = Path(tmpdir) / "sig.png"
            Image.new("RGB", (10, 10), color=(0, 0, 0)).save(signature_path)

            argv_backup = sys.argv
            try:
                sys.argv = [
                    "cli/main.py",
                    "--input", str(input_dir),
                    "--output", str(output_dir),
                    "--name", "Jane Doe",
                    "--signature", str(signature_path),
                    "--workers", "1",
                ]
                main()
            finally:
                sys.argv = argv_backup

            self.assertTrue(output_dir.exists())
            self.assertFalse(any(output_dir.iterdir()))


class TestSecurity(unittest.TestCase):
    def test_sanitize_filename_preserves_dot(self):
        self.assertEqual(sanitize_filename("doc_1.pdf"), "doc_1.pdf")

    def test_sanitize_filename_strips_path(self):
        self.assertNotIn("/", sanitize_filename("../etc/passwd.pdf"))

    def test_sanitize_filename_fallback(self):
        self.assertEqual(sanitize_filename(None, "fallback"), "fallback")

    def test_validate_pdf_extension_valid(self):
        validate_pdf_extension("test.pdf")  # should not raise

    def test_validate_pdf_extension_invalid(self):
        with self.assertRaises(ValueError):
            validate_pdf_extension("test.txt")

    def test_validate_pdf_extension_none(self):
        with self.assertRaises(ValueError):
            validate_pdf_extension(None)

    def test_validate_pdf_header_valid(self):
        validate_pdf_header(b"%PDF-1.7")  # should not raise

    def test_validate_pdf_header_invalid(self):
        with self.assertRaises(ValueError):
            validate_pdf_header(b"not a pdf")

    def test_validate_pdf_header_too_short(self):
        with self.assertRaises(ValueError):
            validate_pdf_header(b"abcd")

    def test_validate_pdf_size_ok(self):
        validate_pdf_size(b"small file")  # should not raise

    def test_validate_pdf_size_too_large(self):
        import web.security
        orig = web.security.MAX_UPLOAD_BYTES
        web.security.MAX_UPLOAD_BYTES = 10
        try:
            with self.assertRaises(ValueError):
                validate_pdf_size(b"x" * 20)
        finally:
            web.security.MAX_UPLOAD_BYTES = orig

    def test_validate_image_decompression_bomb(self):
        import web.security as sec
        orig = sec.MAX_IMAGE_PIXELS
        sec.MAX_IMAGE_PIXELS = 100
        try:
            from PIL import Image
            import io
            img = Image.new("RGB", (10, 10))
            buf = io.BytesIO()
            img.save(buf, format="PNG")
            buf.seek(0)
            sec.validate_image(buf.read())
        finally:
            sec.MAX_IMAGE_PIXELS = orig


# ---------------------------------------------------------------------------
# Autentikasi & hardening web
# ---------------------------------------------------------------------------

_MODULE_ORDER = [
    "web.auth",
    "web.dependencies",
    "web.routers.auth",
    "web.routers.sign",
    "web.routers.bulk",
    "web.routers.preview",
    "web.app",
]

_ENV_KEYS = (
    "LOGIN_USERNAME",
    "LOGIN_PASSWORD",
    "SESSION_SECRET",
    "API_KEY",
    "AUTH_REQUIRED",
    "APP_ENV",
)


def _reload_web_app():
    """Muat ulang modul web agar membaca nilai env yang sedang dipatch."""
    for name in _MODULE_ORDER:
        module = importlib.import_module(name)
        importlib.reload(module)
    return sys.modules["web.app"].app


class _WebEnvTestCase(unittest.TestCase):
    """Base: patch env, muat ulang aplikasi, siapkan TestClient."""

    ENV: dict = {}

    @classmethod
    def setUpClass(cls):
        cls._env_patcher = mock.patch.dict(os.environ, cls.ENV, clear=False)
        cls._env_patcher.start()
        for key in _ENV_KEYS:
            if key not in cls.ENV:
                os.environ.pop(key, None)
        cls.app = _reload_web_app()
        from fastapi.testclient import TestClient

        cls.client = TestClient(cls.app)

    @classmethod
    def tearDownClass(cls):
        cls._env_patcher.stop()
        _reload_web_app()

    @classmethod
    def new_client(cls, ip="testclient"):
        from fastapi.testclient import TestClient

        return TestClient(cls.app, client=(ip, 50000))

    @staticmethod
    def status_probe(client):
        """Endpoint ber-auth tapi murah: 401 = belum masuk, 404 = sudah masuk."""
        return client.get(f"/api/bulk/tasks/{uuid.uuid4().hex}/status")


class TestAuthEndpoints(_WebEnvTestCase):
    ENV = {
        "LOGIN_USERNAME": "alice",
        "LOGIN_PASSWORD": "correct horse battery staple",
        "SESSION_SECRET": "0123456789abcdef0123456789abcdef",
        "SESSION_TTL_HOURS": "4",
    }

    def test_protected_endpoint_requires_session(self):
        self.assertEqual(self.status_probe(self.client).status_code, 401)

    def test_session_endpoint_is_public(self):
        res = self.client.get("/api/session")
        self.assertEqual(res.status_code, 200)
        data = res.json()
        self.assertFalse(data["authenticated"])
        self.assertTrue(data["login_enabled"])

    def test_config_does_not_leak_secrets(self):
        res = self.client.get("/api/config")
        self.assertEqual(res.status_code, 200)
        data = res.json()
        self.assertNotIn("api_key", data)
        self.assertTrue(data["login_enabled"])

    def test_login_rejects_wrong_password(self):
        client = self.new_client()
        res = client.post(
            "/api/login", json={"username": "alice", "password": "wrong"}
        )
        self.assertEqual(res.status_code, 401)
        self.assertIn("detail", res.json())
        self.assertEqual(self.status_probe(client).status_code, 401)

    def test_login_sets_httponly_cookie_and_grants_access(self):
        client = self.new_client()
        res = client.post(
            "/api/login", json={"username": "alice", "password": "correct horse battery staple"}
        )
        self.assertEqual(res.status_code, 200)
        self.assertEqual(res.json()["mode"], "password")

        raw = res.headers.get_list("set-cookie")
        cookie_line = ";".join(raw).lower()
        self.assertIn("httponly", cookie_line)
        self.assertIn("samesite=lax", cookie_line)
        self.assertNotIn("secure", cookie_line)  # APP_ENV bukan produksi

        self.assertEqual(self.status_probe(client).status_code, 404)

        session = client.get("/api/session").json()
        self.assertTrue(session["authenticated"])
        self.assertEqual(session["username"], "alice")

    def test_tampered_cookie_is_rejected(self):
        from web.auth import COOKIE_NAME, sign_session

        client = self.new_client()
        token = sign_session({"sub": "alice"})
        client.cookies.set(COOKIE_NAME, token + "tampered")
        self.assertEqual(self.status_probe(client).status_code, 401)

    def test_logout_clears_session(self):
        client = self.new_client()
        client.post("/api/login", json={"username": "alice", "password": "correct horse battery staple"})
        self.assertEqual(self.status_probe(client).status_code, 404)
        client.post("/api/logout")
        self.assertEqual(self.status_probe(client).status_code, 401)

    def test_docs_enabled_outside_production(self):
        res = self.client.get("/docs")
        self.assertEqual(res.status_code, 200)
        self.assertIn("text/html", res.headers.get("content-type", ""))

    def test_oversized_body_rejected_before_parsing(self):
        import web.app as app_module

        client = self.new_client()
        with mock.patch.object(app_module, "_BODY_LIMIT", 64):
            res = client.post(
                "/api/login",
                content=b'{"username":"' + b"x" * 200 + b'"}',
                headers={"content-type": "application/json"},
            )
        self.assertEqual(res.status_code, 413)

    def test_sign_endpoint_rate_limited_per_ip(self):
        client = self.new_client()
        client.post("/api/login", json={"username": "alice", "password": "correct horse battery staple"})
        statuses = [client.post("/api/sign").status_code for _ in range(15)]
        self.assertIn(429, statuses)
        # Sebelum kuota habis, request ditolak karena tidak ada file — bukan 401.
        self.assertTrue(any(code == 422 for code in statuses))


class TestProductionHardening(_WebEnvTestCase):
    ENV = {
        "LOGIN_USERNAME": "alice",
        "LOGIN_PASSWORD": "s3cret",
        "SESSION_SECRET": "0123456789abcdef0123456789abcdef",
        "APP_ENV": "production",
    }

    def test_api_docs_disabled_in_production(self):
        self.assertIsNone(self.app.docs_url)
        self.assertIsNone(self.app.openapi_url)
        res = self.client.get("/openapi.json")
        # Tidak pernah mengembalikan spesifikasi OpenAPI (jatuh ke fallback SPA).
        self.assertNotIn("swagger", res.text.lower())
        self.assertNotIn('"openapi"', res.text)

    def test_security_headers_always_present(self):
        res = self.client.get("/api/health")
        self.assertEqual(res.headers.get("x-content-type-options"), "nosniff")
        self.assertEqual(res.headers.get("x-frame-options"), "DENY")
        self.assertIn("frame-ancestors 'none'", res.headers.get("content-security-policy", ""))

    def test_cookie_secure_flag_follows_scheme_not_app_env(self):
        """APP_ENV=production + http tetap mengirim kuki tanpa Secure
        (login gagal diam-diam kalau browser menolak kuki Secure di http);
        lewat https baru diberi flag Secure."""
        from fastapi.testclient import TestClient

        payload = {"username": "alice", "password": "s3cret"}

        http_res = self.client.post("/api/login", json=payload)
        self.assertEqual(http_res.status_code, 200)
        http_cookie = ";".join(http_res.headers.get_list("set-cookie")).lower()
        self.assertNotIn("secure", http_cookie)

        https_client = TestClient(self.app, base_url="https://testserver")
        https_res = https_client.post("/api/login", json=payload)
        self.assertEqual(https_res.status_code, 200)
        https_cookie = ";".join(https_res.headers.get_list("set-cookie")).lower()
        self.assertIn("secure", https_cookie)


class TestLegacyApiKeyAuth(_WebEnvTestCase):
    ENV = {
        "API_KEY": "unit-test-key-123",
        "AUTH_REQUIRED": "true",
    }

    def test_endpoint_rejects_missing_key(self):
        self.assertEqual(self.status_probe(self.client).status_code, 403)

    def test_endpoint_accepts_valid_key(self):
        res = self.status_probe_with_key("unit-test-key-123")
        self.assertEqual(res.status_code, 404)

    def status_probe_with_key(self, key):
        client = self.new_client()
        return client.get(
            f"/api/bulk/tasks/{uuid.uuid4().hex}/status",
            headers={"X-API-Key": key},
        )

    def test_session_reports_api_key_mode(self):
        client = self.new_client()
        data = client.get(
            "/api/session", headers={"X-API-Key": "unit-test-key-123"}
        ).json()
        self.assertTrue(data["authenticated"])
        self.assertFalse(data["login_enabled"])

    def test_config_still_never_returns_key(self):
        data = self.client.get("/api/config").json()
        self.assertNotIn("api_key", data)
        self.assertNotIn("unit-test-key-123", json.dumps(data))

    def test_login_accepts_api_key_as_password(self):
        client = self.new_client()
        ok = client.post(
            "/api/login", json={"username": "", "password": "unit-test-key-123"}
        )
        self.assertEqual(ok.status_code, 200)
        self.assertEqual(ok.json()["mode"], "api_key")

        bad = client.post(
            "/api/login", json={"username": "", "password": "wrong-key"}
        )
        self.assertEqual(bad.status_code, 401)


class TestLoginLockout(_WebEnvTestCase):
    ENV = {
        "LOGIN_USERNAME": "alice",
        "LOGIN_PASSWORD": "correct horse battery staple",
        "SESSION_SECRET": "0123456789abcdef0123456789abcdef",
    }

    def test_lockout_after_repeated_failures(self):
        from web.auth import MAX_FAILURES

        client = self.new_client(ip="203.0.113.10")
        for _ in range(MAX_FAILURES):
            res = client.post(
                "/api/login", json={"username": "alice", "password": "wrong"}
            )
            self.assertEqual(res.status_code, 401)

        # Kredensial benar pun tetap ditolak selama masa kunci.
        res = client.post(
            "/api/login",
            json={"username": "alice", "password": "correct horse battery staple"},
        )
        self.assertEqual(res.status_code, 429)

        # IP lain tidak terdampak.
        other = self.new_client(ip="203.0.113.11")
        res = other.post(
            "/api/login",
            json={"username": "alice", "password": "correct horse battery staple"},
        )
        self.assertEqual(res.status_code, 200)

    def test_successful_login_resets_counter(self):
        from web.auth import MAX_FAILURES

        client = self.new_client(ip="203.0.113.12")
        for _ in range(MAX_FAILURES - 1):
            res = client.post(
                "/api/login", json={"username": "alice", "password": "wrong"}
            )
            self.assertEqual(res.status_code, 401)
        res = client.post(
            "/api/login",
            json={"username": "alice", "password": "correct horse battery staple"},
        )
        self.assertEqual(res.status_code, 200)


class TestAuthUnitFunctions(unittest.TestCase):
    def setUp(self):
        self._patcher = mock.patch.dict(
            os.environ,
            {
                "SESSION_SECRET": "unit-secret-0123456789",
                "LOGIN_USERNAME": "alice",
                "LOGIN_PASSWORD": "s3cret",
                "SESSION_TTL_HOURS": "4",
            },
            clear=False,
        )
        self._patcher.start()

    def tearDown(self):
        self._patcher.stop()

    def test_sign_and_verify_roundtrip(self):
        from web.auth import sign_session, verify_session

        token = sign_session({"sub": "alice"})
        payload = verify_session(token)
        self.assertIsNotNone(payload)
        self.assertEqual(payload["sub"], "alice")
        self.assertGreater(payload["exp"], payload["iat"])

    def test_tampered_token_rejected(self):
        from web.auth import sign_session, verify_session

        token = sign_session({"sub": "alice"})
        self.assertIsNotNone(verify_session(token))

        # Signature diubah / dipotong
        self.assertIsNone(verify_session(token + "x"))
        self.assertIsNone(verify_session(token[:-1]))

        # Isi payload diubah (posisi tengah: semua bit berarti)
        payload, _, signature = token.partition(".")
        idx = len(payload) // 2
        swapped = "A" if payload[idx] != "A" else "B"
        forged_payload = payload[:idx] + swapped + payload[idx + 1:]
        self.assertIsNone(verify_session(f"{forged_payload}.{signature}"))

        self.assertIsNone(verify_session(""))
        self.assertIsNone(verify_session(None))
        self.assertIsNone(verify_session("not-a-token"))
        self.assertIsNone(verify_session("onlyonepart"))

    def test_expired_token_rejected(self):
        from web.auth import sign_session, verify_session

        self.assertIsNone(verify_session(sign_session({"sub": "alice"}, ttl=-5)))

    def test_token_signed_with_other_secret_rejected(self):
        from web.auth import sign_session, verify_session

        token = sign_session({"sub": "alice"})
        with mock.patch.dict(os.environ, {"SESSION_SECRET": "another-secret-value"}):
            self.assertIsNone(verify_session(token))

    def test_credentials_match(self):
        from web.auth import credentials_match

        self.assertTrue(credentials_match("alice", "s3cret"))
        self.assertFalse(credentials_match("alice", "wrong"))
        self.assertFalse(credentials_match("mallory", "s3cret"))

    def test_cookie_secure_flag_follows_request_scheme(self):
        from starlette.responses import Response

        from web.auth import set_session_cookie

        over_http = Response()
        set_session_cookie(over_http, "alice", secure=False)
        cookie = over_http.headers["set-cookie"].lower()
        self.assertNotIn("secure", cookie)
        self.assertIn("httponly", cookie)

        over_https = Response()
        set_session_cookie(over_https, "alice", secure=True)
        cookie = over_https.headers["set-cookie"].lower()
        self.assertIn("secure", cookie)
        self.assertIn("httponly", cookie)

    def test_login_throttle_locks_only_offending_key(self):
        from web.auth import LoginThrottle

        throttle = LoginThrottle(max_failures=3, lockout_seconds=60, window_seconds=60)
        for _ in range(3):
            self.assertFalse(throttle.is_locked("10.0.0.1"))
            throttle.record_failure("10.0.0.1")
        self.assertTrue(throttle.is_locked("10.0.0.1"))
        self.assertFalse(throttle.is_locked("10.0.0.2"))
        throttle.reset("10.0.0.1")
        self.assertFalse(throttle.is_locked("10.0.0.1"))


class TestRateLimiter(unittest.TestCase):
    def test_blocks_after_limit_then_recovers(self):
        from web.ratelimit import SlidingWindowLimiter

        limiter = SlidingWindowLimiter(max_calls=3, period=60)
        start = 1000.0
        self.assertTrue(all(limiter.allow("ip", now=start + i) for i in range(3)))
        self.assertFalse(limiter.allow("ip", now=start + 3))
        self.assertTrue(limiter.allow("other", now=start + 3))
        # Lewat jendela waktu, kuota pulih.
        self.assertTrue(limiter.allow("ip", now=start + 61))


class TestTaskStoreHardening(unittest.TestCase):
    def test_unknown_ids_never_accumulate(self):
        from web.session import store

        before = len(store._access_counts)
        for _ in range(200):
            self.assertIsNone(store.get(uuid.uuid4().hex, check_rate_limit=True))
        self.assertEqual(len(store._access_counts), before)

    def test_remove_deletes_temp_dir_immediately(self):
        from web.session import store

        task = store.create()
        temp_dir = task.temp_dir
        self.assertTrue(os.path.isdir(temp_dir))
        store.remove(task.task_id)
        self.assertIsNone(store.get(task.task_id))
        self.assertFalse(os.path.isdir(temp_dir))


class TestDotenvLoader(unittest.TestCase):
    """web/__init__.py memuat .env agar start telanjang di Windows/Linux
    tidak diam-diam berjalan tanpa kredensial."""

    @staticmethod
    def _write(tmp: str, content: str) -> Path:
        p = Path(tmp) / ".env"
        p.write_text(content, encoding="utf-8")
        return p

    def test_read_dotenv_parses_comments_and_quotes(self):
        from web import read_dotenv

        with tempfile.TemporaryDirectory() as tmp:
            p = self._write(
                tmp,
                "# baris komentar\n"
                "\n"
                "APP_ENV=production   # komentar inline\n"
                "LOGIN_USERNAME=admin\n"
                'LOGIN_PASSWORD="with space"\n'
                "SESSION_SECRET='abc123'\n"
                "BARE=value with spaces\n"
                "TANPA_TANDA_SAMA\n"
                'PASSWORD_WITH_HASH="p#1"\n',
            )
            d = read_dotenv(p)
        self.assertEqual(d["APP_ENV"], "production")
        self.assertEqual(d["LOGIN_USERNAME"], "admin")
        self.assertEqual(d["LOGIN_PASSWORD"], "with space")
        self.assertEqual(d["SESSION_SECRET"], "abc123")
        self.assertEqual(d["BARE"], "value with spaces")
        self.assertEqual(d["PASSWORD_WITH_HASH"], "p#1")
        self.assertNotIn("TANPA_TANDA_SAMA", d)

    def test_read_dotenv_missing_file_returns_empty(self):
        from web import read_dotenv

        self.assertEqual(read_dotenv("/nonexistent/nope.env"), {})

    def test_apply_dotenv_fills_missing_but_never_overrides(self):
        from web import apply_dotenv

        with tempfile.TemporaryDirectory() as tmp:
            p = self._write(tmp, "LOGIN_USERNAME=fileuser\nLOGIN_PASSWORD=filepass\n")
            with mock.patch.dict(os.environ, {"LOGIN_USERNAME": "shelluser"}, clear=False):
                os.environ.pop("LOGIN_PASSWORD", None)
                applied = apply_dotenv(p)
                self.assertEqual(os.environ["LOGIN_USERNAME"], "shelluser")
                self.assertEqual(os.environ["LOGIN_PASSWORD"], "filepass")
                self.assertEqual(applied, {"LOGIN_PASSWORD": "filepass"})
                os.environ.pop("LOGIN_PASSWORD", None)

    def test_apply_dotenv_override_replaces_existing(self):
        from web import apply_dotenv

        with tempfile.TemporaryDirectory() as tmp:
            p = self._write(tmp, "LOGIN_USERNAME=fileuser\n")
            with mock.patch.dict(os.environ, {"LOGIN_USERNAME": "shelluser"}, clear=False):
                apply_dotenv(p, override=True)
                self.assertEqual(os.environ["LOGIN_USERNAME"], "fileuser")

    def test_autoload_is_disabled_in_tests(self):
        # PDF_SIGNER_NO_DOTENV=1 di-set di awal test_main.py sebelum import
        # web pertama; jika autoload tetap jalan, kredensial asli dari .env
        # developer akan bocor dan TestLegacyApiKeyAuth akan gagal.
        self.assertTrue(os.environ.get("PDF_SIGNER_NO_DOTENV"))


if __name__ == "__main__":
    unittest.main()
