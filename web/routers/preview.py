import io
import logging

import fitz
from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from PIL import Image

from src.core.layout import PageLayout
from src.core.models import PLACEHOLDER
from src.core.transparency import make_transparent
from src.processing.pipeline import process_pdf
from web.dependencies import verify_api_key

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(verify_api_key)])


@router.post("/api/preview/detect")
async def detect_placeholders(
    pdf: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if not pdf.filename or not pdf.filename.lower().endswith(".pdf"):
        raise HTTPException(400, "File PDF tidak valid")

    pdf_bytes = await pdf.read()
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
    pdf_bytes = await pdf.read()
    sig_bytes = await signature_image.read()

    try:
        pil_image = Image.open(io.BytesIO(sig_bytes))
        transparent = make_transparent(pil_image)
    except Exception:
        raise HTTPException(400, "Gambar tanda tangan tidak valid")

    aspect_ratio = transparent.width / transparent.height if transparent.height else 1.0

    try:
        result_bytes = process_pdf(pdf_bytes, signer_name, transparent, aspect_ratio)
    except Exception as exc:
        log.exception("Gagal memproses PDF")
        raise HTTPException(500, f"Gagal memproses PDF: {exc}")

    from fastapi.responses import Response
    output_filename = pdf.filename.replace(".pdf", "") + "_signed.pdf" if pdf.filename else "signed.pdf"

    return Response(
        content=result_bytes,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{output_filename}"',
        },
    )
