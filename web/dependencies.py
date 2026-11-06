import os

from fastapi import Header, HTTPException, Request

from web.auth import COOKIE_NAME, login_enabled, verify_session
from web.security import check_api_key

API_KEY = os.environ.get("API_KEY", "")
AUTH_REQUIRED = os.environ.get("AUTH_REQUIRED", "false").lower() == "true" or bool(API_KEY)


async def verify_api_key(x_api_key: str = Header(None)) -> bool:
    """Autentikasi klien non-browser (curl, script) via header X-API-Key."""
    if not AUTH_REQUIRED:
        return True
    try:
        check_api_key(x_api_key, API_KEY)
        return True
    except RuntimeError:
        raise HTTPException(status_code=500, detail="Konfigurasi server tidak lengkap")
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc))


async def require_login(request: Request, x_api_key: str = Header(None)) -> bool:
    """Gerbang semua endpoint data.

    Urutan: kuki sesi (browser) → X-API-Key (script) → mode tanpa autentikasi.
    Respons 401 dipakai frontend untuk kembali ke layar login.
    """
    token = request.cookies.get(COOKIE_NAME)
    if token and verify_session(token) is not None:
        return True

    if AUTH_REQUIRED and API_KEY:
        try:
            check_api_key(x_api_key, API_KEY)
            return True
        except RuntimeError:
            raise HTTPException(status_code=500, detail="Konfigurasi server tidak lengkap")
        except PermissionError as exc:
            if login_enabled():
                raise HTTPException(status_code=401, detail="unauthorized")
            raise HTTPException(status_code=403, detail=str(exc))

    if login_enabled():
        raise HTTPException(status_code=401, detail="unauthorized")

    if AUTH_REQUIRED:
        raise HTTPException(status_code=500, detail="Konfigurasi server tidak lengkap")

    return True
