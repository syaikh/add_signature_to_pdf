import io

import numpy as np
from PIL import Image


def make_transparent(
    image: Image.Image,
    white_threshold: int = 240,
    alpha_softness: int = 10,
) -> Image.Image:
    rgba = image.convert("RGBA")
    arr = np.array(rgba, dtype=np.uint8)

    r, g, b = arr[..., 0], arr[..., 1], arr[..., 2]

    white_mask = (r >= white_threshold) & (
        g >= white_threshold
    ) & (b >= white_threshold)
    fade_zone = (
        (r >= white_threshold - alpha_softness)
        & (g >= white_threshold - alpha_softness)
        & (b >= white_threshold - alpha_softness)
        & ~white_mask
    )

    alpha = np.full(r.shape, 255, dtype=np.uint8)
    alpha[white_mask] = 0

    if alpha_softness > 0 and np.any(fade_zone):
        fade_distance = np.minimum.reduce(
            (
                white_threshold - r[fade_zone],
                white_threshold - g[fade_zone],
                white_threshold - b[fade_zone],
            )
        ).astype(np.int32)
        alpha[fade_zone] = np.clip(
            (fade_distance * 255) // alpha_softness,
            0,
            255,
        ).astype(np.uint8)

    arr[..., 3] = alpha

    return Image.fromarray(arr, "RGBA")


def make_transparent_from_bytes(
    image_bytes: bytes,
    white_threshold: int = 240,
    alpha_softness: int = 10,
) -> Image.Image:
    return make_transparent(
        Image.open(io.BytesIO(image_bytes)),
        white_threshold=white_threshold,
        alpha_softness=alpha_softness,
    )


def image_to_png_bytes(image: Image.Image) -> bytes:
    buf = io.BytesIO()
    image.save(buf, format="PNG", compress_level=6)
    return buf.getvalue()
