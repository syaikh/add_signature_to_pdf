package java.awt;

import java.io.Serializable;

/** Minimal replacement for java.awt.Color (absent from Android). */
public class Color implements Serializable {
    private static final long serialVersionUID = 1185268168811676317L;

    public static final Color WHITE = new Color(255, 255, 255);
    public static final Color BLACK = new Color(0, 0, 0);
    public static final Color GRAY = new Color(128, 128, 128);
    public static final Color RED = new Color(255, 0, 0);
    public static final Color GREEN = new Color(0, 255, 0);
    public static final Color BLUE = new Color(0, 0, 255);

    private final int value;

    public Color(int r, int g, int b) {
        value = ((0xFF << 24) | (r << 16) | (g << 8) | b);
    }

    public Color(int rgb) {
        value = (0xFF << 24) | (rgb & 0xFFFFFF);
    }

    public int getRed() {
        return (value >> 16) & 0xFF;
    }

    public int getGreen() {
        return (value >> 8) & 0xFF;
    }

    public int getBlue() {
        return value & 0xFF;
    }

    public int getRGB() {
        return value;
    }

    public float[] getRGBColorComponents(float[] compArray) {
        float[] f = compArray != null ? compArray : new float[3];
        f[0] = getRed() / 255f;
        f[1] = getGreen() / 255f;
        f[2] = getBlue() / 255f;
        return f;
    }

    @Override
    public String toString() {
        return "java.awt.Color[r=" + getRed() + ",g=" + getGreen() + ",b=" + getBlue() + "]";
    }
}
