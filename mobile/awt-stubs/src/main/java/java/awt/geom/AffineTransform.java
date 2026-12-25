package java.awt.geom;

/**
 * Replacement for java.awt.geom.AffineTransform (absent from Android).
 *
 * <p>Implements the standard AWT 2x3 affine matrix with the same field
 * semantics and method conventions (concatenate = post-multiply,
 * preConcatenate = pre-multiply), so PDFBox's matrix math behaves exactly
 * as it does on a desktop JVM.</p>
 */
public class AffineTransform implements Cloneable, java.io.Serializable {
    private static final long serialVersionUID = 1330973210527899686L;

    public static final int TYPE_IDENTITY = 0;
    public static final int TYPE_TRANSLATION = 1;
    public static final int TYPE_UNIFORM_SCALE = 2;
    public static final int TYPE_GENERAL_SCALE = 4;
    public static final int TYPE_QUADRANT_ROTATION = 8;
    public static final int TYPE_GENERAL_ROTATION = 16;
    public static final int TYPE_GENERAL_TRANSFORM = 32;
    public static final int TYPE_FLIP = 64;
    public static final int TYPE_SHEAR = 128;

    /** x-scale / shear-x / translate-x (AWT order: m00 m01 m02 / m10 m11 m12). */
    double m00, m10, m01, m11, m02, m12;

    public AffineTransform() {
        m00 = m11 = 1;
    }

    public AffineTransform(float m00, float m10, float m01, float m11, float m02, float m12) {
        this.m00 = m00;
        this.m10 = m10;
        this.m01 = m01;
        this.m11 = m11;
        this.m02 = m02;
        this.m12 = m12;
    }

    public AffineTransform(double m00, double m10, double m01, double m11, double m02, double m12) {
        this.m00 = m00;
        this.m10 = m10;
        this.m01 = m01;
        this.m11 = m11;
        this.m02 = m02;
        this.m12 = m12;
    }

    public AffineTransform(float[] flatmatrix) {
        m00 = flatmatrix[0];
        m10 = flatmatrix[1];
        m01 = flatmatrix[2];
        m11 = flatmatrix[3];
        m02 = flatmatrix[4];
        m12 = flatmatrix[5];
    }

    public AffineTransform(double[] flatmatrix) {
        m00 = flatmatrix[0];
        m10 = flatmatrix[1];
        m01 = flatmatrix[2];
        m11 = flatmatrix[3];
        m02 = flatmatrix[4];
        m12 = flatmatrix[5];
    }

    public AffineTransform(AffineTransform tx) {
        m00 = tx.m00;
        m10 = tx.m10;
        m01 = tx.m01;
        m11 = tx.m11;
        m02 = tx.m02;
        m12 = tx.m12;
    }

    public static AffineTransform getScaleInstance(double sx, double sy) {
        AffineTransform tx = new AffineTransform();
        tx.m00 = sx;
        tx.m11 = sy;
        return tx;
    }

    public static AffineTransform getTranslateInstance(double tx, double ty) {
        AffineTransform t = new AffineTransform();
        t.m02 = tx;
        t.m12 = ty;
        return t;
    }

    public static AffineTransform getShearInstance(double shx, double shy) {
        AffineTransform t = new AffineTransform();
        t.m01 = shx;
        t.m10 = shy;
        return t;
    }

    public double getScaleX() {
        return m00;
    }

    public double getScaleY() {
        return m11;
    }

    public double getShearX() {
        return m01;
    }

    public double getShearY() {
        return m10;
    }

    public double getTranslateX() {
        return m02;
    }

    public double getTranslateY() {
        return m12;
    }

    public void getMatrix(double[] flatmatrix) {
        flatmatrix[0] = m00;
        flatmatrix[1] = m10;
        flatmatrix[2] = m01;
        flatmatrix[3] = m11;
        flatmatrix[4] = m02;
        flatmatrix[5] = m12;
    }

    public void getMatrix(float[] flatmatrix) {
        flatmatrix[0] = (float) m00;
        flatmatrix[1] = (float) m10;
        flatmatrix[2] = (float) m01;
        flatmatrix[3] = (float) m11;
        flatmatrix[4] = (float) m02;
        flatmatrix[5] = (float) m12;
    }

    public double getDeterminant() {
        return m00 * m11 - m01 * m10;
    }

    public boolean isIdentity() {
        return m00 == 1 && m10 == 0 && m01 == 0 && m11 == 1 && m02 == 0 && m12 == 0;
    }

    public int getType() {
        if (isIdentity()) {
            return TYPE_IDENTITY;
        }
        int type = 0;
        if (m02 != 0 || m12 != 0) {
            type |= TYPE_TRANSLATION;
        }
        boolean scale = m00 != 1 || m11 != 1;
        boolean shear = m01 != 0 || m10 != 0;
        if (scale && m00 == m11 && m01 == -m10) {
            type |= TYPE_UNIFORM_SCALE | TYPE_QUADRANT_ROTATION;
        } else if (shear) {
            type |= TYPE_SHEAR | TYPE_GENERAL_SCALE;
        } else if (scale) {
            type |= TYPE_GENERAL_SCALE;
        }
        return type == 0 ? TYPE_GENERAL_TRANSFORM : type;
    }

    public void setTransform(double m00, double m10, double m01, double m11, double m02, double m12) {
        this.m00 = m00;
        this.m10 = m10;
        this.m01 = m01;
        this.m11 = m11;
        this.m02 = m02;
        this.m12 = m12;
    }

    public void setTransform(AffineTransform tx) {
        setTransform(tx.m00, tx.m10, tx.m01, tx.m11, tx.m02, tx.m12);
    }

    /** this = this x tx (post-multiply), matching AWT semantics. */
    public void concatenate(AffineTransform tx) {
        double m00 = this.m00 * tx.m00 + this.m01 * tx.m10;
        double m01 = this.m00 * tx.m01 + this.m01 * tx.m11;
        double m02 = this.m00 * tx.m02 + this.m01 * tx.m12 + this.m02;
        double m10 = this.m10 * tx.m00 + this.m11 * tx.m10;
        double m11 = this.m10 * tx.m01 + this.m11 * tx.m11;
        double m12 = this.m10 * tx.m02 + this.m11 * tx.m12 + this.m12;
        setTransform(m00, m10, m01, m11, m02, m12);
    }

    /** this = tx x this (pre-multiply), matching AWT semantics. */
    public void preConcatenate(AffineTransform tx) {
        double m00 = tx.m00 * this.m00 + tx.m01 * this.m10;
        double m01 = tx.m00 * this.m01 + tx.m01 * this.m11;
        double m02 = tx.m00 * this.m02 + tx.m01 * this.m12 + tx.m02;
        double m10 = tx.m10 * this.m00 + tx.m11 * this.m10;
        double m11 = tx.m10 * this.m01 + tx.m11 * this.m11;
        double m12 = tx.m10 * this.m02 + tx.m11 * this.m12 + tx.m12;
        setTransform(m00, m10, m01, m11, m02, m12);
    }

    public AffineTransform createInverse() throws NoninvertibleTransformException {
        double det = getDeterminant();
        if (det == 0 || Double.isNaN(det) || Double.isInfinite(det)) {
            throw new NoninvertibleTransformException("Determinant is " + det);
        }
        double n00 = m11 / det;
        double n10 = -m10 / det;
        double n01 = -m01 / det;
        double n11 = m00 / det;
        double n02 = (m01 * m12 - m11 * m02) / det;
        double n12 = (m10 * m02 - m00 * m12) / det;
        return new AffineTransform(n00, n10, n01, n11, n02, n12);
    }

    public void translate(double tx, double ty) {
        m02 = m00 * tx + m01 * ty + m02;
        m12 = m10 * tx + m11 * ty + m12;
    }

    public void scale(double sx, double sy) {
        m00 *= sx;
        m01 *= sy;
        m10 *= sx;
        m11 *= sy;
    }

    public void shear(double shx, double shy) {
        double m00 = this.m00 + this.m01 * shy;
        double m10 = this.m10 + this.m11 * shy;
        double m01 = this.m00 * shx + this.m01;
        double m11 = this.m10 * shx + this.m11;
        this.m00 = m00;
        this.m10 = m10;
        this.m01 = m01;
        this.m11 = m11;
    }

    public void quadrantRotate(int numquadrants) {
        switch (((numquadrants % 4) + 4) % 4) {
            case 0:
                return;
            case 1:
                rotate(Math.PI / 2);
                return;
            case 2:
                rotate(Math.PI);
                return;
            default:
                rotate(-Math.PI / 2);
                return;
        }
    }

    public void rotate(double theta) {
        double cos = Math.cos(theta);
        double sin = Math.sin(theta);
        double m00 = this.m00 * cos + this.m01 * sin;
        double m10 = this.m10 * cos + this.m11 * sin;
        double m01 = -this.m00 * sin + this.m01 * cos;
        double m11 = -this.m10 * sin + this.m11 * cos;
        this.m00 = m00;
        this.m10 = m10;
        this.m01 = m01;
        this.m11 = m11;
    }

    public Point2D transform(Point2D src) {
        double x = m00 * src.getX() + m01 * src.getY() + m02;
        double y = m10 * src.getX() + m11 * src.getY() + m12;
        src.setLocation(x, y);
        return src;
    }

    public Point2D transform(Point2D src, Point2D dst) {
        double x = m00 * src.getX() + m01 * src.getY() + m02;
        double y = m10 * src.getX() + m11 * src.getY() + m12;
        dst.setLocation(x, y);
        return dst;
    }

    public void transform(double[] srcPts, int srcOff, double[] dstPts, int dstOff, int numPts) {
        for (int i = 0; i < numPts; i++) {
            double x = srcPts[srcOff + i * 2];
            double y = srcPts[srcOff + i * 2 + 1];
            dstPts[dstOff + i * 2] = m00 * x + m01 * y + m02;
            dstPts[dstOff + i * 2 + 1] = m10 * x + m11 * y + m12;
        }
    }

    public void transform(float[] srcPts, int srcOff, float[] dstPts, int dstOff, int numPts) {
        for (int i = 0; i < numPts; i++) {
            float x = srcPts[srcOff + i * 2];
            float y = srcPts[srcOff + i * 2 + 1];
            dstPts[dstOff + i * 2] = (float) (m00 * x + m01 * y + m02);
            dstPts[dstOff + i * 2 + 1] = (float) (m10 * x + m11 * y + m12);
        }
    }

    public java.awt.Shape createTransformedShape(java.awt.Shape src) {
        if (isIdentity()) {
            return src;
        }
        GeneralPath p = new GeneralPath(src);
        p.transform(this);
        return p;
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    @Override
    public int hashCode() {
        long bits = Double.doubleToLongBits(m00);
        bits = bits * 31 + Double.doubleToLongBits(m10);
        bits = bits * 31 + Double.doubleToLongBits(m01);
        bits = bits * 31 + Double.doubleToLongBits(m11);
        bits = bits * 31 + Double.doubleToLongBits(m02);
        bits = bits * 31 + Double.doubleToLongBits(m12);
        return (int) (bits ^ (bits >>> 32));
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof AffineTransform)) {
            return false;
        }
        AffineTransform t = (AffineTransform) obj;
        return m00 == t.m00 && m10 == t.m10 && m01 == t.m01
            && m11 == t.m11 && m02 == t.m02 && m12 == t.m12;
    }

    @Override
    public String toString() {
        return "AffineTransform[[m00=" + m00 + ", m10=" + m10 + ", m01=" + m01
            + ", m11=" + m11 + ", m02=" + m02 + ", m12=" + m12 + "]]";
    }
}
