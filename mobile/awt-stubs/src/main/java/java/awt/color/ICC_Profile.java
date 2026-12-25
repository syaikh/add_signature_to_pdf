package java.awt.color;

import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;

/** Minimal replacement for java.awt.color.ICC_Profile (absent from Android). */
public class ICC_Profile implements Serializable {
    private static final long serialVersionUID = 3713178561254406673L;

    public static ICC_Profile getInstance(byte[] data) {
        return new ICC_Profile();
    }

    public static ICC_Profile getInstance(InputStream s) throws IOException {
        return new ICC_Profile();
    }

    public static ICC_Profile getInstance(int cspace) {
        return new ICC_Profile();
    }

    public byte[] getData() {
        return new byte[0];
    }

    public byte[] getData(int pcs) {
        return new byte[0];
    }

    public int getNumComponents() {
        return 3;
    }

    public int getProfileClass() {
        return 0;
    }

    public int getColorSpaceType() {
        return 0;
    }
}
