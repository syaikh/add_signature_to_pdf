package java.awt.color;

/** Minimal replacement for java.awt.color.ICC_ColorSpace (absent from Android). */
public class ICC_ColorSpace extends ColorSpace {
    private static final long serialVersionUID = 4226714465595413034L;

    private final ICC_Profile profile;

    public ICC_ColorSpace(ICC_Profile prof) {
        this.profile = prof;
    }

    public ICC_Profile getProfile() {
        return profile;
    }

    @Override
    public float[] toRGB(float[] colorvalue) {
        return colorvalue;
    }

    @Override
    public float[] fromRGB(float[] colorvalue) {
        return colorvalue;
    }

    @Override
    public float[] toCIEXYZ(float[] colorvalue) {
        return colorvalue;
    }

    @Override
    public float[] fromCIEXYZ(float[] colorvalue) {
        return colorvalue;
    }
}
