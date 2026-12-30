package dev.layali.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Small reusable full-screen state card: spinner + message for
 * LOADING, message + focusable Retry for ERROR / EMPTY.
 *
 * Identity: black (#08090D, Theme.BG) card, gold (#F5B841,
 * Theme.GOLD) only as spinner tint and Retry text. No yellow
 * frame, fill or glow anywhere: the Retry is floating gold text
 * (Theme.pill) whose focus cue is scale, per the owner rule.
 * RTL-safe: locale layout/text direction, centred gravity, and
 * only vertical margins (no physical left/right anywhere).
 */
public final class ScreenStateView extends LinearLayout {
    private final ProgressBar spinner;
    private final TextView message;
    private final TextView retry;
    private Runnable retryAction;

    public ScreenStateView(Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        setTextDirection(View.TEXT_DIRECTION_LOCALE);
        setBackgroundColor(Theme.BG); // #08090D
        int pad = Theme.dp(ctx, 24);
        setPadding(pad, pad, pad, pad);
        // Retry focus scale must not clip against the card edge.
        setClipChildren(false);
        setClipToPadding(false);
        setVisibility(View.GONE);

        spinner = new ProgressBar(ctx);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(
                ColorStateList.valueOf(Theme.GOLD)); // #F5B841
        spinner.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                Theme.dp(ctx, 48), Theme.dp(ctx, 48));
        slp.gravity = Gravity.CENTER_HORIZONTAL;
        addView(spinner, slp);

        message = Theme.text(ctx, "", 15, Theme.MUTED, false);
        message.setGravity(Gravity.CENTER);
        message.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        message.setIncludeFontPadding(true); // Cairo descenders
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Theme.dp(ctx, 12);
        addView(message, mlp);

        // Floating gold text, no background/frame/fill; Theme.pill
        // installs the scale-only focus effect and focusable+clickable.
        retry = Theme.pill(ctx, ctx.getString(R.string.player_retry), true);
        retry.setGravity(Gravity.CENTER);
        retry.setIncludeFontPadding(true);
        retry.setMinimumHeight(Theme.dp(ctx, 48));
        retry.setMinimumWidth(Theme.dp(ctx, 160));
        retry.setPadding(Theme.dp(ctx, 28), Theme.dp(ctx, 12),
                Theme.dp(ctx, 28), Theme.dp(ctx, 12));
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(v -> {
            Runnable a = retryAction;
            if (a != null) a.run();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        rlp.gravity = Gravity.CENTER_HORIZONTAL;
        rlp.topMargin = Theme.dp(ctx, 16);
        addView(retry, rlp);
    }

    /** LOADING: spinner + message, no Retry to land focus on. */
    public void showLoading(CharSequence text) {
        boolean wasHidden = getVisibility() != View.VISIBLE;
        message.setText(text == null ? "" : text);
        spinner.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
        setVisibility(View.VISIBLE);
        if (wasHidden) A11y.announce(this, message.getText());
    }

    /** ERROR: message + Retry. Spinner stops: never spin over an error. */
    public void showError(CharSequence text, Runnable onRetry,
                          boolean focusRetry) {
        showRetry(text, onRetry, focusRetry);
    }

    /** EMPTY: message + Retry (refresh may fill the screen). */
    public void showEmpty(CharSequence text, Runnable onRetry,
                          boolean focusRetry) {
        showRetry(text, null, onRetry, focusRetry);
    }

    /**
     * EMPTY/ERROR with a custom action label. Live's empty state used to offer
     * "Retry" = a full re-fetch of every source even when the real cause was a
     * category chip or a search word (docs/LIVE-UI-REPORT-AR.md P1-7): the
     * button burned the network and changed nothing. Pass the action the
     * situation actually needs ("Clear filter").
     */
    public void showEmpty(CharSequence text, CharSequence actionLabel,
                          Runnable onRetry, boolean focusRetry) {
        showRetry(text, actionLabel, onRetry, focusRetry);
    }

    private void showRetry(CharSequence text, Runnable onRetry, boolean focusRetry) {
        showRetry(text, null, onRetry, focusRetry);
    }

    private void showRetry(CharSequence text, CharSequence actionLabel,
                           Runnable onRetry, boolean focusRetry) {
        boolean wasHidden = getVisibility() != View.VISIBLE;
        message.setText(text == null ? "" : text);
        if (actionLabel != null && actionLabel.length() > 0) retry.setText(actionLabel);
        else retry.setText(getContext().getString(R.string.player_retry));
        retryAction = onRetry;
        spinner.setVisibility(View.GONE);
        retry.setVisibility(onRetry == null ? View.GONE : View.VISIBLE);
        setVisibility(View.VISIBLE);
        // Speak the state change once: a TalkBack user got silence when
        // the grid turned into "Connection failed" (a11y pass).
        if (wasHidden) A11y.announce(this, message.getText());
        if (focusRetry && onRetry != null) {
            // Post: the card may not be laid out yet on first show.
            retry.post(() -> {
                if (getVisibility() == View.VISIBLE
                        && retry.getVisibility() == View.VISIBLE) {
                    retry.requestFocus();
                }
            });
        }
    }

    public void hide() {
        spinner.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        retryAction = null;
        setVisibility(View.GONE);
    }

    public boolean isRetryVisible() {
        return getVisibility() == View.VISIBLE
                && retry.getVisibility() == View.VISIBLE;
    }

    /** Focus fallback target while ERROR/EMPTY is showing. */
    public View retryView() { return retry; }
}
