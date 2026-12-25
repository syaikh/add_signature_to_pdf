package java.awt.image;

import java.awt.RenderingHints;

/** Minimal replacement for java.awt.image.ColorConvertOp (absent from Android). */
public class ColorConvertOp {
    public ColorConvertOp(RenderingHints hints) {
    }

    public ColorConvertOp() {
    }

    public BufferedImage filter(BufferedImage src, BufferedImage dst) {
        return dst != null ? dst : src;
    }
}
