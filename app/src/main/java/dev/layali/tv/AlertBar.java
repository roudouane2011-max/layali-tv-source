package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import dev.layali.tv.guard.Level;

/** Non-blocking pill shown at the top of a screen when the guard raises an alert. */
public final class AlertBar extends TextView {
    private final Handler h = new Handler(Looper.getMainLooper());
    private final GradientDrawable bg;
    private final Runnable hide = new Runnable() {
        @Override public void run() {
            animate().alpha(0f).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() { setVisibility(View.GONE); }
            }).start();
        }
    };

    public AlertBar(Context c) {
        super(c);
        setTypeface(Theme.bold(c));
        setTextSize(14);
        setTextColor(Color.WHITE);
        setGravity(Gravity.CENTER);
        setMaxLines(2);
        setEllipsize(TextUtils.TruncateAt.END);
        setMaxWidth(Theme.dp(c, 640));
        setPadding(Theme.dp(c, 20), Theme.dp(c, 10), Theme.dp(c, 20), Theme.dp(c, 10));
        bg = Theme.rounded(c, DesignTokens.COLOR_F0B45309, 22);
        setBackground(bg);
        setElevation(Theme.dp(c, 12));
        setAlpha(0f);
        setVisibility(View.GONE);
        setClickable(false);
        setFocusable(false);
    }

    public void show(Level level, String text) {
        bg.setColor(level == Level.ERROR ? DesignTokens.COLOR_F0B91C1C : level == Level.WARN ? DesignTokens.COLOR_F0B45309 : DesignTokens.COLOR_F0D8C7F2);
        setText(text);
        setVisibility(View.VISIBLE);
        animate().cancel();
        animate().alpha(1f).setDuration(150).start();
        h.removeCallbacks(hide);
        h.postDelayed(hide, level == Level.ERROR ? 6000 : 4000);
    }
}
