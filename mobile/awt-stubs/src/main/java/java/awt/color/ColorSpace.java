package java.awt.color;

import java.io.Serializable;

/**
 * Minimal replacement for java.awt.color.ColorSpace (absent from Android).
 * Conversion methods pass values through unchanged — they only execute in
 * image color-conversion paths that text extraction never reaches.
 */
public abstract class ColorSpace implements Serializable {
    private static final long serialVersionUID = 6537355214252276933L;

    public static final int TYPE_XYZ = 0;
    public static final int TYPE_Lab = 1;
    public static final int CS_sRGB = 1000;
    public static final int CS_LINEAR_RGB = 1001;
    public static final int CS_CIEXYZ = 1002;
    public static final int CS_GRAY = 1003;

    public static ColorSpace getInstance(int colorspace) {
        return null;
    }

    public String getName(int component) {
        return "component" + component;
    }

    public int getNumComponents() {
        return 3;
    }

    public int getType() {
        return TYPE_XYZ;
    }

    public boolean isCS_sRGB() {
        return false;
    }

    public float getMinValue(int component) {
        return 0f;
    }

    public float getMaxValue(int component) {
        return 1f;
    }

    public float[] toRGB(float[] colorvalue) {
        return colorvalue;
    }

    public float[] fromRGB(float[] colorvalue) {
        return colorvalue;
    }

    public float[] toCIEXYZ(float[] colorvalue) {
        return colorvalue;
    }

    public float[] fromCIEXYZ(float[] colorvalue) {
        return colorvalue;
    }
}
