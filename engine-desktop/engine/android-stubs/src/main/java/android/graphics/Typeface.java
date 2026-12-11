package android.graphics;

/** A typeface's style and weight: all a stand-in keeps (a sheet's text is bold or not). */
public class Typeface {
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int BOLD_ITALIC = 3;

    public static final Typeface DEFAULT = new Typeface(NORMAL, 400);
    public static final Typeface DEFAULT_BOLD = new Typeface(BOLD, 700);
    public static final Typeface SANS_SERIF = new Typeface(NORMAL, 400);
    public static final Typeface SERIF = new Typeface(NORMAL, 400);
    public static final Typeface MONOSPACE = new Typeface(NORMAL, 400);

    private final int style;
    private final int weight;

    private Typeface(int style, int weight) {
        this.style = style;
        this.weight = weight;
    }

    public static Typeface create(Typeface family, int style) {
        return defaultFromStyle(style);
    }

    public static Typeface create(String familyName, int style) {
        return defaultFromStyle(style);
    }

    public static Typeface create(Typeface family, int weight, boolean italic) {
        return new Typeface((weight >= 600 ? BOLD : NORMAL) | (italic ? ITALIC : NORMAL), weight);
    }

    /**
     * A font of the extension's own (Eclipsia's Inter): the sheet draws the app's, so only its weight is kept,
     * guessed from the file's name. Never null, as Android's never is (Eclipsia's settings failed on null).
     */
    public static Typeface createFromAsset(android.content.res.AssetManager assets, String path) {
        return named(path);
    }

    public static Typeface createFromFile(java.io.File file) {
        return named(file == null ? null : file.getName());
    }

    public static Typeface createFromFile(String path) {
        return named(path);
    }

    private static Typeface named(String path) {
        String name = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
        int weight = name.contains("black") || name.contains("heavy") ? 900
                : name.contains("extrabold") || name.contains("extra-bold") ? 800
                : name.contains("semibold") || name.contains("semi-bold") ? 600
                : name.contains("bold") ? 700
                : name.contains("medium") ? 500
                : name.contains("light") || name.contains("thin") ? 300
                : 400;
        return create(DEFAULT, weight, name.contains("italic"));
    }

    public static Typeface defaultFromStyle(int style) {
        return new Typeface(style & BOLD_ITALIC, (style & BOLD) != 0 ? 700 : 400);
    }

    public int getStyle() { return style; }
    public final boolean isBold() { return (style & BOLD) != 0; }
    public final boolean isItalic() { return (style & ITALIC) != 0; }
    public int getWeight() { return weight; }
}
