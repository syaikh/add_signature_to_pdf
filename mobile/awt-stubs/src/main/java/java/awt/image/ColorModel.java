package java.awt.image;

import java.awt.color.ColorSpace;

/** Minimal replacement for java.awt.image.ColorModel (absent from Android). */
public abstract class ColorModel {
    protected ColorModel() {
    }

    public ColorSpace getColorSpace() {
        return null;
    }

    public int getPixelSize() {
        return 8;
    }
}
