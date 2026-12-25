package java.awt.image;

import java.awt.Graphics2D;
import java.awt.color.ColorSpace;

/**
 * Minimal replacement for java.awt.image.BufferedImage (absent from Android).
 * Only the members PDFBox references are implemented; all image conversion
 * entry points return inert defaults (they never run during text extraction).
 */
public class BufferedImage extends java.awt.Image {
    public static final int TYPE_INT_RGB = 1;
    public static final int TYPE_INT_ARGB = 2;
    public static final int TYPE_3BYTE_BGR = 5;
    public static final int TYPE_4BYTE_ABGR = 6;

    private final int width;
    private final int height;
    private final int type;
    private WritableRaster raster;
    private ColorModel colorModel;

    public BufferedImage(int width, int height, int type) {
        this.width = width;
        this.height = height;
        this.type = type;
        this.raster = new WritableRaster(width, height);
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getType() {
        return type;
    }

    public WritableRaster getRaster() {
        return raster;
    }

    public void setData(Raster raster) {
        if (raster != null) {
            this.raster = raster instanceof WritableRaster
                ? (WritableRaster) raster
                : new WritableRaster(raster.getWidth(), raster.getHeight());
        }
    }

    public ColorModel getColorModel() {
        if (colorModel == null) {
            colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB),
                true, false, 3, 8);
        }
        return colorModel;
    }

    public Graphics2D createGraphics() {
        return new Graphics2D();
    }

    public java.awt.Graphics getGraphics() {
        return new Graphics2D();
    }
}
