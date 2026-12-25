package java.awt;

import java.awt.image.ImageObserver;

/** Minimal replacement for java.awt.Graphics (absent from Android). */
public abstract class Graphics {
    public void dispose() {
    }

    public boolean drawImage(Image img, int x, int y, ImageObserver observer) {
        return false;
    }
}
