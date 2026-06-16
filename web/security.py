import io
import os
import re
import secrets

from PIL import Image

MAX_UPLOAD_BYTES = int(os.environ.get("MAX_UPLOAD_SIZE_MB", "50")) * 1024 * 1024
MAX_BULK_FILES = 20
MAX_SIGNER_NAME_LENGTH = 200
MAX_IMAGE_PIXELS = int(os.environ.get("MAX_IMAGE_PIXELS", "50")) * 1024 * 1024  # 50 MP default


def validate_pdf_extension(filename: str | None) -> None:
    if not filename or not filename.lower().endswith(".pdf"):
        raise ValueError("File bukan PDF (ekstensi tidak valid)")


def validate_pdf_header(data: bytes) -> None:
    if len(data) < 5:
        raise ValueError("File terlalu kecil untuk PDF")
    if data[:5] != b"%PDF-":
        raise ValueError("File bukan PDF (magic bytes tidak valid)")


def validate_pdf_size(data: bytes) -> None:
    if len(data) > MAX_UPLOAD_BYTES:
        raise ValueError(f"File terlalu besar (maks {MAX_UPLOAD_BYTES // 1024 // 1024} MB)")


def validate_image(data: bytes) -> None:
    if len(data) > MAX_UPLOAD_BYTES:
        raise ValueError(f"Gambar terlalu besar (maks {MAX_UPLOAD_BYTES // 1024 // 1024} MB)")

    try:
        img = Image.open(io.BytesIO(data))
        if img.width * img.height > MAX_IMAGE_PIXELS:
            raise ValueError(f"Resolusi gambar terlalu besar (maks {MAX_IMAGE_PIXELS // 1024 // 1024} MP)")
        img.verify()
    except ValueError:
        raise
    except Exception:
        raise ValueError("Gambar tidak valid")


def sanitize_filename(filename: str | None, fallback: str = "document") -> str:
    if not filename:
        return fallback
    name, ext = os.path.splitext(filename)
    safe_name = re.sub(r'[^\w\.\- ]', '_', name)[:100]
    safe_ext = re.sub(r'[^\w\.]', '', ext)[:10]
    result = f"{safe_name}{safe_ext}".strip("._ ")
    return result or fallback


def secure_filename_for_download(filename: str) -> str:
    safe = re.sub(r'[^\w\.\- ]', '_', filename)[:200]
    safe = safe.strip("._ ")
    return safe or "document"


def check_api_key(provided: str | None, expected: str) -> None:
    if not expected:
        raise RuntimeError("Server misconfigured: API_KEY not set")
    if not provided:
        raise PermissionError("API key tidak disertakan")
    if not secrets.compare_digest(provided, expected):
        raise PermissionError("API key tidak valid")
