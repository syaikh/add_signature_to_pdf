package java.awt.geom;

/** Minimal replacement for java.awt.geom.TransformException (absent from Android). */
public class TransformException extends Exception {
    private static final long serialVersionUID = 6142034032980471615L;

    public TransformException(String s) {
        super(s);
    }
}
