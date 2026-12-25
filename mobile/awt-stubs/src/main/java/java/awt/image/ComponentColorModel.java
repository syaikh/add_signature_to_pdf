package java.awt.image;

import java.awt.color.ColorSpace;

/** Minimal replacement for java.awt.image.ComponentColorModel (absent from Android). */
public class ComponentColorModel extends ColorModel {
    public ComponentColorModel(ColorSpace space, boolean hasAlpha,
                               boolean isAlphaPremultiplied,
                               int transparency, int dataBits) {
    }
}
