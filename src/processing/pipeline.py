import logging
from typing import Optional

import fitz
from PIL import Image

from src.core.dimensions import compute_img_dimensions
from src.core.layout import PageLayout
from src.core.models import PLACEHOLDER
from src.core.position import compute_signature_position
from src.core.transparency import image_to_png_bytes
from src.pdf.space_finder import (
    find_nearest_rect_above,
    find_nearest_rect_below,
    find_space_above_placeholder,
    find_space_below_placeholder,
)
from src.pdf.writer import remove_placeholder_and_insert_image

log = logging.getLogger(__name__)


def process_pdf(
    pdf_bytes: bytes,
    signer_name: str,
    signature_image: Image.Image,
    aspect_ratio: float,
) -> bytes:
    image_bytes = image_to_png_bytes(signature_image)

    doc = fitz.open(stream=pdf_bytes, filetype="pdf")

    try:
        for page_index, page in enumerate(doc.pages(), start=1):
            layout = PageLayout(page)

            placeholder_rects = page.search_for(PLACEHOLDER)
            name_rects = page.search_for(signer_name)

            all_text_rects = []
            for block in layout.blocks:
                for line in block.lines:
                    all_text_rects.append(line.rect)

            for ph_rect in placeholder_rects:
                space_above = find_space_above_placeholder(ph_rect, all_text_rects)
                space_below = find_space_below_placeholder(ph_rect, all_text_rects)
                name_rect = find_nearest_rect_below(ph_rect, name_rects)
                text_above_rect = find_nearest_rect_above(ph_rect, all_text_rects)

                if space_above is not None and space_below is not None:
                    space_above_height = space_above.y1 - space_above.y0
                    space_below_height = space_below.y1 - space_below.y0
                    if space_below_height > space_above_height:
                        space_rect = space_below
                    else:
                        space_rect = space_above
                elif space_below is not None:
                    space_rect = space_below
                elif space_above is not None:
                    space_rect = space_above
                else:
                    space_rect = None

                upper_boundary = None
                lower_boundary = None
                if space_rect is not None:
                    if space_rect.y0 >= ph_rect.y1:
                        upper_boundary = text_above_rect.y1 if text_above_rect else space_rect.y0
                        lower_boundary = name_rect.y0 if name_rect else space_rect.y1
                    else:
                        upper_boundary = text_above_rect.y1 if text_above_rect else space_rect.y0
                        lower_boundary = name_rect.y0 if name_rect else ph_rect.y0

                img_width, img_height = compute_img_dimensions(
                    ph_rect, space_rect, name_rect, aspect_ratio,
                    upper_boundary, lower_boundary
                )

                alignment = layout.get_alignment_block(ph_rect)
                image_rect = compute_signature_position(
                    ph_rect, space_rect, alignment, img_width, img_height, name_rect,
                    upper_boundary, lower_boundary
                )

                remove_placeholder_and_insert_image(
                    page, ph_rect, image_rect, image_bytes
                )

            if placeholder_rects:
                log.debug(
                    "Page %d: %d placeholder(s) rendered",
                    page_index, len(placeholder_rects),
                )

        return doc.tobytes(garbage=4, deflate=True, clean=True)

    finally:
        doc.close()
