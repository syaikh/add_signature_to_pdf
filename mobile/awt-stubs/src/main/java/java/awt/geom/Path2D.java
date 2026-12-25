package java.awt.geom;

/**
 * Replacement for java.awt.geom.Path2D (absent from Android). Concrete with
 * simple segment storage — enough for PDFBox's path bookkeeping (clip paths,
 * glyph bounds). Both nested variants exist because PDFBox references
 * Path2D.Double directly.
 */
public class Path2D implements java.awt.Shape, Cloneable {
    public static final int WIND_EVEN_ODD = 0;
    public static final int WIND_NON_ZERO = 1;

    private static final int SEG_MOVETO = PathIterator.SEG_MOVETO;
    private static final int SEG_LINETO = PathIterator.SEG_LINETO;
    private static final int SEG_QUADTO = PathIterator.SEG_QUADTO;
    private static final int SEG_CUBICTO = PathIterator.SEG_CUBICTO;
    private static final int SEG_CLOSE = PathIterator.SEG_CLOSE;

    private static final int COORDS_PER_SEG[] = {2, 2, 4, 6, 0};

    byte[] segTypes = new byte[16];
    double[] segCoords = new double[48];
    int numSegs;
    int windingRule = WIND_NON_ZERO;
    double curX, curY;
    double startX, startY;
    boolean hasCurrent;

    public Path2D() {
    }

    public Path2D(int windingRule) {
        this.windingRule = windingRule;
    }

    public Path2D(int windingRule, int initialCapacity) {
        this.windingRule = windingRule;
        this.segTypes = new byte[Math.max(4, initialCapacity)];
        this.segCoords = new double[Math.max(8, initialCapacity * 3)];
    }

    public Path2D(Path2D p) {
        append(p, false);
    }

    public Path2D(PathIterator pi) {
        append(pi, false);
    }

    public final int getWindingRule() {
        return windingRule;
    }

    public final void setWindingRule(int rule) {
        if (rule != WIND_EVEN_ODD && rule != WIND_NON_ZERO) {
            throw new IllegalArgumentException("winding rule must be WIND_EVEN_ODD or WIND_NON_ZERO");
        }
        windingRule = rule;
    }

    private void ensureCapacity(int segs, int coords) {
        if (numSegs + segs > segTypes.length) {
            int newLen = Math.max(segTypes.length * 2, numSegs + segs);
            segTypes = java.util.Arrays.copyOf(segTypes, newLen);
        }
        if (numSegs * 0 + coordsNeeded() + coords > segCoords.length) {
            int newLen = Math.max(segCoords.length * 2, coordsNeeded() + coords);
            segCoords = java.util.Arrays.copyOf(segCoords, newLen);
        }
    }

    private int coordsNeeded() {
        int n = 0;
        for (int i = 0; i < numSegs; i++) {
            n += COORDS_PER_SEG[segTypes[i]];
        }
        return n;
    }

    public void moveTo(double x, double y) {
        ensureCapacity(1, 2);
        segTypes[numSegs] = SEG_MOVETO;
        int c = coordsNeeded();
        segCoords[c] = x;
        segCoords[c + 1] = y;
        numSegs++;
        curX = startX = x;
        curY = startY = y;
        hasCurrent = true;
    }

    public void moveTo(float x, float y) {
        moveTo((double) x, (double) y);
    }

    public void lineTo(double x, double y) {
        if (!hasCurrent) {
            moveTo(x, y);
            return;
        }
        ensureCapacity(1, 2);
        segTypes[numSegs] = SEG_LINETO;
        int c = coordsNeeded();
        segCoords[c] = x;
        segCoords[c + 1] = y;
        numSegs++;
        curX = x;
        curY = y;
    }

    public void lineTo(float x, float y) {
        lineTo((double) x, (double) y);
    }

    public void quadTo(double x1, double y1, double x2, double y2) {
        if (!hasCurrent) {
            moveTo(x2, y2);
            return;
        }
        ensureCapacity(1, 4);
        segTypes[numSegs] = SEG_QUADTO;
        int c = coordsNeeded();
        segCoords[c] = x1;
        segCoords[c + 1] = y1;
        segCoords[c + 2] = x2;
        segCoords[c + 3] = y2;
        numSegs++;
        curX = x2;
        curY = y2;
    }

    public void quadTo(float x1, float y1, float x2, float y2) {
        quadTo((double) x1, (double) y1, (double) x2, (double) y2);
    }

    public void curveTo(double x1, double y1, double x2, double y2, double x3, double y3) {
        if (!hasCurrent) {
            moveTo(x3, y3);
            return;
        }
        ensureCapacity(1, 6);
        segTypes[numSegs] = SEG_CUBICTO;
        int c = coordsNeeded();
        segCoords[c] = x1;
        segCoords[c + 1] = y1;
        segCoords[c + 2] = x2;
        segCoords[c + 3] = y2;
        segCoords[c + 4] = x3;
        segCoords[c + 5] = y3;
        numSegs++;
        curX = x3;
        curY = y3;
    }

    public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        curveTo((double) x1, (double) y1, (double) x2, (double) y2, (double) x3, (double) y3);
    }

    public void closePath() {
        if (!hasCurrent || numSegs == 0) {
            return;
        }
        if (segTypes[numSegs - 1] == SEG_CLOSE) {
            return;
        }
        ensureCapacity(1, 0);
        segTypes[numSegs++] = SEG_CLOSE;
        curX = startX;
        curY = startY;
    }

    public Point2D getCurrentPoint() {
        if (!hasCurrent) {
            return null;
        }
        return new Point2D.Float((float) curX, (float) curY);
    }

    public void reset() {
        numSegs = 0;
        hasCurrent = false;
    }

    public void append(PathIterator pi, boolean connect) {
        if (pi == null) {
            return;
        }
        double[] coords = new double[6];
        boolean first = true;
        while (!pi.isDone()) {
            int type = pi.currentSegment(coords);
            switch (type) {
                case SEG_MOVETO:
                    if (!connect || !hasCurrent) {
                        moveTo(coords[0], coords[1]);
                    } else {
                        lineTo(coords[0], coords[1]);
                    }
                    break;
                case SEG_LINETO:
                    lineTo(coords[0], coords[1]);
                    break;
                case SEG_QUADTO:
                    quadTo(coords[0], coords[1], coords[2], coords[3]);
                    break;
                case SEG_CUBICTO:
                    curveTo(coords[0], coords[1], coords[2], coords[3], coords[4], coords[5]);
                    break;
                case SEG_CLOSE:
                    closePath();
                    break;
                default:
                    break;
            }
            first = false;
            pi.next();
        }
    }

    public void append(java.awt.Shape s, boolean connect) {
        if (s != null) {
            append(s.getPathIterator(null), connect);
        }
    }

    public void transform(AffineTransform at) {
        if (at == null || at.isIdentity() || numSegs == 0) {
            return;
        }
        int c = 0;
        for (int i = 0; i < numSegs; i++) {
            int n = COORDS_PER_SEG[segTypes[i]];
            if (n > 0) {
                at.transform(segCoords, c, segCoords, c, n / 2);
            }
            c += n;
        }
        // refresh cached current/start points
        if (hasCurrent) {
            double[] pt = {curX, curY};
            at.transform(pt, 0, pt, 0, 1);
            curX = pt[0];
            curY = pt[1];
            double[] sp = {startX, startY};
            at.transform(sp, 0, sp, 0, 1);
            startX = sp[0];
            startY = sp[1];
        }
    }

    public boolean isEmpty() {
        return numSegs == 0;
    }

    @Override
    public java.awt.geom.Rectangle2D getBounds2D() {
        if (numSegs == 0) {
            return new Rectangle2D.Double(0, 0, 0, 0);
        }
        double minX = java.lang.Double.POSITIVE_INFINITY;
        double minY = java.lang.Double.POSITIVE_INFINITY;
        double maxX = java.lang.Double.NEGATIVE_INFINITY;
        double maxY = java.lang.Double.NEGATIVE_INFINITY;
        int c = 0;
        for (int i = 0; i < numSegs; i++) {
            int n = COORDS_PER_SEG[segTypes[i]];
            for (int j = 0; j < n; j += 2) {
                double x = segCoords[c + j];
                double y = segCoords[c + j + 1];
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
            c += n;
        }
        if (minX > maxX) {
            return new Rectangle2D.Double(0, 0, 0, 0);
        }
        return new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
    }

    @Override
    public java.awt.Rectangle getBounds() {
        java.awt.geom.Rectangle2D b = getBounds2D();
        int x = (int) Math.floor(b.getMinX());
        int y = (int) Math.floor(b.getMinY());
        int w = (int) Math.ceil(b.getMaxX()) - x;
        int h = (int) Math.ceil(b.getMaxY()) - y;
        return new java.awt.Rectangle(x, y, w, h);
    }

    @Override
    public PathIterator getPathIterator(AffineTransform at) {
        return new SegIterator(this, at);
    }

    @Override
    public PathIterator getPathIterator(AffineTransform at, double flatness) {
        return new SegIterator(this, at);
    }

    @Override
    public Object clone() {
        try {
            Path2D p = (Path2D) super.clone();
            p.segTypes = segTypes.clone();
            p.segCoords = segCoords.clone();
            return p;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    private static final class SegIterator implements PathIterator {
        private final Path2D path;
        private final AffineTransform at;
        private int segIndex;
        private int coordIndex;

        SegIterator(Path2D path, AffineTransform at) {
            this.path = path;
            this.at = at;
        }

        @Override
        public int currentSegment(double[] coords) {
            int type = path.segTypes[segIndex];
            int n = COORDS_PER_SEG[type];
            if (n > 0) {
                System.arraycopy(path.segCoords, coordIndex, coords, 0, n);
                if (at != null && !at.isIdentity()) {
                    at.transform(coords, 0, coords, 0, n / 2);
                }
            }
            return type;
        }

        @Override
        public int currentSegment(float[] coords) {
            double[] tmp = new double[6];
            int type = currentSegment(tmp);
            for (int i = 0; i < COORDS_PER_SEG[type]; i++) {
                coords[i] = (float) tmp[i];
            }
            return type;
        }

        @Override
        public boolean isDone() {
            return segIndex >= path.numSegs;
        }

        @Override
        public void next() {
            coordIndex += COORDS_PER_SEG[path.segTypes[segIndex]];
            segIndex++;
        }
    }

    public static class Float extends Path2D {
        private static final long serialVersionUID = 6990832518056089384L;

        public Float() {
        }

        public Float(int rule) {
            super(rule);
        }

        public Float(int rule, int initialCapacity) {
            super(rule, initialCapacity);
        }

        public Float(java.awt.Shape s) {
            append(s, false);
        }

        public Float(PathIterator pi) {
            append(pi, false);
        }
    }

    public static class Double extends Path2D {
        private static final long serialVersionUID = 7789924472695575998L;

        public Double() {
        }

        public Double(int rule) {
            super(rule);
        }

        public Double(int rule, int initialCapacity) {
            super(rule, initialCapacity);
        }

        public Double(java.awt.Shape s) {
            append(s, false);
        }

        public Double(PathIterator pi) {
            append(pi, false);
        }
    }
}
