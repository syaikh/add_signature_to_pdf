package java.awt;

import java.io.Serializable;
import java.util.Map;

/** Minimal replacement for java.awt.RenderingHints (absent from Android). */
public class RenderingHints implements Map<Object, Object>, Cloneable {
    private static final long serialVersionUID = 4874458899134335949L;

    public static final Key KEY_INTERPOLATION = null;
    public static final Key KEY_RENDERING = null;
    public static final Key KEY_ANTIALIASING = null;
    public static final Object VALUE_INTERPOLATION_BICUBIC = "INTERPOLATION_BICUBIC";
    public static final Object VALUE_INTERPOLATION_BILINEAR = "INTERPOLATION_BILINEAR";
    public static final Object VALUE_INTERPOLATION_NEAREST_NEIGHBOR = "INTERPOLATION_NEAREST_NEIGHBOR";
    public static final Object VALUE_RENDER_DEFAULT = "RENDER_DEFAULT";
    public static final Object VALUE_RENDER_QUALITY = "RENDER_QUALITY";
    public static final Object VALUE_RENDER_SPEED = "RENDER_SPEED";

    public abstract static class Key implements Serializable {
        private static final long serialVersionUID = 2623199248056965851L;
        private final int intkey;

        protected Key(int intkey) {
            this.intkey = intkey;
        }

        public final boolean isCompatibleValue(Object val) {
            return val != null;
        }

        @Override
        public final boolean equals(Object o) {
            return this == o;
        }

        @Override
        public final int hashCode() {
            return intkey;
        }
    }

    @Override
    public int size() {
        return 0;
    }

    @Override
    public boolean isEmpty() {
        return true;
    }

    @Override
    public boolean containsKey(Object key) {
        return false;
    }

    @Override
    public boolean containsValue(Object value) {
        return false;
    }

    @Override
    public Object get(Object key) {
        return null;
    }

    @Override
    public Object put(Object key, Object value) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Object remove(Object key) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void putAll(Map<?, ?> m) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void clear() {
    }

    @Override
    public java.util.Set<Object> keySet() {
        return java.util.Collections.emptySet();
    }

    @Override
    public java.util.Collection<Object> values() {
        return java.util.Collections.emptyList();
    }

    @Override
    public java.util.Set<java.util.Map.Entry<Object, Object>> entrySet() {
        return java.util.Collections.emptySet();
    }
}
