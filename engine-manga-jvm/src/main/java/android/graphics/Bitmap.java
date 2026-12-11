// Stands in for Android's, on Java's own pictures (java.awt.image), for extensions that cut up and reassemble a site's
// pictures: SkyStream's stand-ins of Android have none that works. Computers only: an iPhone's Java has no java.awt.
package android.graphics;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

public final class Bitmap {
    public enum Config { ALPHA_8, RGB_565, ARGB_4444, ARGB_8888, RGBA_F16, HARDWARE, RGBA_1010102 }
    public enum CompressFormat { JPEG, PNG, WEBP, WEBP_LOSSY, WEBP_LOSSLESS }

    final BufferedImage image;
    private final Config config;
    private boolean recycled;

    Bitmap(BufferedImage image, Config config) {
        if (image.getType() != BufferedImage.TYPE_INT_ARGB) {
            BufferedImage argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
            argb.getGraphics().drawImage(image, 0, 0, null);
            image = argb;
        }
        this.image = image;
        this.config = config == null ? Config.ARGB_8888 : config;
    }

    public static Bitmap createBitmap(int width, int height, Config config) { return new Bitmap(new BufferedImage(Math.max(1, width), Math.max(1, height), BufferedImage.TYPE_INT_ARGB), config); }
    public static Bitmap createBitmap(Bitmap source) { return source.copy(source.config, true); }
    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height) {
        Bitmap b = createBitmap(width, height, source.config);
        b.image.getGraphics().drawImage(source.image.getSubimage(x, y, width, height), 0, 0, null);
        return b;
    }
    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height, Matrix m, boolean filter) { return createBitmap(source, x, y, width, height); }
    public static Bitmap createBitmap(int[] colors, int width, int height, Config config) { return createBitmap(colors, 0, width, width, height, config); }
    public static Bitmap createBitmap(int[] colors, int offset, int stride, int width, int height, Config config) {
        Bitmap b = createBitmap(width, height, config);
        b.setPixels(colors, offset, stride, 0, 0, width, height);
        return b;
    }
    public static Bitmap createScaledBitmap(Bitmap src, int width, int height, boolean filter) {
        Bitmap b = createBitmap(width, height, src.config);
        java.awt.Graphics2D g = b.image.createGraphics();
        if (filter) g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src.image, 0, 0, width, height, null);
        g.dispose();
        return b;
    }

    public int getWidth() { return image.getWidth(); }
    public int getHeight() { return image.getHeight(); }
    public Config getConfig() { return config; }
    public boolean hasAlpha() { return true; }
    public boolean isMutable() { return true; }
    public boolean isRecycled() { return recycled; }
    public void recycle() { recycled = true; }
    public int getByteCount() { return getWidth() * getHeight() * 4; }
    public int getAllocationByteCount() { return getByteCount(); }
    public int getRowBytes() { return getWidth() * 4; }
    public int getDensity() { return 160; }
    public void setDensity(int density) {}
    public void setHasAlpha(boolean hasAlpha) {}

    public int getPixel(int x, int y) { return image.getRGB(x, y); }
    public void setPixel(int x, int y, int color) { image.setRGB(x, y, color); }
    public void getPixels(int[] pixels, int offset, int stride, int x, int y, int width, int height) { image.getRGB(x, y, width, height, pixels, offset, stride); }
    public void setPixels(int[] pixels, int offset, int stride, int x, int y, int width, int height) { image.setRGB(x, y, width, height, pixels, offset, stride); }
    public void eraseColor(int color) { java.util.Arrays.fill(((java.awt.image.DataBufferInt) image.getRaster().getDataBuffer()).getData(), color); }

    public Bitmap copy(Config config, boolean mutable) {
        Bitmap b = createBitmap(getWidth(), getHeight(), config);
        b.image.getGraphics().drawImage(image, 0, 0, null);
        return b;
    }

    public boolean compress(CompressFormat format, int quality, OutputStream out) {
        try {
            if (format == CompressFormat.JPEG) {
                // A JPEG has no alpha: on white, as Android's does on black or white alike for opaque pictures.
                BufferedImage rgb = new BufferedImage(getWidth(), getHeight(), BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics2D g = rgb.createGraphics();
                g.setColor(java.awt.Color.WHITE); g.fillRect(0, 0, getWidth(), getHeight());
                g.drawImage(image, 0, 0, null); g.dispose();
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
                ImageWriter writer = writers.next();
                ImageWriteParam p = writer.getDefaultWriteParam();
                p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                p.setCompressionQuality(Math.max(0, Math.min(100, quality)) / 100f);
                try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
                    writer.setOutput(ios);
                    writer.write(null, new IIOImage(rgb, null, null), p);
                } finally { writer.dispose(); }
                return true;
            }
            // WebP can't be written here: PNG, which every reader of it takes.
            return ImageIO.write(image, "png", out);
        } catch (Exception e) {
            return false;
        }
    }
}
