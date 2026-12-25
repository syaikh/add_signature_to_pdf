package java.awt.geom;

/** Thrown by AffineTransform.createInverse() when the matrix is singular. */
public class NoninvertibleTransformException extends java.awt.geom.TransformException {
    private static final long serialVersionUID = 6142034032980471615L;

    public NoninvertibleTransformException(String s) {
        super(s);
    }
}
