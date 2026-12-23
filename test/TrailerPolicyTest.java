package dev.layali.tv;

/**
 * TrailerPolicy: accept only real http(s) links, www hosts and YouTube ids;
 * never invent a trailer link from junk values.
 */
public final class TrailerPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        ok("".equals(TrailerPolicy.normalize(null)), "null = empty");
        ok("".equals(TrailerPolicy.normalize("   ")), "blank = empty");
        ok("".equals(TrailerPolicy.normalize("none")), "junk = empty");
        ok("".equals(TrailerPolicy.normalize("javascript:alert(1)")), "script link dropped");
        ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ".equals(
                TrailerPolicy.normalize("https://www.youtube.com/watch?v=dQw4w9WgXcQ")), "https link kept");
        ok("http://example.com/t.mp4".equals(
                TrailerPolicy.normalize(" http://example.com/t.mp4 ")), "http link kept, trimmed");
        ok("https://www.youtube.com/watch?v=abc".equals(
                TrailerPolicy.normalize("www.youtube.com/watch?v=abc")), "www host gets https");
        ok("https://youtu.be/dQw4w9WgXcQ".equals(
                TrailerPolicy.normalize("youtu.be/dQw4w9WgXcQ")), "youtu.be gets https");
        ok("https://www.youtube.com/watch?v=dQw4w9WgXcQ".equals(
                TrailerPolicy.normalize("dQw4w9WgXcQ")), "bare YouTube id becomes watch link");

        ok(TrailerPolicy.isYoutubeId("dQw4w9WgXcQ"), "11 char id accepted");
        ok(!TrailerPolicy.isYoutubeId("short"), "short id rejected");
        ok(!TrailerPolicy.isYoutubeId("dQw4w9WgXcQ!"), "bad character rejected");
        ok(!TrailerPolicy.isYoutubeId(null), "null id rejected");

        ok("dQw4w9WgXcQ".equals(TrailerPolicy.youtubeId(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s")), "watch id parsed");
        ok("dQw4w9WgXcQ".equals(TrailerPolicy.youtubeId(
                "https://youtu.be/dQw4w9WgXcQ?si=abc")), "youtu.be id parsed");
        ok("dQw4w9WgXcQ".equals(TrailerPolicy.youtubeId(
                "https://www.youtube.com/embed/dQw4w9WgXcQ")), "embed id parsed");
        ok("dQw4w9WgXcQ".equals(TrailerPolicy.youtubeId(
                "https://www.youtube.com/shorts/dQw4w9WgXcQ")), "shorts id parsed");
        ok("".equals(TrailerPolicy.youtubeId("https://example.com/video")), "other host has no YouTube id");
        ok("".equals(TrailerPolicy.youtubeId("https://www.youtube.com/watch?v=bad")), "invalid id yields empty");

        ok(!TrailerPolicy.enabled(0), "default 0 = provider trailers off");
        ok(TrailerPolicy.enabled(1), "1 = provider trailers on");
        ok(!TrailerPolicy.enabled(2), "unknown value stays off");
        ok(!TrailerPolicy.enabled(-1), "negative value stays off");

        System.out.println("TrailerPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
