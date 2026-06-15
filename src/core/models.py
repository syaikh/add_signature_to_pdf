from dataclasses import dataclass, field
from typing import Any, List, Optional

PLACEHOLDER: str = "{{SIGNATURE}}"

LEFT_MARGIN: float = 15.0
SPACE_HEIGHT_FACTOR: float = 0.90
SPACE_TOP_MARGIN: float = 2.0
SPACE_BOTTOM_MARGIN: float = 2.0
TOP_PADDING: float = 2.0
ALIGN_TOLERANCE: float = 8.0
MIN_HEIGHT_FACTOR: float = 1.0
FALLBACK_IMG_HEIGHT: float = 60.0
TRANSPARENT_TMP_PREFIX: str = "transparent_"
MIN_LINE_WIDTH: float = 10.0


@dataclass
class ParsedLine:
    line_x0: float
    line_x1: float
    line_y0: float
    line_y1: float

    @property
    def rect(self) -> "fitz.Rect":
        import fitz
        return fitz.Rect(self.line_x0, self.line_y0, self.line_x1, self.line_y1)


@dataclass
class ParsedBlock:
    block_x0: float
    block_x1: float
    block_y0: float
    block_y1: float
    lines: List[ParsedLine] = field(default_factory=list)

    @property
    def rect(self) -> "fitz.Rect":
        import fitz
        return fitz.Rect(self.block_x0, self.block_y0, self.block_x1, self.block_y1)

    @property
    def visual_lefts(self) -> List[float]:
        return [ln.line_x0 for ln in self.lines]

    @property
    def visual_rights(self) -> List[float]:
        return [ln.line_x1 for ln in self.lines]


@dataclass
class AlignmentBlock:
    align: Optional[str]
    block_x0: float
    block_x1: float
    block_y0: float
    block_y1: float

    @property
    def block_center(self) -> float:
        return (self.block_x0 + self.block_x1) / 2

    @property
    def block_width(self) -> float:
        return self.block_x1 - self.block_x0


@dataclass
class SignaturePlacement:
    image_rect: "fitz.Rect"
    placeholder_rect: "fitz.Rect"
    alignment: AlignmentBlock
