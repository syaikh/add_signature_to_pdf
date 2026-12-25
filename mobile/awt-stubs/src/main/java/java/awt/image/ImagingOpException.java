package java.awt.image;

/** Minimal replacement for java.awt.image.ImagingOpException (absent from Android). */
public class ImagingOpException extends RuntimeException {
    private static final long serialVersionUID = 5780263454157704438L;

    public ImagingOpException(String msg) {
        super(msg);
    }
}
