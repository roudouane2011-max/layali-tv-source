package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Bottom undo pill after removing a favourite (point 3). Focusable so the
 * remote can reach it; auto-hides after FavUndo.WINDOW_MS.
 */
public final class FavUndoBar extends LinearLayout {
    private final Handler h = new Handler(Looper.getMainLooper());
    private Runnable onUndo;
    private View prevFocus;
    private final Runnable hide = () -> { setVisibility(View.GONE); restoreFocus(); };
    private void restoreFocus() {
        if (prevFocus != null && prevFocus.isShown()) prevFocus.requestFocus();
        prevFocus = null;
    }

    public FavUndoBar(Activity a) {
        super(a);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Theme.dp(a, 18), Theme.dp(a, 10), Theme.dp(a, 10), Theme.dp(a, 10));
        setBackground(Theme.rounded(a, DesignTokens.COLOR_F01A0C2E, 22));
        setElevation(Theme.dp(a, 12));
        setVisibility(View.GONE);
        TextView msg = Theme.text(a, a.getString(R.string.fav_removed), 14, Color.WHITE, false);
        addView(msg);
        TextView undo = Theme.brandPill(a, a.getString(R.string.fav_undo), true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(Theme.dp(a, 14));
        addView(undo, lp);
        undo.setOnClickListener(v -> {
            h.removeCallbacks(hide);
            setVisibility(View.GONE);
            if (onUndo != null) onUndo.run();
            restoreFocus();
        });
    }

    /** Attach to an activity root frame (bottom centre) once. */
    public static FavUndoBar attach(Activity a, FrameLayout root) {
        FavUndoBar bar = new FavUndoBar(a);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Theme.dp(a, 36);
        root.addView(bar, lp);
        return bar;
    }

    public void show(Runnable undoAction) {
        onUndo = undoAction;
        prevFocus = getRootView() == null ? null : getRootView().findFocus();
        setVisibility(View.VISIBLE);
        bringToFront();
        h.removeCallbacks(hide);
        h.postDelayed(hide, FavUndo.WINDOW_MS);
        View undo = getChildAt(1);
        if (undo != null) undo.requestFocus();
    }
}
