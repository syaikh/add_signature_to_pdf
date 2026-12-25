package javax.imageio;

/**
 * Minimal replacement for javax.imageio.ImageReader (absent from Android).
 * Only referenced for type resolution by PDFBox's image filters, which never
 * execute on the text-extraction path.
 */
public abstract class ImageReader {
    public boolean canReadRaster() {
        return false;
    }

    public void dispose() {
    }
}
