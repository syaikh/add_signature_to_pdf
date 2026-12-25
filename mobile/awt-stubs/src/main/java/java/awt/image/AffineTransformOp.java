package java.awt.image;

import java.awt.geom.AffineTransform;

/** Minimal replacement for java.awt.image.AffineTransformOp (absent from Android). */
public class AffineTransformOp {
    public static final int TYPE_NEAREST_NEIGHBOR = 1;
    public static final int TYPE_BILINEAR = 2;

    public AffineTransformOp(AffineTransform xform, int interpolationType) {
    }

    public BufferedImage filter(BufferedImage src, BufferedImage dst) {
        return dst != null ? dst : src;
    }
}
