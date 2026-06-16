import io
import logging

from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import Response
from PIL import Image

from src.core.transparency import image_to_png_bytes, make_transparent
from src.processing.pipeline import process_pdf
from web.dependencies import verify_api_key
from web.security import (
    validate_image,
    validate_pdf_extension,
    validate_pdf_header,
    validate_pdf_size,
    sanitize_filename,
    secure_filename_for_download,
)

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(verify_api_key)])


@router.post("/api/sign")
async def sign_single(
    pdf: UploadFile = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if len(signer_name) > 200:
        raise HTTPException(400, "Nama penandatangan terlalu panjang")

    try:
        validate_pdf_extension(pdf.filename)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    header = await pdf.read(5)
    try:
        validate_pdf_header(header)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    pdf_bytes = header + await pdf.read()
    try:
        validate_pdf_size(pdf_bytes)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    sig_bytes = await signature_image.read()

    try:
        validate_image(sig_bytes)
        pil_image = Image.open(io.BytesIO(sig_bytes))
        transparent = make_transparent(pil_image)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    image_bytes = image_to_png_bytes(transparent)
    aspect_ratio = transparent.width / transparent.height if transparent.height else 1.0

    try:
        result_bytes = process_pdf(pdf_bytes, signer_name, image_bytes, aspect_ratio)
    except Exception:
        log.exception("Gagal memproses PDF")
        raise HTTPException(500, "Gagal memproses PDF")

    safe_name = sanitize_filename(pdf.filename)
    output_filename = secure_filename_for_download(
        safe_name.replace(".pdf", "") + "_signed.pdf"
    )

    return Response(
        content=result_bytes,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{output_filename}"',
        },
    )
