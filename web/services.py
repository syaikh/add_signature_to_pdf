import io
import logging

from fastapi import UploadFile, HTTPException
from PIL import Image

from src.core.transparency import image_to_png_bytes, make_transparent
from src.processing.pipeline import process_pdf
from web.security import (
    validate_image,
    validate_pdf_extension,
    validate_pdf_header,
    validate_pdf_size,
    sanitize_filename,
    secure_filename_for_download,
)

log = logging.getLogger(__name__)


def validate_and_read_pdf(pdf: UploadFile) -> bytes:
    validate_pdf_extension(pdf.filename)
    header = pdf.file.read(5)
    validate_pdf_header(header)
    pdf_bytes = header + pdf.file.read()
    validate_pdf_size(pdf_bytes)
    return pdf_bytes


def prepare_signature_image(sig_bytes: bytes) -> tuple[bytes, float]:
    validate_image(sig_bytes)
    pil_image = Image.open(io.BytesIO(sig_bytes))
    transparent = make_transparent(pil_image)
    image_bytes = image_to_png_bytes(transparent)
    aspect_ratio = transparent.width / transparent.height if transparent.height else 1.0
    return image_bytes, aspect_ratio


def process_signing_request(
    pdf: UploadFile,
    signature_image: UploadFile,
    signer_name: str,
) -> tuple[bytes, str]:
    try:
        pdf_bytes = validate_and_read_pdf(pdf)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    try:
        sig_bytes = signature_image.file.read()
        image_bytes, aspect_ratio = prepare_signature_image(sig_bytes)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    try:
        result_bytes = process_pdf(pdf_bytes, signer_name, image_bytes, aspect_ratio)
    except Exception:
        log.exception("Gagal memproses PDF")
        raise HTTPException(500, "Gagal memproses PDF")

    safe_name = sanitize_filename(pdf.filename)
    output_filename = secure_filename_for_download(
        safe_name.replace(".pdf", "") + "_signed.pdf"
    )
    return result_bytes, output_filename
