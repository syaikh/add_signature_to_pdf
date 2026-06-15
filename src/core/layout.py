from typing import Any, List, Optional

import fitz

from src.core.models import (
    ALIGN_TOLERANCE,
    AlignmentBlock,
    ParsedBlock,
    ParsedLine,
)


class PageLayout:
    def __init__(self, page: fitz.Page) -> None:
        self._page = page
        self._blocks: List[ParsedBlock] = self._parse_text_blocks(page)

    @staticmethod
    def _parse_text_blocks(page: fitz.Page) -> List[ParsedBlock]:
        raw: Any = page.get_text("dict")
        parsed: List[ParsedBlock] = []

        for raw_block in raw["blocks"]:
            if raw_block.get("type") != 0:
                continue

            bx0, by0, bx1, by1 = raw_block["bbox"]
            lines: List[ParsedLine] = []

            for line in raw_block.get("lines", []):
                spans_text = "".join(s["text"] for s in line.get("spans", [])).strip()
                if not spans_text:
                    continue

                lx0, ly0, lx1, ly1 = line["bbox"]
                lines.append(ParsedLine(lx0, lx1, ly0, ly1))

            if lines:
                parsed.append(
                    ParsedBlock(
                        block_x0=bx0, block_x1=bx1,
                        block_y0=by0, block_y1=by1,
                        lines=lines,
                    )
                )

        return parsed

    def get_alignment_block(
        self, placeholder_rect: fitz.Rect
    ) -> AlignmentBlock:
        for block in self._blocks:
            if not block.rect.intersects(placeholder_rect):
                continue

            block_left = min(block.visual_lefts)
            block_right = max(block.visual_rights)
            block_center = (block_left + block_right) / 2
            ph_center = (placeholder_rect.x0 + placeholder_rect.x1) / 2

            if abs(ph_center - block_center) <= ALIGN_TOLERANCE:
                return AlignmentBlock(
                    align="CENTER",
                    block_x0=block_left,
                    block_x1=block_right,
                    block_y0=block.block_y0,
                    block_y1=block.block_y1,
                )

            if abs(placeholder_rect.x0 - block_left) <= ALIGN_TOLERANCE:
                return AlignmentBlock(
                    align="LEFT",
                    block_x0=block_left,
                    block_x1=block_right,
                    block_y0=block.block_y0,
                    block_y1=block.block_y1,
                )

        return AlignmentBlock(
            align=None,
            block_x0=placeholder_rect.x0,
            block_x1=placeholder_rect.x1,
            block_y0=placeholder_rect.y0,
            block_y1=placeholder_rect.y1,
        )

    @property
    def blocks(self) -> List[ParsedBlock]:
        return self._blocks
