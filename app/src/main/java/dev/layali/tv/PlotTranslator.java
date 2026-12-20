package dev.layali.tv;

import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.util.Locale;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/** On-device plot localization (EN <-> AR) via ML Kit; the original text is always the fallback. */
public final class PlotTranslator {
    public interface Callback {
        void onText(String text);
    }

    private PlotTranslator() {}

    /** Calls back with the plot in the app language (or the original when already there / on any failure). */
    public static void translateIfNeeded(String plot, Callback cb) {
        if (plot == null || plot.trim().isEmpty()) {
            if (cb != null) cb.onText(plot == null ? "" : plot);
            return;
        }
        try {
            // The decision lives in PlotPolicy (pure, unit-tested without
            // ML Kit); this class only talks to the SDK.
            String target = PlotPolicy.targetLanguage(
                    Locale.getDefault().getLanguage());
            String from = PlotPolicy.translateFrom(
                    Locale.getDefault().getLanguage(), plot);
            if (from.isEmpty()) {
                if (cb != null) cb.onText(plot);
                return;
            }
            String source = PlotPolicy.AR.equals(from)
                    ? TranslateLanguage.ARABIC : TranslateLanguage.ENGLISH;
            TranslatorOptions options = new TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(PlotPolicy.AR.equals(target)
                            ? TranslateLanguage.ARABIC : TranslateLanguage.ENGLISH)
                    .build();
            final Translator client = Translation.getClient(options);
            // ML Kit translate() fails until the model is downloaded;
            // download first, and on any failure keep the original
            // plot honestly instead of pretending it translated.
            client.downloadModelIfNeeded(new DownloadConditions.Builder().build())
                    .addOnSuccessListener(unused -> doTranslate(client, plot, cb))
                    .addOnFailureListener(e -> {
                        client.close();
                        Guard.count("translate.model_fail");
                        Guard.log(Level.WARN, "translate",
                                "model download failed: "
                                        + e.getClass().getSimpleName());
                        if (cb != null) cb.onText(plot);
                    });
        } catch (Throwable t) {
            if (cb != null) cb.onText(plot);
        }
    }

    private static void doTranslate(final Translator client,
                                    final String plot, final Callback cb) {
        try {
            client.translate(plot)
                    .addOnSuccessListener(translated -> {
                        client.close();
                        Guard.count("translate.ok");
                        Guard.log(Level.INFO, "translate", "plot translated");
                        if (cb != null) cb.onText(translated);
                    })
                    .addOnFailureListener(e -> {
                        client.close();
                        Guard.count("translate.fail");
                        Guard.log(Level.WARN, "translate", "plot translation failed: "
                                + e.getClass().getSimpleName());
                        if (cb != null) cb.onText(plot);
                    });
        } catch (Throwable t) {
            if (cb != null) cb.onText(plot);
        }
    }

}
