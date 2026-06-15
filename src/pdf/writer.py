import fitz


def remove_placeholder_and_insert_image(
    page: fitz.Page,
    placeholder_rect: fitz.Rect,
    image_rect: fitz.Rect,
    image_bytes: bytes,
) -> None:
    page.add_redact_annot(placeholder_rect, fill=(1, 1, 1))
    page.apply_redactions()
    page.insert_image(image_rect, stream=image_bytes, overlay=True)
