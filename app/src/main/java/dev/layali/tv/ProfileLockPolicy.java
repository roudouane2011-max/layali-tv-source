package dev.layali.tv;

import java.util.HashSet;
import java.util.Set;

/**
 * Per-profile PIN lock rules for channels and categories (pure, tested).
 * A channel is locked when its own key or its group is in the profile's
 * lock sets; the player asks for the profile PIN before it plays a
 * locked channel. Empty sets mean "nothing locked".
 */
public final class ProfileLockPolicy {

    private ProfileLockPolicy() {}

    public static boolean locked(Set<String> channelKeys, Set<String> groups,
                                 String channelKey, String group) {
        if (channelKey != null && channelKeys != null
                && channelKeys.contains(channelKey)) return true;
        return group != null && !group.isEmpty() && groups != null
                && groups.contains(group);
    }

    public static boolean hasAny(Set<String> channelKeys, Set<String> groups) {
        return (channelKeys != null && !channelKeys.isEmpty())
                || (groups != null && !groups.isEmpty());
    }

    /** New set with value added when absent, removed when present. */
    public static Set<String> toggle(Set<String> set, String value) {
        Set<String> out = new HashSet<>();
        if (set != null) out.addAll(set);
        if (value == null || value.isEmpty()) return out;
        if (!out.remove(value)) out.add(value);
        return out;
    }

    /** New set with value added (never toggled). */
    public static Set<String> add(Set<String> set, String value) {
        Set<String> out = new HashSet<>();
        if (set != null) out.addAll(set);
        if (value != null && !value.isEmpty()) out.add(value);
        return out;
    }
}
