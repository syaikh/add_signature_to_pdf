package java.awt.geom;

/**
 * Minimal replacement for java.awt.geom.Rectangle2D (absent from Android).
 * Abstract base with the standard Float/Double subclasses.
 */
public abstract class Rectangle2D implements java.awt.Shape {
    protected double x;
    protected double y;
    protected double width;
    protected double height;

    protected Rectangle2D() {
    }

    protected Rectangle2D(double x, double y, double width, double height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public double getWidth() {
        return width;
    }

    public double getHeight() {
        return height;
    }

    public double getMinX() {
        return Math.min(x, x + width);
    }

    public double getMinY() {
        return Math.min(y, y + height);
    }

    public double getMaxX() {
        return Math.max(x, x + width);
    }

    public double getMaxY() {
        return Math.max(y, y + height);
    }

    public double getCenterX() {
        return x + width / 2;
    }

    public double getCenterY() {
        return y + height / 2;
    }

    public boolean isEmpty() {
        return width <= 0 || height <= 0;
    }

    public void setRect(double x, double y, double width, double height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public void setRect(Rectangle2D r) {
        setRect(r.x, r.y, r.width, r.height);
    }

    public boolean contains(double px, double py) {
        double x0 = getMinX();
        double y0 = getMinY();
        return px >= x0 && py >= y0 && px < x0 + width && py < y0 + height;
    }

    public boolean contains(double px, double py, double pw, double ph) {
        double x0 = getMinX();
        double y0 = getMinY();
        return px >= x0 && py >= y0
            && px + pw <= x0 + width && py + ph <= y0 + height;
    }

    public boolean contains(Rectangle2D r) {
        return contains(r.getMinX(), r.getMinY(), r.getWidth(), r.getHeight());
    }

    public boolean intersects(double px, double py, double pw, double ph) {
        double x0 = getMinX();
        double y0 = getMinY();
        return px + pw > x0 && py + ph > y0
            && px < x0 + width && py < y0 + height;
    }

    public boolean intersects(Rectangle2D r) {
        return intersects(r.getMinX(), r.getMinY(), r.getWidth(), r.getHeight());
    }

    public void add(double px, double py) {
        double x0 = Math.min(getMinX(), px);
        double y0 = Math.min(getMinY(), py);
        double x1 = Math.max(getMaxX(), px);
        double y1 = Math.max(getMaxY(), py);
        setRect(x0, y0, x1 - x0, y1 - y0);
    }

    public void add(Point2D p) {
        add(p.getX(), p.getY());
    }

    public void add(Rectangle2D r) {
        double x0 = Math.min(getMinX(), r.getMinX());
        double y0 = Math.min(getMinY(), r.getMinY());
        double x1 = Math.max(getMaxX(), r.getMaxX());
        double y1 = Math.max(getMaxY(), r.getMaxY());
        setRect(x0, y0, x1 - x0, y1 - y0);
    }

    /** In-place intersection, matching AWT semantics. */
    public void intersect(Rectangle2D r) {
        double x0 = Math.max(getMinX(), r.getMinX());
        double y0 = Math.max(getMinY(), r.getMinY());
        double x1 = Math.min(getMaxX(), r.getMaxX());
        double y1 = Math.min(getMaxY(), r.getMaxY());
        setRect(x0, y0, x1 - x0, y1 - y0);
    }

    @Override
    public java.awt.geom.Rectangle2D getBounds2D() {
        return new Rectangle2D.Double(x, y, width, height);
    }

    @Override
    public java.awt.Rectangle getBounds() {
        int ix = (int) Math.floor(getMinX());
        int iy = (int) Math.floor(getMinY());
        int iw = (int) Math.ceil(getMaxX()) - ix;
        int ih = (int) Math.ceil(getMaxY()) - iy;
        return new java.awt.Rectangle(ix, iy, iw, ih);
    }

    @Override
    public PathIterator getPathIterator(AffineTransform at) {
        return new RectIterator(this, at);
    }

    @Override
    public PathIterator getPathIterator(AffineTransform at, double flatness) {
        return new RectIterator(this, at);
    }

    private static final class RectIterator implements PathIterator {
        private final Rectangle2D r;
        private final AffineTransform at;
        private int index;

        RectIterator(Rectangle2D r, AffineTransform at) {
            this.r = r;
            this.at = at;
        }

        @Override
        public int currentSegment(double[] coords) {
            double[] pt;
            switch (index) {
                case 0:
                    pt = new double[]{r.getMinX(), r.getMinY()};
                    break;
                case 1:
                    pt = new double[]{r.getMaxX(), r.getMinY()};
                    break;
                case 2:
                    pt = new double[]{r.getMaxX(), r.getMaxY()};
                    break;
                case 3:
                    pt = new double[]{r.getMinX(), r.getMaxY()};
                    break;
                default:
                    return PathIterator.SEG_CLOSE;
            }
            if (at != null && !at.isIdentity()) {
                at.transform(pt, 0, pt, 0, 1);
            }
            coords[0] = pt[0];
            coords[1] = pt[1];
            return index == 0 ? PathIterator.SEG_MOVETO : PathIterator.SEG_LINETO;
        }

        @Override
        public int currentSegment(float[] coords) {
            double[] tmp = new double[2];
            int type = currentSegment(tmp);
            coords[0] = (float) tmp[0];
            coords[1] = (float) tmp[1];
            return type;
        }

        @Override
        public boolean isDone() {
            return index > 4;
        }

        @Override
        public void next() {
            index++;
        }
    }

    public static class Float extends Rectangle2D {
        private static final long serialVersionUID = 3794646098774646935L;
        public float x;
        public float y;
        public float width;
        public float height;

        public Float() {
        }

        public Float(float x, float y, float width, float height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        @Override
        public double getX() {
            return x;
        }

        @Override
        public double getY() {
            return y;
        }

        @Override
        public double getWidth() {
            return width;
        }

        @Override
        public double getHeight() {
            return height;
        }

        @Override
        public void setRect(double x, double y, double width, double height) {
            this.x = (float) x;
            this.y = (float) y;
            this.width = (float) width;
            this.height = (float) height;
        }
    }

    public static class Double extends Rectangle2D {
        private static final long serialVersionUID = 1048740613535780465L;
        public double x;
        public double y;
        public double width;
        public double height;

        public Double() {
        }

        public Double(double x, double y, double width, double height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        @Override
        public double getX() {
            return x;
        }

        @Override
        public double getY() {
            return y;
        }

        @Override
        public double getWidth() {
            return width;
        }

        @Override
        public double getHeight() {
            return height;
        }

        @Override
        public void setRect(double x, double y, double width, double height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }
}
