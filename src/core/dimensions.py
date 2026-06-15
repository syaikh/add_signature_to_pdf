from typing import Optional

import fitz

from src.core.models import FALLBACK_IMG_HEIGHT, MIN_HEIGHT_FACTOR, SPACE_BOTTOM_MARGIN, SPACE_HEIGHT_FACTOR, SPACE_TOP_MARGIN


def compute_img_dimensions(
    placeholder_rect: fitz.Rect,
    space_rect: Optional[fitz.Rect],
    name_rect: Optional[fitz.Rect],
    aspect_ratio: float,
    upper_boundary: Optional[float] = None,
    lower_boundary: Optional[float] = None,
) -> tuple[float, float]:
    img_height = FALLBACK_IMG_HEIGHT

    if space_rect is not None:
        space_height = space_rect.y1 - space_rect.y0
        if space_rect.y0 < placeholder_rect.y0:
            usable_height = space_height * SPACE_HEIGHT_FACTOR - SPACE_TOP_MARGIN - SPACE_BOTTOM_MARGIN
            if usable_height > 0:
                img_height = usable_height
        else:
            total_height = space_height + placeholder_rect.height
            usable_height = total_height * SPACE_HEIGHT_FACTOR - SPACE_TOP_MARGIN - SPACE_BOTTOM_MARGIN
            if usable_height > 0:
                img_height = usable_height

    if upper_boundary is not None and lower_boundary is not None:
        total_space = lower_boundary - upper_boundary
        if total_space > 10:
            img_height = total_space - 10

    min_h = placeholder_rect.height * MIN_HEIGHT_FACTOR
    img_height = max(img_height, min_h)

    img_width = img_height * aspect_ratio

    return img_width, img_height
