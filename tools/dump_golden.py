#!/usr/bin/env python3
"""Dump golden parity data from the Python engine for the Kotlin port (M2).

Runs the real src/ modules (not a reimplementation) against the fixture PDFs
in input/ and records every intermediate decision of the signing pipeline:
placeholder rects, text layout blocks/lines, space/name lookups, boundaries,
image dimensions, alignment and the final signature rect. The Kotlin parity
tests in mobile/engine assert the same values.

Also dumps an exact RGBA/alpha golden for make_transparent() — the numpy
uint8 arithmetic in transparency.py wraps on subtraction, which differs from
signed math for mixed pixels, so the golden locks the real behavior.

Usage:  .venv/bin/python tools/dump_golden.py
Output: mobile/engine/src/test/resources/golden/*.json
"""

import json
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO))

import fitz  # noqa: E402
from PIL import Image  # noqa: E402

from src.core.dimensions import compute_img_dimensions  # noqa: E402
from src.core.layout import PageLayout  # noqa: E402
from src.core.models import PLACEHOLDER  # noqa: E402
from src.core.position import compute_signature_position  # noqa: E402
from src.core.transparency import make_transparent  # noqa: E402
from src.pdf.space_finder import (  # noqa: E402
    find_nearest_rect_above,
    find_nearest_rect_below,
    find_space_above_placeholder,
    find_space_below_placeholder,
)

OUT_DIR = REPO / "mobile" / "engine" / "src" / "test" / "resources" / "golden"

# Must stay in sync with the Kotlin test's synthetic signature generator
# (PipelineTest) — same RGB pattern on both sides.
SIG_W, SIG_H, SIG_MARGIN = 160, 64, 8


def slug(name: str) -> str:
    """Same rule as the Kotlin test: [^A-Za-z0-9]+ -> '_', lowercased."""
    stem = Path(name).stem
    return re.sub(r"[^A-Za-z0-9]+", "_", stem).lower() + ".json"


def rect(r) -> list:
    return [round(v, 4) for v in (r.x0, r.y0, r.x1, r.y1)]


def synthetic_signature_rgb() -> Image.Image:
    """White background with a blue block inset by SIG_MARGIN (both sides)."""
    img = Image.new("RGB", (SIG_W, SIG_H), (255, 255, 255))
    px = img.load()
    for y in range(SIG_H):
        for x in range(SIG_W):
            if SIG_MARGIN <= x < SIG_W - SIG_MARGIN and SIG_MARGIN <= y < SIG_H - SIG_MARGIN:
                px[x, y] = (0, 0, 255)
    return img


def signer_from_filename(path: Path) -> str:
    """'Letter of Acceptance MTs Sains Karimiyya - Majeeda Anna\'ma.pdf'
    -> "Majeeda Anna'ma" (the name that appears inside these documents)."""
    stem = Path(path).stem
    if " - " in stem:
        return stem.rsplit(" - ", 1)[1]
    return stem


def dump_pdf(path: Path, signer: str) -> dict:
    doc = fitz.open(stream=path.read_bytes(), filetype="pdf")
    transparent = make_transparent(synthetic_signature_rgb())
    aspect = transparent.width / transparent.height if transparent.height else 1.0

    out = {
        "file": path.name,
        "slug": slug(path.name),
        "signer": signer,
        "aspect_ratio": aspect,
        "signature": {"width": SIG_W, "height": SIG_H, "margin": SIG_MARGIN,
                      "threshold": 240, "softness": 10},
        "pages": [],
    }

    for page_index, page in enumerate(doc.pages(), start=1):
        ph_rects = page.search_for(PLACEHOLDER)
        if not ph_rects:
            continue

        layout = PageLayout(page)
        name_rects = page.search_for(signer)
        all_text_rects = [ln.rect for block in layout.blocks for ln in block.lines]

        page_out = {
            "page": page_index,
            "page_size": [round(page.rect.width, 4), round(page.rect.height, 4)],
            "placeholder_rects": [rect(r) for r in ph_rects],
            "name_rects": [rect(r) for r in name_rects],
            # Raw layout for diagnosing line/block clustering parity:
            "blocks": [
                {
                    "bbox": rect(block.rect),
                    "lines": [
                        {"bbox": rect(line.rect)} for line in block.lines
                    ],
                }
                for block in layout.blocks
            ],
            "placeholders": [],
        }

        for ph in ph_rects:
            # --- exact copy of the decision chain in src/processing/pipeline.py
            space_above = find_space_above_placeholder(ph, all_text_rects)
            space_below = find_space_below_placeholder(ph, all_text_rects)
            name_rect = find_nearest_rect_below(ph, name_rects)
            text_above_rect = find_nearest_rect_above(ph, all_text_rects)

            if space_above is not None and space_below is not None:
                space_above_height = space_above.y1 - space_above.y0
                space_below_height = space_below.y1 - space_below.y0
                space_rect = space_below if space_below_height > space_above_height else space_above
            elif space_below is not None:
                space_rect = space_below
            elif space_above is not None:
                space_rect = space_above
            else:
                space_rect = None

            upper_boundary = None
            lower_boundary = None
            if space_rect is not None:
                if space_rect.y0 >= ph.y1:
                    upper_boundary = text_above_rect.y1 if text_above_rect else space_rect.y0
                    lower_boundary = name_rect.y0 if name_rect else space_rect.y1
                else:
                    upper_boundary = text_above_rect.y1 if text_above_rect else space_rect.y0
                    lower_boundary = name_rect.y0 if name_rect else ph.y0

            img_width, img_height = compute_img_dimensions(
                ph, space_rect, name_rect, aspect, upper_boundary, lower_boundary
            )
            alignment = layout.get_alignment_block(ph)
            image_rect = compute_signature_position(
                ph, space_rect, alignment, img_width, img_height,
                name_rect, upper_boundary, lower_boundary,
            )

            page_out["placeholders"].append({
                "ph": rect(ph),
                "space_above": rect(space_above) if space_above else None,
                "space_below": rect(space_below) if space_below else None,
                "name_rect": rect(name_rect) if name_rect else None,
                "text_above_rect": rect(text_above_rect) if text_above_rect else None,
                "space_rect": rect(space_rect) if space_rect else None,
                "upper_boundary": upper_boundary,
                "lower_boundary": lower_boundary,
                "img_width": img_width,
                "img_height": img_height,
                "alignment": {
                    "align": alignment.align,
                    "block_x0": alignment.block_x0,
                    "block_x1": alignment.block_x1,
                },
                "image_rect": rect(image_rect),
            })

        out["pages"].append(page_out)

    doc.close()
    return out


def transparency_golden() -> dict:
    """Exact make_transparent() output for a crafted pattern that exercises:
    pure white (alpha 0), fade-zone pixels with channels ABOVE the threshold
    (the numpy uint8 wrap case — signed math would give 0, uint8 gives a
    fade), exact-threshold channels, dark pixels (alpha 255) and mid grays.
    """
    pattern = [
        # (r, g, b) — see comments for the expected regime at t=240, s=10
        (255, 255, 255),  # white_mask -> 0
        (240, 240, 240),  # exact threshold: white_mask -> 0
        (239, 240, 240),  # fade, one channel below t
        (235, 245, 250),  # fade with channels ABOVE t (uint8 wrap case)
        (230, 255, 255),  # fade, at softness edge
        (229, 255, 255),  # below t-s -> not fade, not white -> 255
        (0, 0, 0),        # black -> 255
        (200, 210, 220),  # mid gray -> 255
        (243, 244, 245),  # all above t? no: 243>=240 all -> white_mask -> 0
        (234, 234, 234),  # fade, all below t
    ]
    w, h = len(pattern), 1
    img = Image.new("RGB", (w, h))
    img.putdata(pattern)
    res = make_transparent(img, white_threshold=240, alpha_softness=10)
    rgba = list(res.convert("RGBA").getdata())
    return {
        "threshold": 240,
        "softness": 10,
        "pixels": [list(p) for p in pattern],
        "expected_rgba": [list(p) for p in rgba],
        # Also a second threshold/softness combo used by test_main.py:
        "test_main": test_main_style_golden(),
    }


def test_main_style_golden() -> dict:
    """Mirrors test_main.SmokeTestCore.test_make_transparent (t=250, s=15):
    white canvas with a black rect — checks the alpha channel shape and
    that fully transparent pixels exist. 120x80, black rect x20..99, y20..59.
    """
    image = Image.new("RGB", (120, 80), color=(255, 255, 255))
    for x in range(20, 100):
        for y in range(20, 60):
            image.putpixel((x, y), (0, 0, 0))
    result = make_transparent(image, white_threshold=250, alpha_softness=15)
    alpha = list(result.getchannel("A").getdata())
    return {
        "width": 120,
        "height": 80,
        "threshold": 250,
        "softness": 15,
        "zero_count": sum(1 for a in alpha if a == 0),
        "nonzero_count": sum(1 for a in alpha if a != 0),
        # Corner pixel (white) and center-of-rect pixel (black):
        "corner_alpha": alpha[0],
        "rect_center_alpha": alpha[40 * 120 + 60],
        # A fade-boundary probe: pixel just outside the black rect on its
        # right edge (x=100, y=40) is white -> 0; x=99 is black -> 255.
        "just_outside_alpha": alpha[40 * 120 + 100],
    }


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    fixtures = sorted((REPO / "input").glob("*.pdf"))
    if not fixtures:
        sys.exit("no fixtures in input/")

    # file → {slug, signer} lookup so the Kotlin test doesn't reimplement
    # slug()/signer_from_filename() (the rules lived in two places).
    manifest = {"fixtures": []}
    for pdf in fixtures:
        signer = signer_from_filename(pdf)
        golden = dump_pdf(pdf, signer)
        out_path = OUT_DIR / golden["slug"]
        out_path.write_text(json.dumps(golden, indent=1), encoding="utf-8")
        manifest["fixtures"].append(
            {"file": pdf.name, "slug": golden["slug"], "signer": signer})
        n_ph = sum(len(p["placeholders"]) for p in golden["pages"])
        print(f"wrote {out_path.name}: {len(golden['pages'])} page(s), "
              f"{n_ph} placeholder decision(s), signer={signer!r}")

    (OUT_DIR / "manifest.json").write_text(
        json.dumps(manifest, indent=1), encoding="utf-8")
    print(f"wrote manifest.json ({len(manifest['fixtures'])} fixtures)")

    tp = transparency_golden()
    (OUT_DIR / "transparency.json").write_text(
        json.dumps(tp, indent=1), encoding="utf-8")
    print(f"wrote transparency.json ({len(tp['expected_rgba'])} probe pixels)")

    # Sanity: the wrap-sensitive pixel must show uint8 behavior — if this
    # fails the golden itself is wrong, fix the generator first.
    probe = tp["expected_rgba"][3]  # (235, 245, 250)
    assert probe[3] == 127, f"uint8-wrap probe alpha expected 127, got {probe[3]}"
    print("uint8-wrap probe OK (alpha=127)")


if __name__ == "__main__":
    main()
