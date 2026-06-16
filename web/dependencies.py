import os

from fastapi import Header, HTTPException

from web.security import check_api_key

API_KEY = os.environ.get("API_KEY", "")
AUTH_REQUIRED = os.environ.get("AUTH_REQUIRED", "false").lower() == "true" or bool(API_KEY)


async def verify_api_key(x_api_key: str = Header(None)) -> bool:
    if not AUTH_REQUIRED:
        return True
    try:
        check_api_key(x_api_key, API_KEY)
        return True
    except RuntimeError:
        raise HTTPException(status_code=500, detail="Konfigurasi server tidak lengkap")
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc))
