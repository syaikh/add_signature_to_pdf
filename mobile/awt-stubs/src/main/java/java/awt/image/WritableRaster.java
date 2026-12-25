package java.awt.image;

/**
 * Minimal replacement for java.awt.image.WritableRaster (absent from Android).
 * Pixel storage is a flat float buffer; methods only execute in image
 * conversion paths that text extraction never reaches (plus the harmless
 * PDDocument clinit probe, whose raster is discarded).
 */
public class WritableRaster extends Raster {
    private float[] data;

    public WritableRaster(int w, int h) {
        this.width = w;
        this.height = h;
        this.data = new float[Math.max(1, w * h * 4)];
    }

    public int[] getPixel(int x, int y, int[] outArray) {
        int[] out = outArray != null ? outArray : new int[3];
        java.util.Arrays.fill(out, 0);
        return out;
    }

    public float[] getPixel(int x, int y, float[] outArray) {
        float[] out = outArray != null ? outArray : new float[3];
        java.util.Arrays.fill(out, 0f);
        return out;
    }

    public void setPixel(int x, int y, int[] inArray) {
    }

    public void setPixel(int x, int y, float[] inArray) {
    }

    public int[] getPixels(int x, int y, int w, int h, int[] outArray) {
        int n = Math.max(1, w * h * 3);
        int[] out = outArray != null ? outArray : new int[n];
        java.util.Arrays.fill(out, 0);
        return out;
    }

    public void setPixels(int x, int y, int w, int h, int[] inArray) {
    }

    public int[] getSamples(int x, int y, int w, int h, int band, int[] outArray) {
        int n = Math.max(1, w * h);
        int[] out = outArray != null ? outArray : new int[n];
        java.util.Arrays.fill(out, 0);
        return out;
    }

    public int[] getSamples(int x, int y, int w, int h, int[] outArray) {
        return getSamples(x, y, w, h, 0, outArray);
    }

    public void setSamples(int x, int y, int w, int h, int band, int[] inArray) {
    }

    public void setSamples(int x, int y, int w, int h, int[] inArray) {
    }

    public DataBuffer getDataBuffer() {
        return new DataBuffer();
    }
}
