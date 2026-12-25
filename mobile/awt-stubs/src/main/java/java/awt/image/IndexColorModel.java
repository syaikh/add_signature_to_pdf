package java.awt.image;

/** Minimal replacement for java.awt.image.IndexColorModel (absent from Android). */
public class IndexColorModel extends ColorModel {
    public IndexColorModel(int bits, int size, byte[] r, byte[] g, byte[] b) {
    }

    public IndexColorModel(int bits, int size, byte[] r, byte[] g, byte[] b, byte[] a) {
    }
}
