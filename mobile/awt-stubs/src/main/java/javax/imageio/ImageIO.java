package javax.imageio;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Iterator;

/** Minimal replacement for javax.imageio.ImageIO (absent from Android). */
public final class ImageIO {
    private ImageIO() {
    }

    public static Iterator<ImageReader> getImageReadersByFormatName(String formatName) {
        return Collections.<ImageReader>emptyList().iterator();
    }

    public static BufferedImage read(File f) throws IOException {
        return null;
    }

    public static BufferedImage read(InputStream input) throws IOException {
        return null;
    }
}
