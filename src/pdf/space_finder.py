from typing import List, Optional

import fitz

from src.core.models import MIN_LINE_WIDTH


def find_space_above_placeholder(
    placeholder_rect: fitz.Rect,
    all_text_rects: List[fitz.Rect],
) -> Optional[fitz.Rect]:
    text_above_ph = [
        r for r in all_text_rects
        if r.y1 <= placeholder_rect.y0 and r.width >= MIN_LINE_WIDTH
    ]
    if not text_above_ph:
        return None

    text_above_ph.sort(key=lambda r: r.y1, reverse=True)
    closest_text = text_above_ph[0]

    space_y0 = closest_text.y1
    space_y1 = placeholder_rect.y0
    space_height = space_y1 - space_y0

    if space_height > 0:
        return fitz.Rect(placeholder_rect.x0, space_y0, placeholder_rect.x1, space_y1)

    return None


def find_space_below_placeholder(
    placeholder_rect: fitz.Rect,
    all_text_rects: List[fitz.Rect],
) -> Optional[fitz.Rect]:
    text_below_ph = [
        r for r in all_text_rects
        if r.y0 >= placeholder_rect.y1 and r.width >= MIN_LINE_WIDTH
    ]
    if not text_below_ph:
        return None

    text_below_ph.sort(key=lambda r: r.y0)
    closest_text = text_below_ph[0]

    space_y0 = placeholder_rect.y1
    space_y1 = closest_text.y0
    space_height = space_y1 - space_y0

    if space_height > 0:
        return fitz.Rect(placeholder_rect.x0, space_y0, placeholder_rect.x1, space_y1)

    return None


def find_nearest_rect_below(
    placeholder_rect: fitz.Rect,
    name_rects: List[fitz.Rect],
) -> Optional[fitz.Rect]:
    best_rect: Optional[fitz.Rect] = None
    best_dist: float = float("inf")

    for r in name_rects:
        if r.y0 > placeholder_rect.y0 and r.width >= MIN_LINE_WIDTH:
            dist = r.y0 - placeholder_rect.y0
            if dist < best_dist:
                best_dist = dist
                best_rect = r

    return best_rect


def find_nearest_rect_above(
    placeholder_rect: fitz.Rect,
    all_text_rects: List[fitz.Rect],
) -> Optional[fitz.Rect]:
    best_rect: Optional[fitz.Rect] = None
    best_dist: float = float("inf")

    for r in all_text_rects:
        if r.y1 < placeholder_rect.y0 and r.width >= MIN_LINE_WIDTH:
            dist = placeholder_rect.y0 - r.y1
            if dist < best_dist:
                best_dist = dist
                best_rect = r

    return best_rect
