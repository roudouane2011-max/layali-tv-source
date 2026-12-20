package dev.layali.tv;

/**
 * Remote media-key policy (N4, 2026-12-20).
 *
 * On a TV remote the Play button sits next to the arrows, and outside the
 * player nothing used to happen at all — the viewer concluded the remote
 * (or the app) was dead. The rule encoded here is deliberately narrow:
 *
 *   PLAY / PLAY_PAUSE  -> activate the focused card (same as OK)
 *   PAUSE / STOP       -> do nothing; the platform and the player own them
 *   NEXT / PREVIOUS    -> do nothing (channel zapping lives in the player)
 *   FF / REWIND        -> do nothing (seeking lives in the player)
 *
 * Why not "resume last watched": PlayerActivity is opened with a
 * screen-specific list position ("pos" extra), so a base-activity
 * shortcut would have to guess the list — and guessing wrong opens the
 * wrong channel. Activating the focused card is always the user's
 * intent, and it works on every screen that has focusable content.
 *
 * Key codes are mirrored as constants so this class stays pure and
 * testable without android.view.KeyEvent.
 */
public final class MediaKeysPolicy {

    public static final int KEY_MEDIA_PLAY_PAUSE = 85;
    public static final int KEY_MEDIA_STOP = 86;
    public static final int KEY_MEDIA_NEXT = 87;
    public static final int KEY_MEDIA_PREVIOUS = 88;
    public static final int KEY_MEDIA_REWIND = 89;
    public static final int KEY_MEDIA_FAST_FORWARD = 90;
    public static final int KEY_MEDIA_PLAY = 126;
    public static final int KEY_MEDIA_PAUSE = 127;

    /** What the screen should do with the key. */
    public static final int NONE = 0;
    public static final int CLICK_FOCUSED = 1;

    private MediaKeysPolicy() {}

    /** True for any key this policy has an opinion about. */
    public static boolean isMediaKey(int keyCode) {
        switch (keyCode) {
            case KEY_MEDIA_PLAY_PAUSE:
            case KEY_MEDIA_STOP:
            case KEY_MEDIA_NEXT:
            case KEY_MEDIA_PREVIOUS:
            case KEY_MEDIA_REWIND:
            case KEY_MEDIA_FAST_FORWARD:
            case KEY_MEDIA_PLAY:
            case KEY_MEDIA_PAUSE:
                return true;
            default:
                return false;
        }
    }

    /**
     * Action for a key.
     *
     * @param keyCode         raw key code
     * @param playerInFront   true inside the player (whose own keys win)
     * @param focusClickable  true when the focused view accepts a click
     */
    public static int action(int keyCode, boolean playerInFront, boolean focusClickable) {
        if (playerInFront) return NONE;            // the player owns its keys
        if (!focusClickable) return NONE;          // never swallow a key with no target
        switch (keyCode) {
            case KEY_MEDIA_PLAY:
            case KEY_MEDIA_PLAY_PAUSE:
                return CLICK_FOCUSED;
            default:
                return NONE;
        }
    }

    /** True when the key should be consumed even if nothing was clicked. */
    public static boolean consumeWhenHandled(int action) {
        return action == CLICK_FOCUSED;
    }
}
