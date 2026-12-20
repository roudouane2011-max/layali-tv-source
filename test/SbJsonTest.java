package dev.layali.tv;

/**
 * SbJson: the hand-written JSON helpers the auth/pairing paths rely on
 * (full payload parsing uses org.json in the Android glue, so this is
 * the only JVM-testable JSON layer).
 *
 * Covers escaping/unescaping round trips, nested object extraction,
 * numbers, missing keys, and two behaviours that are easy to break by
 * accident: unicode escapes and control characters.
 *
 * KNOWN LIMITATION (asserted below, not fixed here): valueStart() finds
 * the FIRST occurrence of "key" anywhere in the body, including inside a
 * nested object or inside another string value. Supabase auth bodies put
 * "user":{...} after the top-level fields, so today it is harmless there,
 * but a body shaped {"user":{"id":"a"},"id":"b"} returns "a". Callers
 * that need a top-level field must pass the already-extracted object.
 */
public final class SbJsonTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    public static void main(String[] args) {
        // ---- esc: the five JSON specials + control characters
        eq(SbJson.esc("plain"), "plain", "esc plain");
        eq(SbJson.esc("say \"hi\""), "say \\\"hi\\\"", "esc quote");
        eq(SbJson.esc("a\\b"), "a\\\\b", "esc backslash");
        eq(SbJson.esc("l1\nl2"), "l1\\nl2", "esc newline");
        eq(SbJson.esc("c\r\tx"), "c\\r\\tx", "esc cr tab");
        eq(SbJson.esc("\u0001"), "\\u0001", "esc control char");
        eq(SbJson.esc(null), "", "esc null");
        eq(SbJson.esc("ليالي"), "ليالي", "esc arabic untouched");
        eq(SbJson.esc("ض\\\"\n"), "ض\\\\\\\"\\n", "esc arabic + specials");

        // ---- str: plain, nested, escapes, unicode, absent
        String auth = "{\"access_token\":\"tok\",\"refresh_token\":\"ref\","
                + "\"user\":{\"id\":\"uid-1\",\"email\":\"a@b.c\"},"
                + "\"expires_in\":3600}";
        eq(SbJson.str(auth, "access_token"), "tok", "str top level");
        eq(SbJson.str(auth, "refresh_token"), "ref", "str second");
        eq(SbJson.str(auth, "email"), "a@b.c", "str nested field");
        eq(SbJson.str(auth, "missing"), "", "str absent");
        eq(SbJson.str(auth, ""), "", "str empty key");
        eq(SbJson.str(null, "id"), "", "str null body");
        eq(SbJson.str("{}", "id"), "", "str empty object");

        eq(SbJson.str("{\"v\":\"a\\\"b\"}", "v"), "a\"b", "str escaped quote");
        eq(SbJson.str("{\"v\":\"a\\\\b\"}", "v"), "a\\b", "str escaped backslash");
        eq(SbJson.str("{\"v\":\"line\\nnext\"}", "v"), "line\nnext", "str newline escape");
        eq(SbJson.str("{\"v\":\"tab\\tx\"}", "v"), "tab\tx", "str tab escape");
        eq(SbJson.str("{\"v\":\"\\u0644\\u064a\"}", "v"), "لي", "str unicode escapes");
        eq(SbJson.str("{\"v\":\"sl/ash\"}", "v"), "sl/ash", "str forward slash");
        eq(SbJson.str("{\"v\" : \"spaced\"}", "v"), "spaced", "str spaces around colon");
        eq(SbJson.str("{\"v\":\"has:colon\"}", "v"), "has:colon", "str value with colon");
        eq(SbJson.str("{\"v\":\"has}brace\"}", "v"), "has}brace", "str value with brace");
        // Non-string values must not be returned as strings.
        eq(SbJson.str("{\"v\":12}", "v"), "", "str on number is empty");
        eq(SbJson.str("{\"v\":null}", "v"), "", "str on null is empty");
        eq(SbJson.str("{\"v\":true}", "v"), "", "str on boolean is empty");

        // ---- num
        eq(SbJson.num(auth, "expires_in", 0), 3600L, "num plain");
        eq(SbJson.num("{\"n\":-42}", "n", 0), -42L, "num negative");
        eq(SbJson.num("{\"n\":0}", "n", 7), 0L, "num zero beats default");
        eq(SbJson.num("{\"n\":\"12\"}", "n", 5), 5L, "num on string -> default");
        eq(SbJson.num("{\"n\":12", "n", 5), 12L, "num truncated body");
        eq(SbJson.num("{}", "n", 9), 9L, "num absent -> default");
        eq(SbJson.num(null, "n", 3), 3L, "num null body -> default");

        // ---- obj: nested raw object, balanced braces, braces in strings
        eq(SbJson.obj(auth, "user"),
                "{\"id\":\"uid-1\",\"email\":\"a@b.c\"}", "obj nested");
        eq(SbJson.obj("{\"o\":{\"i\":{\"x\":1}}}", "o"),
                "{\"i\":{\"x\":1}}", "obj inner object");
        eq(SbJson.obj("{\"o\":{\"s\":\"}\"}}", "o"), "{\"s\":\"}\"}", "obj brace in string");
        eq(SbJson.obj(auth, "access_token"), "", "obj on string is empty");
        eq(SbJson.obj(auth, "missing"), "", "obj absent");
        // Inner object closed, outer brace missing: the inner one is still
        // well-formed, so it is returned (only a truncated INNER object is
        // an error — callers always pass a complete response body).
        eq(SbJson.obj("{\"o\":{\"a\":1}", "o"), "{\"a\":1}", "obj inner complete");
        eq(SbJson.obj("{\"o\":{\"a\":1", "o"), "", "obj truncated -> empty");

        // ---- documented limitation: nested key wins over top-level
        String tricky = "{\"user\":{\"id\":\"nested\"},\"id\":\"top\"}";
        eq(SbJson.str(tricky, "id"), "nested", "LIMITATION nested key found first");
        eq(SbJson.str(SbJson.obj(tricky, "user"), "id"), "nested",
                "LIMITATION workaround: pass the nested object");

        // ---- round trip: escape then read back
        String[] samples = {"plain", "a\"b", "a\\b", "line\nbreak", "tab\there",
                "ليالي TV", "/slash/ & colon: brace} ", "\u0007bell"};
        for (String s : samples) {
            String body = "{\"v\":\"" + SbJson.esc(s) + "\"}";
            eq(SbJson.str(body, "v"), s, "round trip " + s.length() + " chars");
        }

        System.out.println("SbJsonTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
