package dev.layali.tv;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Key-art plate that keeps a 2:3 poster ratio at any grid column width.
 * Used by movies, series and continue-watching cards so every tile has the
 * same cinematic proportions regardless of screen size.
 */
public final class PosterPlate extends FrameLayout {
    private final float heightRatio;

    public PosterPlate(Context c) { this(c, 1.5f); }

    /** @param heightRatio plate height / width (1.5 = 2:3 posters, 0.5625 = 16:9 continue-watching). */
    public PosterPlate(Context c, float heightRatio) {
        super(c);
        this.heightRatio = heightRatio;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = View.MeasureSpec.getSize(widthSpec);
        if (width <= 0) {
            super.onMeasure(widthSpec, heightSpec);
            return;
        }
        int height = Math.round(width * heightRatio);
        // Delegate to FrameLayout so children (artwork, badges) are actually measured.
        super.onMeasure(widthSpec,
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    }
}
