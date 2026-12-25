package java.awt;

/** Minimal replacement for java.awt.Point (absent from Android). */
public class Point implements java.io.Serializable {
    private static final long serialVersionUID = -5276940660490029149L;

    public int x;
    public int y;

    public Point() {
    }

    public Point(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public void setLocation(double x, double y) {
        this.x = (int) Math.floor(x + 0.5);
        this.y = (int) Math.floor(y + 0.5);
    }

    public void setLocation(Point p) {
        setLocation(p.x, p.y);
    }

    @Override
    public String toString() {
        return "java.awt.Point[x=" + x + ",y=" + y + "]";
    }
}
