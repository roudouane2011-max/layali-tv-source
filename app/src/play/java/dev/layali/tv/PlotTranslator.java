package dev.layali.tv;

/** Play build: no ML Kit native library (16KB page-size rule);
 *  plot text is shown as provided by the user's source. */
public final class PlotTranslator {
    public interface Callback { void onText(String text); }
    private PlotTranslator() {}
    public static void translateIfNeeded(String plot, Callback cb) {
        if (cb != null) cb.onText(plot == null ? "" : plot);
    }
}
