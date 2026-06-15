from typing import Optional

import fitz

from src.core.models import LEFT_MARGIN, SPACE_BOTTOM_MARGIN, TOP_PADDING, AlignmentBlock


def compute_signature_position(
    placeholder_rect: fitz.Rect,
    space_rect: Optional[fitz.Rect],
    alignment: AlignmentBlock,
    img_width: float,
    img_height: float,
    name_rect: Optional[fitz.Rect] = None,
    upper_boundary: Optional[float] = None,
    lower_boundary: Optional[float] = None,
) -> fitz.Rect:
    if alignment.align == "CENTER":
        x0 = (
            alignment.block_x0
            + (alignment.block_width - img_width) / 2
        )
    elif alignment.align == "LEFT":
        x0 = placeholder_rect.x0 + LEFT_MARGIN
    else:
        x0 = placeholder_rect.x0

    if space_rect is not None:
        if space_rect.y0 >= placeholder_rect.y1:
            upper_y = placeholder_rect.y1
            lower_y = name_rect.y0 if name_rect else space_rect.y1
        else:
            upper_y = space_rect.y0
            lower_y = placeholder_rect.y0

        if upper_boundary is not None and lower_boundary is not None:
            upper_y = upper_boundary
            lower_y = lower_boundary

        center_y = (upper_y + lower_y) / 2
        y0 = center_y - img_height / 2

        if name_rect is not None and y0 + img_height > name_rect.y0:
            y0 = name_rect.y0 - img_height - SPACE_BOTTOM_MARGIN
    else:
        y0 = placeholder_rect.y1 + TOP_PADDING

    return fitz.Rect(x0, y0, x0 + img_width, y0 + img_height)
