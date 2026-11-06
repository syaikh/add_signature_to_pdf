import asyncio
import io
import logging
import os

from fastapi import HTTPException, UploadFile
from PIL import Image

from src.core.transparency import image_to_png_bytes, make_transparent
from src.processing.pipeline import process_pdf
from web.security import (
    MAX_UPLOAD_BYTES,
    sanitize_filename,
    secure_filename_for_download,
    validate_image,
    validate_pdf_extension,
    validate_pdf_header,
    validate_pdf_size,
)

log = logging.getLogger(__name__)

# Batas pekerjaan MuPDF lintas seluruh permintaan — satu pengguna tidak boleh
# mampu membekukan server dengan mengirim banyak file sekaligus.
MAX_CONCURRENT_JOBS = max(1, int(os.environ.get("MAX_CONCURRENT_JOBS", "4")))
PROCESSING_SEMAPHORE = asyncio.Semaphore(MAX_CONCURRENT_JOBS)

_READ_CHUNK = 1024 * 1024


async def read_upload(upload: UploadFile, max_bytes: int) -> bytes:
    """Baca upload per-chunk dan berhenti segera setelah melewati batas."""
    chunks: list[bytes] = []
    total = 0
    while True:
        chunk = await upload.read(_READ_CHUNK)
        if not chunk:
            break
        total += len(chunk)
        if total > max_bytes:
            raise ValueError(f"File terlalu besar (maks {max_bytes // 1024 // 1024} MB)")
        chunks.append(chunk)
    return b"".join(chunks)


async def validate_and_read_pdf(pdf: UploadFile) -> bytes:
    validate_pdf_extension(pdf.filename)
    header = await pdf.read(5)
    validate_pdf_header(header)
    rest = await read_upload(pdf, MAX_UPLOAD_BYTES - len(header))
    data = header + rest
    validate_pdf_size(data)
    return data


def prepare_signature_image(sig_bytes: bytes) -> tuple[bytes, float]:
    validate_image(sig_bytes)
    pil_image = Image.open(io.BytesIO(sig_bytes))
    transparent = make_transparent(pil_image)
    image_bytes = image_to_png_bytes(transparent)
    aspect_ratio = transparent.width / transparent.height if transparent.height else 1.0
    return image_bytes, aspect_ratio


async def process_signing_request(
    pdf: UploadFile,
    signature_image: UploadFile,
    signer_name: str,
) -> tuple[bytes, str]:
    try:
        pdf_bytes = await validate_and_read_pdf(pdf)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    try:
        sig_bytes = await read_upload(signature_image, MAX_UPLOAD_BYTES)
        image_bytes, aspect_ratio = await asyncio.to_thread(
            prepare_signature_image, sig_bytes
        )
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    try:
        async with PROCESSING_SEMAPHORE:
            result_bytes = await asyncio.to_thread(
                process_pdf, pdf_bytes, signer_name, image_bytes, aspect_ratio
            )
    except Exception:
        log.exception("Gagal memproses PDF")
        raise HTTPException(500, "Gagal memproses PDF")

    safe_name = sanitize_filename(pdf.filename)
    output_filename = secure_filename_for_download(
        safe_name.replace(".pdf", "") + "_signed.pdf"
    )
    return result_bytes, output_filename
