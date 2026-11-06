"""Endpoint autentikasi: login, logout, dan info sesi."""

import logging

from fastapi import APIRouter, Depends, Header, HTTPException, Request, Response
from pydantic import BaseModel, Field

from web.auth import (
    COOKIE_NAME,
    clear_session_cookie,
    credentials_match,
    login_enabled,
    login_throttle,
    session_ttl_seconds,
    set_session_cookie,
    verify_session,
)
from web.dependencies import API_KEY, AUTH_REQUIRED
from web.security import check_api_key
from web.ratelimit import client_key, rate_limit

log = logging.getLogger(__name__)
router = APIRouter()


class LoginRequest(BaseModel):
    username: str = Field(default="", max_length=200)
    password: str = Field(default="", max_length=512)


def _api_key_valid(x_api_key: str | None) -> bool:
    if not (AUTH_REQUIRED and API_KEY) or not x_api_key:
        return False
    try:
        check_api_key(x_api_key, API_KEY)
    except (RuntimeError, PermissionError):
        return False
    return True


@router.post("/api/login", dependencies=[Depends(rate_limit(20))])
async def login(payload: LoginRequest, request: Request, response: Response):
    ip = client_key(request)

    if login_throttle.is_locked(ip):
        raise HTTPException(
            status_code=429,
            detail="Terlalu banyak percobaan login. Buka kunci dalam 15 menit.",
        )

    if not login_enabled():
        if AUTH_REQUIRED and API_KEY:
            # Mode lama: kunci API dipasok pengguna, bukan server.
            if not _api_key_valid(payload.password):
                login_throttle.record_failure(ip)
                raise HTTPException(status_code=401, detail="API key tidak valid")
            login_throttle.reset(ip)
            return {"ok": True, "mode": "api_key", "expires_in": 0}
        raise HTTPException(
            status_code=400,
            detail="Login belum dikonfigurasi di server (LOGIN_USERNAME/LOGIN_PASSWORD)",
        )

    if not credentials_match(payload.username, payload.password):
        login_throttle.record_failure(ip)
        log.warning("Login gagal dari %s", ip)
        raise HTTPException(status_code=401, detail="Username atau password salah")

    login_throttle.reset(ip)
    ttl = session_ttl_seconds()
    # Skema nyata dari permintaan: uvicorn --proxy-headers sudah mengisi
    # scope["scheme"] dari X-Forwarded-Proto saat ada proxy tepercaya.
    set_session_cookie(
        response,
        payload.username,
        ttl,
        secure=request.url.scheme == "https",
    )
    log.info("Login berhasil dari %s", ip)
    return {"ok": True, "mode": "password", "expires_in": ttl}


@router.post("/api/logout")
async def logout(request: Request, response: Response):
    payload = verify_session(request.cookies.get(COOKIE_NAME))
    if payload:
        log.info("Logout dari %s", client_key(request))
    clear_session_cookie(response)
    return {"ok": True}


@router.get("/api/session")
async def session_info(
    request: Request,
    x_api_key: str | None = Header(None, alias="X-API-Key"),
):
    """Status autentikasi untuk SPA.

    Selalu terbuka untuk publik — tidak pernah mengembalikan rahasia apa pun.
    """
    payload = verify_session(request.cookies.get(COOKIE_NAME))
    via_api_key = _api_key_valid(x_api_key)

    if not login_enabled():
        return {
            "authenticated": via_api_key or not AUTH_REQUIRED,
            "login_enabled": False,
            "auth_required": AUTH_REQUIRED,
            "via": "api_key" if via_api_key else "none",
            "username": None,
        }

    return {
        "authenticated": payload is not None,
        "login_enabled": True,
        "auth_required": True,
        "via": "password" if payload is not None else "none",
        "username": (payload or {}).get("sub"),
    }
