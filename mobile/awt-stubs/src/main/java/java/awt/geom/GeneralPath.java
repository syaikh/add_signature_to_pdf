package java.awt.geom;

/** Minimal replacement for java.awt.geom.GeneralPath (absent from Android). */
public class GeneralPath extends Path2D {
    private static final long serialVersionUID = -8348809140696284699L;

    public GeneralPath() {
    }

    public GeneralPath(int rule) {
        super(rule);
    }

    public GeneralPath(int rule, int initialCapacity) {
        super(rule, initialCapacity);
    }

    public GeneralPath(java.awt.Shape s) {
        if (s != null) {
            append(s.getPathIterator(null), false);
        }
    }

    public GeneralPath(PathIterator pi) {
        append(pi, false);
    }
}
