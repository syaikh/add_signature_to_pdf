import os

from fastapi import Header, HTTPException

AUTH_REQUIRED = os.environ.get("AUTH_REQUIRED", "false").lower() == "true"
API_KEY = os.environ.get("API_KEY", "")


async def verify_api_key(x_api_key: str = Header(None)) -> bool:
    if not AUTH_REQUIRED:
        return True
    if not API_KEY:
        return True
    if x_api_key != API_KEY:
        raise HTTPException(status_code=403, detail="Invalid API key")
    return True
