package dev.layali.tv;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Per-profile channel/category lock rules. */
public final class ProfileLockPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        Channel c = new Channel("One", "http://x/1", "News", "");
        Set<String> keys = new HashSet<>(Arrays.asList(c.key()));
        Set<String> groups = new HashSet<>(Arrays.asList("Sport"));

        ok(ProfileLockPolicy.locked(keys, groups, c.key(), "News"), "locked channel key");
        ok(ProfileLockPolicy.locked(keys, groups, "other\u0001News", "Sport"), "locked category");
        ok(!ProfileLockPolicy.locked(keys, groups, "other\u0001Kids", "Kids"), "other channel open");
        ok(!ProfileLockPolicy.locked(null, null, c.key(), "News"), "null sets = nothing locked");
        ok(!ProfileLockPolicy.locked(new HashSet<String>(), new HashSet<String>(),
                c.key(), "News"), "empty sets = nothing locked");

        ok(ProfileLockPolicy.hasAny(keys, null), "channel lock counts");
        ok(ProfileLockPolicy.hasAny(null, groups), "category lock counts");
        ok(!ProfileLockPolicy.hasAny(null, new HashSet<String>()), "no locks");

        Set<String> t = ProfileLockPolicy.toggle(null, "News");
        ok(t.contains("News"), "toggle adds");
        Set<String> off = ProfileLockPolicy.toggle(t, "News");
        ok(!off.contains("News") && t.contains("News"), "toggle removes from a copy");
        ok(ProfileLockPolicy.toggle(t, "").equals(t), "empty value ignored");
        ok(ProfileLockPolicy.add(null, "Kids").contains("Kids"), "add keeps value");
        ok(ProfileLockPolicy.add(t, null).equals(t), "null value ignored");

        System.out.println("ProfileLockPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
