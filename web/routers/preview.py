import io
import logging

import fitz
from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import Response
from PIL import Image

from src.core.layout import PageLayout
from src.core.models import PLACEHOLDER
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


@router.post("/api/preview/detect")
async def detect_placeholders(
    pdf: UploadFile = File(...),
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

    doc = fitz.open(stream=pdf_bytes, filetype="pdf")

    pages = []
    try:
        for page_num, page in enumerate(doc.pages(), start=1):
            layout = PageLayout(page)
            placeholder_rects = page.search_for(PLACEHOLDER)
            name_rects = page.search_for(signer_name)

            placeholders = []
            for ph_rect in placeholder_rects:
                alignment = layout.get_alignment_block(ph_rect)
                placeholders.append({
                    "rect": {
                        "x0": ph_rect.x0, "y0": ph_rect.y0,
                        "x1": ph_rect.x1, "y1": ph_rect.y1,
                    },
                    "alignment": alignment.align,
                })

            pages.append({
                "page": page_num,
                "width": page.rect.width,
                "height": page.rect.height,
                "placeholders": placeholders,
                "found_names": [
                    {"x0": r.x0, "y0": r.y0, "x1": r.x1, "y1": r.y1}
                    for r in name_rects
                ],
            })
    finally:
        doc.close()

    return {"pages": pages, "total_pages": len(pages)}


@router.post("/api/preview/confirm")
async def confirm_and_sign(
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
