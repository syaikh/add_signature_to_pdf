package java.awt.image;

/** Minimal replacement for java.awt.image.DataBuffer (absent from Android). */
public class DataBuffer {
    public static final int TYPE_BYTE = 0;
    public static final int TYPE_USHORT = 1;
    public static final int TYPE_INT = 2;
    public static final int TYPE_FLOAT = 3;
    public static final int TYPE_DOUBLE = 4;

    protected int size;

    public DataBuffer() {
    }

    public int getDataType() {
        return TYPE_BYTE;
    }

    public int getSize() {
        return size;
    }

    public int getElem(int i) {
        return 0;
    }

    public void setElem(int i, int val) {
    }
}
