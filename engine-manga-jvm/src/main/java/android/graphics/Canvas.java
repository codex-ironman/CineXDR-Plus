// Stands in for Android's (see Bitmap): drawing pictures onto a picture, as extensions put a cut-up page together.
package android.graphics;

import java.awt.Graphics2D;
import java.awt.RenderingHints;

public class Canvas {
    private Bitmap bitmap;
    private Graphics2D g;

    public Canvas() {}
    public Canvas(Bitmap bitmap) { setBitmap(bitmap); }
    public void setBitmap(Bitmap bitmap) {
        if (g != null) g.dispose();
        this.bitmap = bitmap;
        g = bitmap == null ? null : bitmap.image.createGraphics();
        if (g != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }
    public int getWidth() { return bitmap == null ? 0 : bitmap.getWidth(); }
    public int getHeight() { return bitmap == null ? 0 : bitmap.getHeight(); }

    public void drawBitmap(Bitmap b, Rect src, Rect dst, Paint paint) {
        Rect s = src != null ? src : new Rect(0, 0, b.getWidth(), b.getHeight());
        g.drawImage(b.image, dst.left, dst.top, dst.right, dst.bottom, s.left, s.top, s.right, s.bottom, null);
    }
    public void drawBitmap(Bitmap b, Rect src, RectF dst, Paint paint) {
        drawBitmap(b, src, new Rect(Math.round(dst.left), Math.round(dst.top), Math.round(dst.right), Math.round(dst.bottom)), paint);
    }
    public void drawBitmap(Bitmap b, float left, float top, Paint paint) { g.drawImage(b.image, Math.round(left), Math.round(top), null); }
    public void drawColor(int color) {
        java.awt.Composite was = g.getComposite();
        g.setComposite(java.awt.AlphaComposite.Src);
        g.setColor(new java.awt.Color(color, true)); g.fillRect(0, 0, getWidth(), getHeight());
        g.setComposite(was);
    }
    public void drawRect(Rect r, Paint paint) { g.fillRect(r.left, r.top, r.width(), r.height()); }
    public int save() { return 1; }
    public void restore() {}
    public void translate(float dx, float dy) { g.translate(dx, dy); }
    public void scale(float sx, float sy) { g.scale(sx, sy); }
    public void rotate(float degrees) { g.rotate(Math.toRadians(degrees)); }
}
