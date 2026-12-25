package java.awt;

import java.awt.image.ImageObserver;

/**
 * Minimal replacement for java.awt.Graphics2D (absent from Android).
 * Concrete no-op implementation: only referenced by image-scaling paths that
 * never execute during text extraction.
 */
public class Graphics2D extends Graphics {
    public void clearRect(int x, int y, int width, int height) {
    }

    public void setBackground(Color color) {
    }

    public void setRenderingHint(RenderingHints.Key hintKey, Object hintValue) {
    }

    public boolean drawImage(Image img, int dx1, int dy1, int dx2, int dy2,
                             int sx1, int sy1, int sx2, int sy2, ImageObserver observer) {
        return false;
    }
}
