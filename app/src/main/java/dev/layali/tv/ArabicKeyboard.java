package dev.layali.tv;

/**
 * Arabic on-screen keyboard layout for TV search (point 3), 7 columns as
 * approved in Siro. Pure Java: layout + text editing rules.
 */
public final class ArabicKeyboard {
    private ArabicKeyboard() {}

    public static final int COLS = 7;
    public static final String BACKSPACE = "\u232b";
    public static final String SPACE = "\u2423";
    public static final String CLEAR = "\u2715";

    /** 28 letters + digits row + controls; row-major, COLS per row. */
    public static final String[] KEYS = {
        "\u0627", "\u0628", "\u062a", "\u062b", "\u062c", "\u062d", "\u062e",
        "\u062f", "\u0630", "\u0631", "\u0632", "\u0633", "\u0634", "\u0635",
        "\u0636", "\u0637", "\u0638", "\u0639", "\u063a", "\u0641", "\u0642",
        "\u0643", "\u0644", "\u0645", "\u0646", "\u0647", "\u0648", "\u064a",
        "\u0629", "\u0649", "\u0626", "\u0624", "\u0625", "\u0622", "\u0623",
        "1", "2", "3", "4", "5", "6", "7",
        "8", "9", "0", SPACE, BACKSPACE, CLEAR, "\u0644\u0627",
    };

    public static int rows() {
        return (KEYS.length + COLS - 1) / COLS;
    }

    /** Apply one key press to the current query text. */
    public static String apply(String current, String key) {
        String cur = current == null ? "" : current;
        if (key == null) return cur;
        if (BACKSPACE.equals(key)) {
            return cur.isEmpty() ? cur : cur.substring(0, cur.length() - 1);
        }
        if (CLEAR.equals(key)) return "";
        if (SPACE.equals(key)) return cur.endsWith(" ") || cur.isEmpty() ? cur : cur + " ";
        return cur + key;
    }
}
