import asyncio
import logging

import fitz
from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from fastapi.responses import Response

from src.core.layout import PageLayout
from src.core.models import PLACEHOLDER
from web.dependencies import require_login
from web.ratelimit import rate_limit
from web.security import MAX_SIGNER_NAME_LENGTH
from web.services import PROCESSING_SEMAPHORE, process_signing_request, validate_and_read_pdf

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(require_login), Depends(rate_limit(20))])


def _detect_pages(pdf_bytes: bytes, signer_name: str) -> tuple[list[dict], int]:
    """Pembacaan PDF di thread terpisah agar event loop tidak macet."""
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
    return pages, len(pages)


@router.post("/api/preview/detect")
async def detect_placeholders(
    pdf: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if len(signer_name) > MAX_SIGNER_NAME_LENGTH:
        raise HTTPException(400, "Nama penandatangan terlalu panjang")

    try:
        pdf_bytes = await validate_and_read_pdf(pdf)
    except ValueError as exc:
        raise HTTPException(400, str(exc))

    async with PROCESSING_SEMAPHORE:
        pages, total_pages = await asyncio.to_thread(_detect_pages, pdf_bytes, signer_name)

    return {"pages": pages, "total_pages": total_pages}


@router.post("/api/preview/confirm")
async def confirm_and_sign(
    pdf: UploadFile = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if len(signer_name) > MAX_SIGNER_NAME_LENGTH:
        raise HTTPException(400, "Nama penandatangan terlalu panjang")

    result_bytes, output_filename = await process_signing_request(
        pdf, signature_image, signer_name
    )

    return Response(
        content=result_bytes,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{output_filename}"',
        },
    )
