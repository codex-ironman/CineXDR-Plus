package dev.akash.cs3engine.java8;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * What Java 8 added to Java's own classes and Android has only from 7.0 (API 24) or 8.0 (26), for an extension's code on
 * older Android: {@code OldJava} sends its calls here. A default method of an interface takes the object it was called
 * on first ({@code map.compute(k, f)} is {@code compute(map, k, f)}), done as Java's own default does (a ConcurrentMap's
 * as ConcurrentMap's, with its atomic putIfAbsent, replace and remove); a static method is named after its class
 * ({@code Math.floorMod} is {@code Math_floorMod}). Only what Android 6 has is used here, so that nothing in it needs
 * desugaring.
 */
@SuppressWarnings({"unchecked", "rawtypes", "unused"})
public final class J8 {
    private J8() {}

    // Map's default methods.

    public static Object getOrDefault(Map m, Object key, Object fallback) {
        Object v = m.get(key);
        return v != null || m.containsKey(key) ? v : fallback;
    }

    public static Object putIfAbsent(Map m, Object key, Object value) {
        if (m instanceof ConcurrentMap) return ((ConcurrentMap) m).putIfAbsent(key, value);
        Object v = m.get(key);
        if (v == null) v = m.put(key, value);
        return v;
    }

    public static boolean remove(Map m, Object key, Object value) {
        if (m instanceof ConcurrentMap) return ((ConcurrentMap) m).remove(key, value);
        Object v = m.get(key);
        if (!eq(v, value) || (v == null && !m.containsKey(key))) return false;
        m.remove(key);
        return true;
    }

    public static Object replace(Map m, Object key, Object value) {
        if (m instanceof ConcurrentMap) return ((ConcurrentMap) m).replace(key, value);
        Object v = m.get(key);
        if (v != null || m.containsKey(key)) v = m.put(key, value);
        return v;
    }

    public static boolean replace(Map m, Object key, Object old, Object value) {
        if (m instanceof ConcurrentMap) return ((ConcurrentMap) m).replace(key, old, value);
        Object v = m.get(key);
        if (!eq(v, old) || (v == null && !m.containsKey(key))) return false;
        m.put(key, value);
        return true;
    }

    public static Object computeIfAbsent(Map m, Object key, Fn.Function f) {
        Object v = m.get(key);
        if (v != null) return v;
        Object made = f.apply(key);
        if (made == null) return null;
        if (m instanceof ConcurrentMap) {
            Object there = ((ConcurrentMap) m).putIfAbsent(key, made);
            return there != null ? there : made;
        }
        m.put(key, made);
        return made;
    }

    public static Object computeIfPresent(Map m, Object key, Fn.BiFunction f) {
        if (m instanceof ConcurrentMap) {
            ConcurrentMap c = (ConcurrentMap) m;
            Object old;
            while ((old = c.get(key)) != null) {
                Object made = f.apply(key, old);
                if (made != null ? c.replace(key, old, made) : c.remove(key, old)) return made;
            }
            return null;
        }
        Object old = m.get(key);
        if (old == null) return null;
        Object made = f.apply(key, old);
        if (made != null) m.put(key, made); else m.remove(key);
        return made;
    }

    public static Object compute(Map m, Object key, Fn.BiFunction f) {
        if (m instanceof ConcurrentMap) {
            ConcurrentMap c = (ConcurrentMap) m;
            while (true) {
                Object old = c.get(key);
                Object made = f.apply(key, old);
                if (made == null) {
                    if (old == null || c.remove(key, old)) return null;
                } else if (old == null ? c.putIfAbsent(key, made) == null : c.replace(key, old, made)) {
                    return made;
                }
            }
        }
        Object old = m.get(key);
        Object made = f.apply(key, old);
        if (made == null) {
            if (old != null || m.containsKey(key)) m.remove(key);
            return null;
        }
        m.put(key, made);
        return made;
    }

    public static Object merge(Map m, Object key, Object value, Fn.BiFunction f) {
        if (value == null) throw new NullPointerException();
        if (m instanceof ConcurrentMap) {
            ConcurrentMap c = (ConcurrentMap) m;
            Object old = c.get(key);
            while (true) {
                if (old != null) {
                    Object made = f.apply(old, value);
                    if (made != null ? c.replace(key, old, made) : c.remove(key, old)) return made;
                    old = c.get(key);
                } else {
                    old = c.putIfAbsent(key, value);
                    if (old == null) return value;
                }
            }
        }
        Object old = m.get(key);
        Object made = old == null ? value : f.apply(old, value);
        if (made == null) m.remove(key); else m.put(key, made);
        return made;
    }

    public static void forEach(Map m, Fn.BiConsumer f) {
        for (Object o : m.entrySet()) {
            Map.Entry e = (Map.Entry) o;
            f.accept(e.getKey(), e.getValue());
        }
    }

    public static void replaceAll(Map m, Fn.BiFunction f) {
        for (Object o : m.entrySet()) {
            Map.Entry e = (Map.Entry) o;
            e.setValue(f.apply(e.getKey(), e.getValue()));
        }
    }

    // Collection's, Iterable's, List's and Iterator's.

    public static boolean removeIf(Collection c, Fn.Predicate p) {
        boolean removed = false;
        for (Iterator it = c.iterator(); it.hasNext(); ) {
            if (p.test(it.next())) { it.remove(); removed = true; }
        }
        return removed;
    }

    public static void forEach(Iterable i, Fn.Consumer f) {
        for (Object o : i) f.accept(o);
    }

    public static void forEachRemaining(Iterator i, Fn.Consumer f) {
        while (i.hasNext()) f.accept(i.next());
    }

    public static void sort(List l, Comparator c) {
        Collections.sort(l, c);
    }

    public static void replaceAll(List l, Fn.UnaryOperator f) {
        for (ListIterator it = l.listIterator(); it.hasNext(); ) it.set(f.apply(it.next()));
    }

    // ConcurrentHashMap.newKeySet: a Set (its KeySetView is renamed Set).

    public static Set newKeySet() {
        return Collections.newSetFromMap(new ConcurrentHashMap());
    }

    public static Set newKeySet(int size) {
        return Collections.newSetFromMap(new ConcurrentHashMap(size));
    }

    // Static methods, named after their class.

    public static int Boolean_hashCode(boolean b) { return b ? 1231 : 1237; }
    public static boolean Boolean_logicalAnd(boolean a, boolean b) { return a && b; }
    public static boolean Boolean_logicalOr(boolean a, boolean b) { return a || b; }
    public static boolean Boolean_logicalXor(boolean a, boolean b) { return a ^ b; }
    public static int Byte_hashCode(byte b) { return b; }
    public static int Short_hashCode(short s) { return s; }
    public static int Character_hashCode(char c) { return c; }
    public static int Integer_hashCode(int i) { return i; }
    public static int Integer_sum(int a, int b) { return a + b; }
    public static int Integer_max(int a, int b) { return Math.max(a, b); }
    public static int Integer_min(int a, int b) { return Math.min(a, b); }
    public static int Long_hashCode(long l) { return (int) (l ^ (l >>> 32)); }
    public static long Long_sum(long a, long b) { return a + b; }
    public static long Long_max(long a, long b) { return Math.max(a, b); }
    public static long Long_min(long a, long b) { return Math.min(a, b); }
    public static int Double_hashCode(double d) { return Long_hashCode(Double.doubleToLongBits(d)); }
    public static boolean Double_isFinite(double d) { return Math.abs(d) <= Double.MAX_VALUE; }
    public static double Double_sum(double a, double b) { return a + b; }
    public static double Double_max(double a, double b) { return Math.max(a, b); }
    public static double Double_min(double a, double b) { return Math.min(a, b); }
    public static int Float_hashCode(float f) { return Float.floatToIntBits(f); }
    public static boolean Float_isFinite(float f) { return Math.abs(f) <= Float.MAX_VALUE; }
    public static float Float_sum(float a, float b) { return a + b; }
    public static float Float_max(float a, float b) { return Math.max(a, b); }
    public static float Float_min(float a, float b) { return Math.min(a, b); }

    public static int Math_floorDiv(int x, int y) {
        int q = x / y;
        if ((x ^ y) < 0 && q * y != x) q--;
        return q;
    }
    public static long Math_floorDiv(long x, long y) {
        long q = x / y;
        if ((x ^ y) < 0 && q * y != x) q--;
        return q;
    }
    public static int Math_floorMod(int x, int y) { return x - Math_floorDiv(x, y) * y; }
    public static long Math_floorMod(long x, long y) { return x - Math_floorDiv(x, y) * y; }
    public static int Math_addExact(int x, int y) {
        int r = x + y;
        if (((x ^ r) & (y ^ r)) < 0) throw new ArithmeticException("integer overflow");
        return r;
    }
    public static long Math_addExact(long x, long y) {
        long r = x + y;
        if (((x ^ r) & (y ^ r)) < 0) throw new ArithmeticException("long overflow");
        return r;
    }
    public static int Math_subtractExact(int x, int y) {
        int r = x - y;
        if (((x ^ y) & (x ^ r)) < 0) throw new ArithmeticException("integer overflow");
        return r;
    }
    public static long Math_subtractExact(long x, long y) {
        long r = x - y;
        if (((x ^ y) & (x ^ r)) < 0) throw new ArithmeticException("long overflow");
        return r;
    }
    public static int Math_multiplyExact(int x, int y) {
        long r = (long) x * (long) y;
        if ((int) r != r) throw new ArithmeticException("integer overflow");
        return (int) r;
    }
    public static long Math_multiplyExact(long x, long y) {
        long r = x * y;
        long ax = Math.abs(x), ay = Math.abs(y);
        if (((ax | ay) >>> 31 != 0) && ((y != 0 && r / y != x) || (x == Long.MIN_VALUE && y == -1))) throw new ArithmeticException("long overflow");
        return r;
    }
    public static int Math_incrementExact(int a) { return Math_addExact(a, 1); }
    public static long Math_incrementExact(long a) { return Math_addExact(a, 1L); }
    public static int Math_decrementExact(int a) { return Math_subtractExact(a, 1); }
    public static long Math_decrementExact(long a) { return Math_subtractExact(a, 1L); }
    public static int Math_negateExact(int a) { return Math_subtractExact(0, a); }
    public static long Math_negateExact(long a) { return Math_subtractExact(0L, a); }
    public static int Math_toIntExact(long v) {
        if ((int) v != v) throw new ArithmeticException("integer overflow");
        return (int) v;
    }
    public static double Math_nextDown(double d) { return Math.nextAfter(d, Double.NEGATIVE_INFINITY); }
    public static float Math_nextDown(float f) { return Math.nextAfter(f, Double.NEGATIVE_INFINITY); }

    // Android 8.0's (26).

    public static String String_join(CharSequence sep, CharSequence... parts) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.length; i++) { if (i > 0) b.append(sep); b.append(parts[i]); }
        return b.toString();
    }
    public static String String_join(CharSequence sep, Iterable parts) {
        StringBuilder b = new StringBuilder();
        boolean first = true;
        for (Object o : parts) { if (!first) b.append(sep); b.append((CharSequence) o); first = false; }
        return b.toString();
    }
    public static int Integer_compareUnsigned(int a, int b) { return Integer.compare(a + Integer.MIN_VALUE, b + Integer.MIN_VALUE); }
    public static long Integer_toUnsignedLong(int i) { return i & 0xffffffffL; }
    public static int Integer_divideUnsigned(int a, int b) { return (int) (Integer_toUnsignedLong(a) / Integer_toUnsignedLong(b)); }
    public static int Integer_remainderUnsigned(int a, int b) { return (int) (Integer_toUnsignedLong(a) % Integer_toUnsignedLong(b)); }
    public static String Integer_toUnsignedString(int i) { return Long.toString(Integer_toUnsignedLong(i)); }
    public static String Integer_toUnsignedString(int i, int radix) { return Long.toString(Integer_toUnsignedLong(i), radix); }
    public static int Integer_parseUnsignedInt(String s) { return Integer_parseUnsignedInt(s, 10); }
    public static int Integer_parseUnsignedInt(String s, int radix) {
        if (s == null) throw new NumberFormatException("null");
        if (s.startsWith("-")) throw new NumberFormatException("Illegal leading minus sign on unsigned string " + s + ".");
        long v = Long.parseLong(s, radix);
        if ((v & 0xffffffff00000000L) != 0) throw new NumberFormatException("String value " + s + " exceeds range of unsigned int.");
        return (int) v;
    }
    public static int Long_compareUnsigned(long a, long b) { return Long.compare(a + Long.MIN_VALUE, b + Long.MIN_VALUE); }
    public static long Long_divideUnsigned(long a, long b) {
        if (b < 0) return Long_compareUnsigned(a, b) < 0 ? 0L : 1L;
        if (a >= 0) return a / b;
        long q = ((a >>> 1) / b) << 1;
        long r = a - q * b;
        return q + (Long_compareUnsigned(r, b) >= 0 ? 1 : 0);
    }
    public static long Long_remainderUnsigned(long a, long b) { return a - Long_divideUnsigned(a, b) * b; }
    public static String Long_toUnsignedString(long l) { return Long_toUnsignedString(l, 10); }
    public static String Long_toUnsignedString(long l, int radix) {
        if (l >= 0) return Long.toString(l, radix);
        long q = Long_divideUnsigned(l, radix);
        return Long.toString(q, radix) + Character.forDigit((int) (l - q * radix), radix);
    }
    public static long Long_parseUnsignedLong(String s) { return Long_parseUnsignedLong(s, 10); }
    public static long Long_parseUnsignedLong(String s, int radix) {
        if (s == null) throw new NumberFormatException("null");
        if (s.startsWith("-")) throw new NumberFormatException("Illegal leading minus sign on unsigned string " + s + ".");
        java.math.BigInteger v = new java.math.BigInteger(s, radix);
        if (v.bitLength() > 64) throw new NumberFormatException("String value " + s + " exceeds range of unsigned long.");
        return v.longValue();
    }

    private static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b); }
}
