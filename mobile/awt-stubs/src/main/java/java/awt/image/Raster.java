package java.awt.image;

import java.awt.Point;

/** Minimal replacement for java.awt.image.Raster (absent from Android). */
public class Raster {
    protected int width;
    protected int height;
    protected int minX;
    protected int minY;

    protected Raster() {
    }

    public static WritableRaster createBandedRaster(int dataType, int w, int h, int bands, Point origin) {
        WritableRaster r = new WritableRaster(w, h);
        if (origin != null) {
            r.minX = origin.x;
            r.minY = origin.y;
        }
        return r;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getMinX() {
        return minX;
    }

    public int getMinY() {
        return minY;
    }
}
