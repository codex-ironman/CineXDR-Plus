package dev.akash.cs3engine.java8;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * java.util.Base64, which Android has from 8.0 (API 26), for an extension's code on older Android: {@code OldJava}
 * renames it and its Encoder and Decoder to these. Done with android.util.Base64, which has been there from the start:
 * the basic and URL-safe alphabets with or without padding, MIME's lines of 76 with CRLF.
 */
public final class Base64 {
    private Base64() {}

    private static final int BASIC = android.util.Base64.NO_WRAP;
    private static final int URL = android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE;
    private static final int MIME = android.util.Base64.CRLF;

    public static Encoder getEncoder() { return new Encoder(BASIC); }
    public static Encoder getUrlEncoder() { return new Encoder(URL); }
    public static Encoder getMimeEncoder() { return new Encoder(MIME); }
    public static Decoder getDecoder() { return new Decoder(android.util.Base64.DEFAULT); }
    public static Decoder getUrlDecoder() { return new Decoder(android.util.Base64.URL_SAFE); }
    public static Decoder getMimeDecoder() { return new Decoder(android.util.Base64.DEFAULT); }

    public static final class Encoder {
        private final int flags;
        Encoder(int flags) { this.flags = flags; }

        public byte[] encode(byte[] src) {
            byte[] out = android.util.Base64.encode(src, flags);
            // Android ends MIME's last line with CRLF, Java doesn't.
            if ((flags & android.util.Base64.NO_WRAP) == 0 && out.length >= 2 && out[out.length - 1] == '\n') {
                int cut = out[out.length - 2] == '\r' ? 2 : 1;
                byte[] trimmed = new byte[out.length - cut];
                System.arraycopy(out, 0, trimmed, 0, trimmed.length);
                return trimmed;
            }
            return out;
        }
        public int encode(byte[] src, byte[] dst) {
            byte[] out = encode(src);
            if (dst.length < out.length) throw new IllegalArgumentException("Output byte array is too small for encoding all input bytes");
            System.arraycopy(out, 0, dst, 0, out.length);
            return out.length;
        }
        public String encodeToString(byte[] src) { return new String(encode(src), StandardCharsets.ISO_8859_1); }
        public ByteBuffer encode(ByteBuffer buffer) {
            byte[] src = new byte[buffer.remaining()];
            buffer.get(src);
            return ByteBuffer.wrap(encode(src));
        }
        public Encoder withoutPadding() { return new Encoder(flags | android.util.Base64.NO_PADDING); }
    }

    public static final class Decoder {
        private final int flags;
        Decoder(int flags) { this.flags = flags; }

        public byte[] decode(byte[] src) { return android.util.Base64.decode(src, flags); }
        public byte[] decode(String src) { return android.util.Base64.decode(src, flags); }
        public int decode(byte[] src, byte[] dst) {
            byte[] out = decode(src);
            if (dst.length < out.length) throw new IllegalArgumentException("Output byte array is too small for decoding all input bytes");
            System.arraycopy(out, 0, dst, 0, out.length);
            return out.length;
        }
        public ByteBuffer decode(ByteBuffer buffer) {
            byte[] src = new byte[buffer.remaining()];
            buffer.get(src);
            return ByteBuffer.wrap(decode(src));
        }
    }
}
