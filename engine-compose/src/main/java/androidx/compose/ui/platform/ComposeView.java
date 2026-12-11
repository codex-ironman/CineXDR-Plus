package androidx.compose.ui.platform;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import androidx.compose.runtime.Composer;
import com.streamlah.compose.Mirror;
import dev.akash.cs3engine.stubs.MainThread;
import kotlin.Unit;
import kotlin.jvm.functions.Function2;
import kotlin.jvm.internal.DefaultConstructorMarker;

/**
 * Android's ComposeView, for an extension's screen made with Compose: what it composes runs on desktop Compose out of
 * sight ({@link Mirror}), and shows here as the engine's own stand-in views, which the engine reads and acts on as any.
 */
public class ComposeView extends LinearLayout {
    private Mirror mirror;

    public ComposeView(Context context) { this(context, null, 0); }
    public ComposeView(Context context, AttributeSet attrs) { this(context, attrs, 0); }
    public ComposeView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
    }
    /** Kotlin's, for its defaults. */
    public ComposeView(Context context, AttributeSet attrs, int defStyleAttr, int mask, DefaultConstructorMarker marker) {
        this(context, (mask & 2) != 0 ? null : attrs, (mask & 4) != 0 ? 0 : defStyleAttr);
    }

    public void setContent(Function2<? super Composer, ? super Integer, Unit> content) {
        Runnable run = () -> {
            if (mirror == null) mirror = new Mirror(this);
            mirror.setContent(content);
        };
        if (MainThread.isMainThread()) run.run(); else MainThread.post(run);
    }
    public void setViewCompositionStrategy(ViewCompositionStrategy strategy) {}
    public void disposeComposition() { if (mirror != null) mirror.close(); mirror = null; }
    public void createComposition() {}
    public boolean getHasComposition() { return mirror != null; }
    /** The mirror let go of itself. */
    public void forget(Mirror m) { if (mirror == m) mirror = null; }
}
