package java.awt.geom;

/** Minimal replacement for java.awt.geom.Point2D (absent from Android). */
public abstract class Point2D implements Cloneable {
    protected Point2D() {
    }

    public abstract double getX();

    public abstract double getY();

    public abstract void setLocation(double x, double y);

    public void setLocation(Point2D p) {
        setLocation(p.getX(), p.getY());
    }

    public double distance(Point2D p) {
        return distance(getX(), getY(), p.getX(), p.getY());
    }

    public static double distance(double x1, double y1, double x2, double y2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        return Math.sqrt(dx * dx + dy * dy);
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    public static class Float extends Point2D {
        private static final long serialVersionUID = 3770962995734543427L;
        public float x;
        public float y;

        public Float() {
        }

        public Float(float x, float y) {
            this.x = x;
            this.y = y;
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
        public void setLocation(double x, double y) {
            this.x = (float) x;
            this.y = (float) y;
        }

        public void setLocation(float x, float y) {
            this.x = x;
            this.y = y;
        }

        @Override
        public String toString() {
            return "java.awt.geom.Point2D.Float[x=" + x + ",y=" + y + "]";
        }
    }

    public static class Double extends Point2D {
        private static final long serialVersionUID = 9139114667653655557L;
        public double x;
        public double y;

        public Double() {
        }

        public Double(double x, double y) {
            this.x = x;
            this.y = y;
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
        public void setLocation(double x, double y) {
            this.x = x;
            this.y = y;
        }

        public double distance(Point2D p) {
            return Point2D.distance(x, y, p.getX(), p.getY());
        }

        @Override
        public String toString() {
            return "java.awt.geom.Point2D.Double[x=" + x + ",y=" + y + "]";
        }
    }
}
