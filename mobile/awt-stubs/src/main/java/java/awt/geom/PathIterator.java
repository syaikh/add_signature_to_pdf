package java.awt.geom;

/** Minimal replacement for java.awt.geom.PathIterator (absent from Android). */
public interface PathIterator {
    int SEG_MOVETO = 0;
    int SEG_LINETO = 1;
    int SEG_QUADTO = 2;
    int SEG_CUBICTO = 3;
    int SEG_CLOSE = 4;

    int currentSegment(double[] coords);

    int currentSegment(float[] coords);

    boolean isDone();

    void next();
}
