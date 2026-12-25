package java.awt;

/**
 * Minimal replacement for java.awt.Shape (absent from Android). Only the
 * members PDFBox actually references are declared.
 */
public interface Shape {
    java.awt.Rectangle getBounds();
    java.awt.geom.Rectangle2D getBounds2D();

    java.awt.geom.PathIterator getPathIterator(java.awt.geom.AffineTransform at);

    java.awt.geom.PathIterator getPathIterator(java.awt.geom.AffineTransform at, double flatness);
}
