package dev.layali.tv;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Disk persistence for the instant-reopen Hero (v1.59): the last
 * proven featured set in filesDir/hero_snapshot.json (atomic write,
 * metadata only, no stream URL) plus the shown backdrop's bytes
 * pinned at filesDir/hero/backdrop.img so the first frame after the
 * splash is the scene itself, not purple waiting on the network.
 */
public final class HeroSnapshotStore {
    private HeroSnapshotStore() {}

    private static File snapshotFile(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "hero_snapshot.json");
    }

    public static File backdropFile(Context c) {
        File dir = new File(c.getApplicationContext().getFilesDir(), "hero");
        return new File(dir, "backdrop.img");
    }

    public static String langOf(Context c) {
        return UiAdaptive.isRtl(c) ? "ar" : "en";
    }

    /** Load + context-validate; null when absent/corrupt/stale-context. */
    public static HeroSnapshotPolicy.Snapshot load(Context c) {
        try {
            File f = snapshotFile(c);
            if (!f.isFile() || f.length() == 0 || f.length() > 512 * 1024) return null;
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                    off += n;
            }
            HeroSnapshotPolicy.Snapshot s =
                    HeroSnapshotPolicy.decode(new String(buf, StandardCharsets.UTF_8));
            if (!HeroSnapshotPolicy.contextValid(s, langOf(c), StoreProfiles.currentProfileId()))
                return null;
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Atomic save (tmp + rename); pins the shown item's backdrop bytes. */
    public static void save(Context c, List<Channel> proven, int index) {
        if (c == null || proven == null || proven.isEmpty()) return;
        try {
            boolean ar = UiAdaptive.isRtl(c);
            HeroSnapshotPolicy.Snapshot s = new HeroSnapshotPolicy.Snapshot();
            s.lang = langOf(c);
            s.profileId = StoreProfiles.currentProfileId();
            s.savedAt = System.currentTimeMillis();
            for (Channel ch : proven) {
                if (s.items.size() >= HeroSnapshotPolicy.MAX_ITEMS) break;
                TmdbClient.Meta m = TmdbClient.cached(ch, ar);
                if (!m.found || m.backdrop.isEmpty()) continue;
                if (!HeroPolicy.featuredGate(ch.kind(),
                        TmdbPolicy.cleanTitle(ch.name), m.backdrop)) continue;
                HeroSnapshotPolicy.Item it = new HeroSnapshotPolicy.Item();
                it.key = ch.key();
                it.name = ch.name;
                it.group = ch.group;
                it.kind = ch.kind();
                it.logo = ch.logo;
                it.title = m.title;
                it.overview = m.overview;
                it.backdrop = m.backdrop;
                it.poster = m.poster;
                it.rating = m.rating;
                it.year = m.year;
                s.items.add(it);
            }
            if (s.items.isEmpty()) return;
            s.index = Math.max(0, Math.min(index, s.items.size() - 1));
            String json = HeroSnapshotPolicy.encode(s);
            File f = snapshotFile(c);
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                try { tmp.delete(); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
                return;
            }
            // Pin the shown backdrop's bytes outside the evictable cache.
            ImageLoader.pinBackdrop(c, s.items.get(s.index).backdrop, backdropFile(c));
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Splash-time warm: decode the pinned backdrop into memory so the
     *  Home first frame draws the scene with zero delay.
     *
     *  Runs OFF the UI thread: this used to read + parse the snapshot
     *  file synchronously from EntryActivity.onCreate (a StrictMode
     *  disk-read on every TV launch). The splash is 3 s, so the work
     *  still finishes long before Home needs it. */
    public static void warm(final Context c) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    HeroSnapshotPolicy.Snapshot s = load(app);
                    if (s == null) return;
                    File pinned = backdropFile(app);
                    String url = s.items.get(s.index).backdrop;
                    if (pinned.isFile() && pinned.length() > 0)
                        ImageLoader.warmPinnedBackdrop(app, pinned, url, 1280, 720);
                    else
                        ImageLoader.prefetchBackdrop(app, url, 1280, 720);
                } catch (Throwable ignored) { /* best-effort: failure keeps current state */ }
            }
        }, "layali-hero-warm").start();
    }

    /** Snapshot channels carry NO stream URL: resolve by key before play. */
    public static List<Channel> channelsOf(HeroSnapshotPolicy.Snapshot s) {
        List<Channel> out = new ArrayList<>();
        if (s == null) return out;
        for (HeroSnapshotPolicy.Item it : s.items)
            out.add(new Channel(it.name, "", it.group, it.logo));
        return out;
    }

    public static TmdbClient.Meta metaOf(HeroSnapshotPolicy.Item it) {
        return new TmdbClient.Meta(it.title, it.overview, it.backdrop,
                it.poster, it.rating, it.year, true);
    }
}
