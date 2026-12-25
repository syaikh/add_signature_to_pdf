package java.awt;

/** Minimal replacement for java.awt.Rectangle (absent from Android). */
public class Rectangle implements java.io.Serializable {
    private static final long serialVersionUID = -4345857070255674764L;

    public int x;
    public int y;
    public int width;
    public int height;

    public Rectangle() {
    }

    public Rectangle(int x, int y, int width, int height) {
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
        return x;
    }

    public double getMinY() {
        return y;
    }

    public double getMaxX() {
        return x + (double) width;
    }

    public double getMaxY() {
        return y + (double) height;
    }

    public boolean isEmpty() {
        return width <= 0 || height <= 0;
    }

    @Override
    public String toString() {
        return "java.awt.Rectangle[x=" + x + ",y=" + width + "x" + height + "]";
    }
}
