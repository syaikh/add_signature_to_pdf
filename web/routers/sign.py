import io
import logging

from fastapi import APIRouter, Depends, File, Form, UploadFile, HTTPException
from PIL import Image

from src.core.transparency import make_transparent
from src.processing.pipeline import process_pdf
from web.dependencies import verify_api_key

log = logging.getLogger(__name__)
router = APIRouter(dependencies=[Depends(verify_api_key)])


@router.post("/api/sign")
async def sign_single(
    pdf: UploadFile = File(...),
    signature_image: UploadFile = File(...),
    signer_name: str = Form(...),
):
    if not pdf.filename or not pdf.filename.lower().endswith(".pdf"):
        raise HTTPException(400, "File PDF tidak valid")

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
    output_filename = pdf.filename.replace(".pdf", "") + "_signed.pdf"

    return Response(
        content=result_bytes,
        media_type="application/pdf",
        headers={
            "Content-Disposition": f'attachment; filename="{output_filename}"',
        },
    )
