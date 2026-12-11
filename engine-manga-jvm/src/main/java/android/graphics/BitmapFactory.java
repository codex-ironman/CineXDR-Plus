// Stands in for Android's (see Bitmap): JPEG, PNG and GIF by Java's own ImageIO, WebP by TwelveMonkeys' reader.
package android.graphics;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

public class BitmapFactory {
    public static class Options {
        public boolean inJustDecodeBounds;
        public int inSampleSize = 1;
        public Bitmap.Config inPreferredConfig = Bitmap.Config.ARGB_8888;
        public boolean inMutable;
        public boolean inScaled = true;
        public int inDensity, inTargetDensity;
        public int outWidth = -1, outHeight = -1;
        public String outMimeType;
        public Bitmap inBitmap;
    }

    public static Bitmap decodeStream(InputStream is) { return decodeStream(is, null, null); }
    public static Bitmap decodeStream(InputStream is, Rect outPadding, Options opts) {
        if (is == null) return null;
        try { return decode(is.readAllBytes(), opts); } catch (Exception e) { return null; }
    }
    public static Bitmap decodeByteArray(byte[] data, int offset, int length) { return decodeByteArray(data, offset, length, null); }
    public static Bitmap decodeByteArray(byte[] data, int offset, int length, Options opts) {
        byte[] b = offset == 0 && length == data.length ? data : java.util.Arrays.copyOfRange(data, offset, offset + length);
        try { return decode(b, opts); } catch (Exception e) { return null; }
    }
    public static Bitmap decodeFile(String path) { return decodeFile(path, null); }
    public static Bitmap decodeFile(String path, Options opts) {
        try { return decode(Files.readAllBytes(new File(path).toPath()), opts); } catch (Exception e) { return null; }
    }

    private static Bitmap decode(byte[] bytes, Options opts) throws Exception {
        boolean webp = bytes.length > 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F' && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
        BufferedImage image = null;
        if (webp) {
            ImageReader reader = new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi().createReaderInstance(null);
            try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                reader.setInput(in);
                if (opts != null) { opts.outWidth = reader.getWidth(0); opts.outHeight = reader.getHeight(0); opts.outMimeType = "image/webp"; if (opts.inJustDecodeBounds) return null; }
                image = reader.read(0);
            } finally { reader.dispose(); }
        } else image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null) return null;
        if (opts != null) {
            opts.outWidth = image.getWidth(); opts.outHeight = image.getHeight();
            if (opts.outMimeType == null) opts.outMimeType = bytes.length > 1 && (bytes[0] & 0xff) == 0xff ? "image/jpeg" : "image/png";
            if (opts.inJustDecodeBounds) return null;
        }
        Bitmap b = new Bitmap(image, opts == null ? null : opts.inPreferredConfig);
        int s = opts == null ? 1 : Math.max(1, opts.inSampleSize);
        return s > 1 ? Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth() / s), Math.max(1, b.getHeight() / s), true) : b;
    }
}
