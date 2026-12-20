package dev.layali.tv;

/**
 * MediaKeysPolicy (N4): what a TV remote's Play button does outside the
 * player. The rules are narrow on purpose — a swallowed key that does
 * nothing is exactly what makes a remote feel dead.
 */
public final class MediaKeysPolicyTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        final int PLAY = MediaKeysPolicy.KEY_MEDIA_PLAY;
        final int PLAY_PAUSE = MediaKeysPolicy.KEY_MEDIA_PLAY_PAUSE;
        final int PAUSE = MediaKeysPolicy.KEY_MEDIA_PAUSE;
        final int STOP = MediaKeysPolicy.KEY_MEDIA_STOP;
        final int NEXT = MediaKeysPolicy.KEY_MEDIA_NEXT;
        final int PREV = MediaKeysPolicy.KEY_MEDIA_PREVIOUS;
        final int FF = MediaKeysPolicy.KEY_MEDIA_FAST_FORWARD;
        final int RW = MediaKeysPolicy.KEY_MEDIA_REWIND;

        // ---- every media key is recognised, nothing else is
        ok(MediaKeysPolicy.isMediaKey(PLAY), "play is media");
        ok(MediaKeysPolicy.isMediaKey(PLAY_PAUSE), "play/pause is media");
        ok(MediaKeysPolicy.isMediaKey(PAUSE), "pause is media");
        ok(MediaKeysPolicy.isMediaKey(STOP), "stop is media");
        ok(MediaKeysPolicy.isMediaKey(NEXT), "next is media");
        ok(MediaKeysPolicy.isMediaKey(PREV), "prev is media");
        ok(MediaKeysPolicy.isMediaKey(FF), "ff is media");
        ok(MediaKeysPolicy.isMediaKey(RW), "rw is media");
        eq(MediaKeysPolicy.isMediaKey(23), false, "dpad centre is not media");
        eq(MediaKeysPolicy.isMediaKey(4), false, "back is not media");
        eq(MediaKeysPolicy.isMediaKey(0), false, "unknown key");

        // ---- browsing screens: Play activates the focused card
        eq(MediaKeysPolicy.action(PLAY, false, true), MediaKeysPolicy.CLICK_FOCUSED,
                "play clicks focus");
        eq(MediaKeysPolicy.action(PLAY_PAUSE, false, true), MediaKeysPolicy.CLICK_FOCUSED,
                "play/pause clicks focus");

        // ---- keys the platform/player own must NOT be taken away
        eq(MediaKeysPolicy.action(PAUSE, false, true), MediaKeysPolicy.NONE, "pause is not stolen");
        eq(MediaKeysPolicy.action(STOP, false, true), MediaKeysPolicy.NONE, "stop is not stolen");
        eq(MediaKeysPolicy.action(NEXT, false, true), MediaKeysPolicy.NONE, "next is not stolen");
        eq(MediaKeysPolicy.action(PREV, false, true), MediaKeysPolicy.NONE, "prev is not stolen");
        eq(MediaKeysPolicy.action(FF, false, true), MediaKeysPolicy.NONE, "ff is not stolen");
        eq(MediaKeysPolicy.action(RW, false, true), MediaKeysPolicy.NONE, "rw is not stolen");

        // ---- no target: never consume (a dead key is worse than a system one)
        eq(MediaKeysPolicy.action(PLAY, false, false), MediaKeysPolicy.NONE,
                "play without focus target");
        eq(MediaKeysPolicy.action(PLAY_PAUSE, false, false), MediaKeysPolicy.NONE,
                "play/pause without focus target");

        // ---- inside the player the screen keeps every media key
        eq(MediaKeysPolicy.action(PLAY, true, true), MediaKeysPolicy.NONE, "player owns play");
        eq(MediaKeysPolicy.action(PLAY_PAUSE, true, true), MediaKeysPolicy.NONE,
                "player owns play/pause");
        eq(MediaKeysPolicy.action(STOP, true, true), MediaKeysPolicy.NONE, "player owns stop");

        // ---- consumption helper agrees with the action
        ok(MediaKeysPolicy.consumeWhenHandled(MediaKeysPolicy.CLICK_FOCUSED), "click consumes");
        eq(MediaKeysPolicy.consumeWhenHandled(MediaKeysPolicy.NONE), false, "none does not");

        System.out.println("MediaKeysPolicyTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
