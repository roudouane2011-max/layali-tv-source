package org.json;

/**
 * TEST SUPPORT ONLY — a minimal stand-in for Android's org.json.
 *
 * Why it exists: StalkerClient, StremioClient and OpenSubsClient parse
 * JSON with org.json, which ships inside the Android framework and is not
 * on a plain JDK classpath. That made ~450 lines of real, shipping code
 * invisible to the JVM test gate: it was never even compiled there, so a
 * typo or a renamed field could only be found on a device.
 *
 * This shim implements the subset those classes use, with the SAME
 * checked-exception shape (JSONException extends Exception) and the same
 * lenient accessor semantics as org.json (optString returns "" for a
 * missing key, optInt returns the default, arrays return null when the
 * key holds something else). It lives under test/support and is never
 * compiled into the app.
 *
 * It is NOT a full JSON implementation: no JSONTokener, no bean mapping,
 * no number formatting guarantees. Keep it that way — if a test needs
 * more, the right fix is to extract a pure parser, not to grow this file.
 */
public class JSONException extends Exception {
    private static final long serialVersionUID = 1L;

    public JSONException(String message) {
        super(message);
    }

    public JSONException(String message, Throwable cause) {
        super(message, cause);
    }
}
