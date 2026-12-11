// Stands in for Android's (see Rect).
package android.graphics;

public class RectF {
    public float left, top, right, bottom;
    public RectF() {}
    public RectF(float left, float top, float right, float bottom) { set(left, top, right, bottom); }
    public RectF(Rect r) { set(r.left, r.top, r.right, r.bottom); }
    public RectF(RectF r) { set(r.left, r.top, r.right, r.bottom); }
    public void set(float left, float top, float right, float bottom) { this.left = left; this.top = top; this.right = right; this.bottom = bottom; }
    public final float width() { return right - left; }
    public final float height() { return bottom - top; }
    public void offset(float dx, float dy) { left += dx; right += dx; top += dy; bottom += dy; }
}
