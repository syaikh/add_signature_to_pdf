package java.awt.geom;

/**
 * Minimal replacement for java.awt.geom.Area (absent from Android). Holds a
 * reference to the underlying shape; boolean path algebra degrades to
 * pass-through bookkeeping. Only used for PDFBox clip-path caching, whose
 * result does not affect text extraction.
 */
public class Area implements java.awt.Shape, Cloneable {
    private java.awt.Shape shape;

    public Area() {
    }

    public Area(java.awt.Shape s) {
        this.shape = s;
    }

    public Area(PathIterator pi) {
        if (pi != null) {
            GeneralPath p = new GeneralPath();
            p.append(pi, false);
            this.shape = p;
        }
    }

    public boolean isEmpty() {
        return shape == null || shape.getBounds2D().isEmpty();
    }

    public void reset() {
        shape = null;
    }

    public void add(Area a) {
        if (shape == null && a.shape != null) {
            shape = a.shape;
        }
    }

    public void subtract(Area a) {
        // pass-through: clip results are not consumed on the text path
    }

    public void intersect(Area a) {
        if (a.shape != null && shape == null) {
            shape = a.shape;
        }
    }

    public void exclusiveOr(Area a) {
    }

    @Override
    public java.awt.geom.Rectangle2D getBounds2D() {
        return shape != null ? shape.getBounds2D() : new Rectangle2D.Double(0, 0, 0, 0);
    }

    @Override
    public java.awt.Rectangle getBounds() {
        return shape != null ? shape.getBounds() : new java.awt.Rectangle(0, 0, 0, 0);
    }

    @Override
    public PathIterator getPathIterator(AffineTransform at) {
        if (shape == null) {
            return new GeneralPath().getPathIterator(at);
        }
        return shape.getPathIterator(at);
    }

    @Override
    public PathIterator getPathIterator(AffineTransform at, double flatness) {
        return getPathIterator(at);
    }

    @Override
    public Object clone() {
        try {
            Area a = (Area) super.clone();
            if (shape instanceof Cloneable) {
                try {
                    java.lang.reflect.Method clone = shape.getClass().getMethod("clone");
                    a.shape = (java.awt.Shape) clone.invoke(shape);
                } catch (NoSuchMethodException e) {
                    a.shape = shape;
                }
            } else {
                a.shape = shape;
            }
            return a;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        } catch (ReflectiveOperationException e) {
            throw new InternalError(e);
        }
    }
}
