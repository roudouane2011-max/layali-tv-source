package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Cinematic hero carousel for Home.
 * Auto-advances every eight seconds, exposes dots (all screens); no arrow
 * buttons (owner order) — remote Left/Right and auto-rotate switch items.
 * Owner v1.145: on TV it keeps rotating suggestions + match even while
 * focus sits on the hero (equivalent action focus is restored after a
 * slide change); the phone still holds while focused/touched.
 */
public final class HeroCarousel extends FrameLayout {
    public interface ActionListener {
        void onPlay(Channel c);
        void onDetails(Channel c);
    }

    /** Top-match slide actions (v1.60). */
    public interface MatchListener {
        void onWatch(Channel c);
        /** Toggle reminder; returns the new state. */
        boolean onRemind(MatchPolicy.Fixture f, Channel best);
        boolean reminderSet(MatchPolicy.Fixture f);
        void onDetails(MatchPolicy.Fixture f,
                       java.util.List<Channel> channels);
    }

    private MatchPolicy.Fixture matchFixture;
    private java.util.List<Channel> matchChannels = new ArrayList<>();
    private MatchListener matchListener;
    private int lastMatchState = -1;
    private final Runnable countdownTick = new Runnable() {
        @Override public void run() {
            if (!attached || focusOverride!=null || !isMatchIndex(index)) return;
            int st = MatchPolicy.stateOf(matchFixture,
                    System.currentTimeMillis());
            if (st != lastMatchState) {
                lastMatchState = st;
                if (st != MatchPolicy.STATE_FINISHED) renderMatch();
            } else {
                hero.updateMatchMeta(matchMetaLine());
            }
            // Match finished while showing: drop the slide honestly.
            if (MatchPolicy.stateOf(matchFixture, System.currentTimeMillis())
                    == MatchPolicy.STATE_FINISHED) {
                setMatchSlide(null, null, matchListener);
                return;
            }
            h.postDelayed(this, 1000L);
        }
    };

    private int slideCount() {
        return items.size() + (matchFixture != null ? 1 : 0);
    }

    private boolean isMatchIndex(int i) {
        return matchFixture != null && i == 0;
    }

    public boolean isMatchShowing() { return isMatchIndex(index); }
    /** Focus save/restore delegates (Home return-from-player). */
    public int focusedActionIndex() { return hero.focusedAction(); }
    public int focusedChipIndex() { return hero.focusedChip(); }
    public boolean focusActionIndex(int i) { return hero.focusAction(i); }
    public boolean focusChipIndex(int i) { return hero.focusChip(i); }
    public boolean hasMatchSlide() { return matchFixture != null; }
    public boolean isChipFocused() { return hero.focusedChip() >= 0; }

    /**
     * Insert/replace/remove the top-match slide at position 0. It
     * rotates with the featured movies via the same dots; with no
     * featured items it stands alone (never an empty purple Hero).
     */
    public void setMatchSlide(MatchPolicy.Fixture fixture,
                              java.util.List<Channel> channels,
                              MatchListener listener) {
        matchListener = listener;
        String before = matchFixture == null ? "" : matchFixture.id()
                + "|" + matchChannels.size() + "|"
                + (matchChannels.isEmpty() ? "" : matchChannels.get(0).key());
        matchFixture = fixture;
        matchChannels = channels == null ? new ArrayList<>() : channels;
        String after = matchFixture == null ? "" : matchFixture.id()
                + "|" + matchChannels.size() + "|"
                + (matchChannels.isEmpty() ? "" : matchChannels.get(0).key());
        if (before.equals(after) && fixture != null) {
            if (isMatchIndex(index)) renderMatch();
            return;
        }
        buildDots();
        dots.setVisibility(slideCount() > 1 && !sceneOnlyFlag
                ? View.VISIBLE : View.GONE);
        if (slideCount() == 0) {
            h.removeCallbacks(countdownTick);
            return;
        }
        if (index >= slideCount()) index = slideCount() - 1;
        // A newly arrived top match takes the stage; a removed one
        // hands back to the featured rotation.
        show(fixture != null ? 0 : Math.min(index, slideCount() - 1), false);
    }

    private static final long AUTO_MS = HeroPolicy.AUTO_MS; // ~8s; TV rotates even focused
    private final boolean tv;
    private final CinematicHeroView hero;
    private final LinearLayout dots;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Channel> items = new ArrayList<>();
    private final List<View> dotViews = new ArrayList<>();
    private ActionListener actions;
    private int index;
    private boolean paused;
    private boolean rotationPaused; // rows scrolled over the scene
    private boolean sceneOnlyFlag;
    private boolean attached;
    /** Snapshot metadata overrides by channel key (instant reopen:
     *  the scene renders before TMDB/catalogue resolve). */
    private final java.util.Map<String, TmdbClient.Meta> metaOverrides =
            new java.util.HashMap<>();
    private String pinnedBackdropPath = "";
    private String pinnedKey = "";
    private String signature = "\u0000";
    private Channel focusOverride; // focus-aware Hero (owner 2026-12-17)
    private String focusExtra = ""; // CW remaining/progress in meta
    public boolean hasFocusOverride(){return focusOverride!=null;}
    public void showFocused(Channel c, ActionListener l) {
        showFocused(c, l, "");
    }
    public void showFocused(Channel c, ActionListener l, String extra) {
        if (c == null) return;
        actions = l;
        focusExtra = extra == null ? "" : extra;
        // Same title, fresher object (snapshot -> resolved): adopt it
        // and rebind, so Watch/details listeners never capture the
        // stale snapshot channel with no stream URL.
        boolean same = focusOverride != null
                && focusOverride.key().equals(c.key());
        focusOverride = c;
        hero.setFocusMode(true);
        h.removeCallbacks(tick);
        h.removeCallbacks(countdownTick);
        dots.setVisibility(View.GONE);
        hero.setSceneOnly(false);
        // A focused card always sits in the row zone below: details
        // lift above it regardless of scroll state at focus time.
        hero.setRowsOverZone(true);
        TmdbClient.Meta ov = metaOverrides.get(c.key());
        render(c, ov != null ? ov
                : TmdbClient.cached(c, UiAdaptive.isRtl(getContext())));
        if (same) return; // enrichment already in flight for this key
        TmdbClient.init(getContext());
        final String key = c.key();
        TmdbClient.enrich(c, UiAdaptive.isRtl(getContext()), meta -> {
            // Identity by key, not ==: the focused object may have
            // been swapped for a fresher instance meanwhile.
            if (meta.found && focusOverride != null
                    && key.equals(focusOverride.key()))
                render(focusOverride, meta);
        });
    }

    /** After a silent item swap, rebind the visible slide so its
     *  listeners capture the fresh objects (snapshot channels had no
     *  stream URL; the resolved ones do). Focus is not moved. */
    private void rebindCurrentSilent() {
        if (focusOverride != null) {
            for (Channel c : items)
                if (c.key().equals(focusOverride.key())) {
                    focusOverride = c;
                    break;
                }
            TmdbClient.Meta ov = metaOverrides.get(focusOverride.key());
            render(focusOverride, ov != null ? ov : TmdbClient.cached(
                    focusOverride, UiAdaptive.isRtl(getContext())));
            return;
        }
        if (slideCount() == 0) return;
        if (isMatchIndex(index)) { renderMatch(); return; }
        int cur = index - (matchFixture != null ? 1 : 0);
        if (cur < 0 || cur >= items.size()) return;
        Channel c = items.get(cur);
        TmdbClient.Meta ov = metaOverrides.get(c.key());
        render(c, ov != null ? ov
                : TmdbClient.cached(c, UiAdaptive.isRtl(getContext())));
    }
    public void clearFocused(){ if(focusOverride==null)return; focusOverride=null; focusExtra=""; hero.setFocusMode(false); hero.setRowsOverZone(false); if(slideCount()>0) show(matchFixture!=null?0:Math.min(index,slideCount()-1),false); }


    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!attached || paused || rotationPaused || slideCount() < 2) return;
            // Phone only: a focused hero means the viewer is reading
            // it, hold the card. TV (owner v1.145) rotates anyway.
            if (!tv && hasFocus()) {
                h.postDelayed(this, AUTO_MS);
                return;
            }
            show((index + 1) % slideCount(), false);
        }
    };

    public HeroCarousel(Context c, boolean isTv) {
        super(c);
        tv = isTv;
        hero = new CinematicHeroView(c, isTv);
        addView(hero, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dots = new LinearLayout(c);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        dots.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
        // No container behind the dots: the indicators float on the artwork itself.
        dots.setBackground(null);
        dots.setVisibility(View.GONE);

        // Dots bottom-start float on the artwork; no circular arrow buttons
        // (owner order) — remote Left/Right switches the featured item.
        FrameLayout.LayoutParams dotsPlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        dotsPlp.setMargins(dp(c, 40), 0, dp(c, 40), dp(c, 10)); // 40+8 pad = 48 content edge
        addView(dots, dotsPlp);
    }

    private int dp(Context c, float v) { return Theme.dp(c, v); }

    /**
     * Determinate height for the carousel. A WRAP_CONTENT carousel stretched its
     * MATCH_PARENT inner hero to the whole viewport on TV (huge empty card, zero-size
     * text) — the height must be known before the first measure pass.
     */
    public static int preferredHeight(Context c, boolean isTv) {
        if (isTv) {
            // Full-screen scene: 100% of screen height (owner order);
            // rows are below the fold, reached by scrolling down.
            int screenH = c.getResources().getDisplayMetrics().heightPixels;
            return Math.round(screenH * TopBarPolicy.HOME_HERO_SHARE);
        }
        // Phone Hero compact (owner phone model 2026-12-23): the
        // Hero shares the first screen with Continue Watching below
        // it, so it takes the PhonePolicy share, never the whole
        // screen. TV keeps the full-screen scene above.
        boolean portrait = c.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        int screenH = c.getResources().getDisplayMetrics().heightPixels;
        return Math.round(screenH
                * dev.layali.tv.phone.PhonePolicy.heroShare(portrait));
    }

    /** Replace the carousel content; unchanged data keeps the current card. */
    public void setItems(List<Channel> list, ActionListener listener) {
        actions = listener;
        StringBuilder sb = new StringBuilder();
        for (Channel c : list) sb.append(c.key()).append('\u0001');
        String sig = sb.toString();
        if (sig.equals(signature)) {
            // Same featured set, fresher objects (snapshot channels had
            // no stream URL; resolved ones do). Swap silently AND
            // rebind: the visible slide's listeners captured the old
            // objects, so Watch kept playing the snapshot channel.
            items.clear();
            items.addAll(list);
            rebindCurrentSilent();
            return;
        }
        if (tv && list.size() > 1) {
            java.util.List<Channel> proven = new ArrayList<>();
            for (Channel c : list) {
                TmdbClient.Meta m = metaOverrides.get(c.key());
                if (m == null) m = TmdbClient.cached(c, UiAdaptive.isRtl(getContext()));
                if ((m.found && !m.backdrop.isEmpty())
                        || c.key().equals(pinnedKey)) proven.add(c);
            }
            if (!proven.isEmpty()) list = proven;
        }
        StringBuilder sb2 = new StringBuilder();
        for (Channel c : list) sb2.append(c.key()).append('\u0001');
        sig = sb2.toString();
        if (sig.equals(signature)) {
            items.clear();
            items.addAll(list);
            rebindCurrentSilent();
            return;
        }
        signature = sig;
        // Featured items arrive incrementally as enrichment populates:
        // keep showing the current item instead of jumping to index 0.
        int off = matchFixture != null ? 1 : 0;
        boolean wasMatch = isMatchIndex(index);
        String curKey = !wasMatch && index - off >= 0 && index - off < items.size()
                ? items.get(index - off).key() : null;
        items.clear();
        items.addAll(list);
        index = wasMatch ? 0 : off;
        if (curKey != null) {
            for (int i = 0; i < items.size(); i++)
                if (items.get(i).key().equals(curKey)) { index = i + off; break; }
        }
        buildDots();
        if (items.isEmpty() && matchFixture != null) {
            dots.setVisibility(View.GONE);
            show(0, false);
            return;
        }
        if (items.isEmpty()) {
            // Honest placeholder: "add a source" only at truly zero sources;
            // with sources saved but content still loading, say loading.
            int sourceCount = 0;
            try { sourceCount = StoreSources.loadSources().size(); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            // Honest purple fallback: small status line, no giant fake
            // title, no buttons, no scene until a backdrop is proven.
            hero.bind(getContext().getString(R.string.hero_featured_tonight), "",
                    getContext().getString(
                    LazyPolicy.heroPlaceholder(sourceCount) == LazyPolicy.HeroPlaceholder.ADD_SOURCE
                            ? R.string.hero_none : R.string.state_loading), "", null, null);
            dots.setVisibility(View.GONE);
            h.removeCallbacks(tick);
            return;
        }
        dots.setVisibility(slideCount() > 1 ? View.VISIBLE : View.GONE);
        show(index, false);
    }

    /**
     * Instant-reopen snapshot: render the last proven featured set on
     * the first frame from persisted metadata + pinned backdrop bytes,
     * before catalogue/TMDB resolve anything.
     */
    /** @return true only when a snapshot slide was actually bound.
     *  Field defect 2026-12-20 (phone Hero frozen, v1.101): when every
     *  snapshot title was already watched this returned silently and
     *  the carousel stayed in constructor state forever — empty texts,
     *  a Watch button with no listener, swipe/tap dead — while Home
     *  believed a snapshot was showing and never replaced it. */
    public boolean setSnapshotItems(HeroSnapshotPolicy.Snapshot snap,
                                 ActionListener listener) {
        if (snap == null || snap.items.isEmpty()) return false;
        metaOverrides.clear();
        for (HeroSnapshotPolicy.Item it : snap.items)
            metaOverrides.put(it.key, HeroSnapshotStore.metaOf(it));
        java.io.File pinned = HeroSnapshotStore.backdropFile(getContext());
        pinnedBackdropPath = pinned.isFile() && pinned.length() > 0
                ? "file://" + pinned.getAbsolutePath() : "";
        pinnedKey = snap.items.get(snap.index).key;
        java.util.List<Channel> snapItems = HeroSnapshotStore.channelsOf(snap);
        snapItems.removeIf(HeroCarousel::isWatched);
        if (snapItems.isEmpty()) {
            // All watched: no snapshot slide exists. Clear the pinned
            // overrides and let the caller bind the honest placeholder /
            // phone poster Hero instead of a dead constructor Hero.
            metaOverrides.clear();
            pinnedBackdropPath = "";
            pinnedKey = "";
            return false;
        }
        setItems(snapItems, listener);
        int snapOff = matchFixture != null ? 1 : 0;
        if (snap.index > 0 && snap.index < items.size()) show(snap.index + snapOff, false);
        return true;
    }

    public void clearMetaOverrides() { metaOverrides.clear(); }

    /** Watched/started titles leave the Hero rotation (owner 2026-12-17):
     *  they live in Continue Watching (first row), Hero shows the next. */
    static boolean isWatched(Channel c) {
        try {
            String title = TmdbPolicy.cleanTitle(c.name).toLowerCase(java.util.Locale.ROOT);
            for (StoreHistory.HistoryEntry e : StoreHistory.historyList()) {
                if (e.url != null && !e.url.isEmpty() && e.url.equals(c.url)) return true;
                if (TmdbPolicy.cleanTitle(e.name).toLowerCase(java.util.Locale.ROOT).equals(title))
                    return true;
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        return false;
    }

    private void buildDots() {
        dots.removeAllViews();
        dotViews.clear();
        for (int i = 0; i < slideCount(); i++) {
            final int target = i;
            FrameLayout holder = new FrameLayout(getContext());
            android.graphics.drawable.GradientDrawable hb =
                    Theme.rounded(getContext(), DesignTokens.COLOR_0012071F, 11);
            holder.setBackground(hb);
            holder.setFocusable(false); // indicators, not D-pad stops
            View dot = new View(getContext());
            dot.setBackground(Theme.rounded(getContext(), DesignTokens.COLOR_66FFFFFF, 4));
            FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(
                    dp(getContext(), 7), dp(getContext(), 7), Gravity.CENTER);
            holder.addView(dot, dl);
            holder.setOnClickListener(v -> show(target, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(getContext(), 30), dp(getContext(), 30)); // never clipped
            dots.addView(holder, lp);
            dotViews.add(dot);
        }
    }

    private void manual(int delta) {
        if (slideCount() < 2) return;
        // Switching by remote/touch never kills auto-rotate for good.
        show(HeroPolicy.wrap(index, delta, slideCount()), true);
    }

    public int currentIndex() { return index; }

    /** Restore a remembered featured index (focus memory per section). */
    public void showIndex(int i) {
        if (i >= 0 && i < slideCount() && i != index) show(i, false);
    }
    public int itemCount() { return slideCount(); }

    /**
     * Remote switching: Left/Right anywhere inside the hero changes
     * the featured item (RTL-aware) and keeps focus where it was.
     * Up/Down/OK keep their normal meaning (leave hero / play).
     */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN && isMatchIndex(index)) {
            int chip = hero.focusedChip();
            boolean rtl = UiAdaptive.isRtl(getContext());
            if (chip >= 0) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                        || e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    boolean forward = rtl
                            ? e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                            : e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT;
                    int next = chip + (forward ? 1 : -1);
                    if (next >= 0 && next < hero.chipCount()) hero.focusChip(next);
                    else if (forward) manual(1);
                    else manual(-1);
                    return true;
                }
                if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
                    hero.focusAction(hero.visibleActions() > 0
                            && !matchChannels.isEmpty() ? 0 : 1);
                    return true;
                }
                // Up from chips: fall through to the top-bar ladder.
            } else if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                    && hero.focusedAction() >= 0 && hero.chipCount() > 0) {
                hero.focusChip(0);
                return true;
            }
        }
        // Chain Watch -> favourite -> info first (P0: +/i were
        // unreachable when Left/Right always switched featured);
        // switching happens only at the chain edge.
        if (e.getAction() == KeyEvent.ACTION_DOWN && hero.focusedAction() >= 0) {
            boolean left = e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT;
            boolean right = e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (left || right) {
                int act = HeroPolicy.heroKeyAction(hero.focusedAction(),
                        left, right, UiAdaptive.isRtl(getContext()),
                        hero.visibleActions());
                switch (act) {
                    case HeroPolicy.ACT_FOCUS_WATCH: hero.focusAction(0); return true;
                    case HeroPolicy.ACT_FOCUS_FAV: hero.focusAction(1); return true;
                    case HeroPolicy.ACT_FOCUS_INFO: hero.focusAction(2); return true;
                    case HeroPolicy.ACT_SWITCH_NEXT:
                        if (slideCount() > 1) manual(1);
                        return true;
                    case HeroPolicy.ACT_SWITCH_PREV:
                        if (slideCount() > 1) manual(-1);
                        return true;
                    default: break;
                }
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private void show(int target, boolean manual) {
        if (slideCount() == 0) return;
        if (focusOverride != null) { index=Math.max(0,Math.min(target,slideCount()-1)); return; }
        // TV rotation under focus (v1.145): remember WHICH hero action /
        // match chip held focus; binding the next slide can hide or
        // rebuild it (watch GONE with no match channel, chips rebuilt),
        // which drops focus to nothing. Restored below, equivalent first.
        final int heldAction = tv ? hero.focusedAction() : -1;
        final int heldChip = tv ? hero.focusedChip() : -1;
        index = Math.max(0, Math.min(target, slideCount() - 1));
        h.removeCallbacks(countdownTick);
        if (isMatchIndex(index)) {
            renderMatch();
            updateDots();
            restoreHeldFocus(heldAction, heldChip);
            if (attached) h.postDelayed(countdownTick, 1000L);
            schedule(manual);
            return;
        }
        final Channel c = items.get(index - (matchFixture != null ? 1 : 0));
        TmdbClient.Meta override = metaOverrides.get(c.key());
        render(c, override != null ? override
                : TmdbClient.cached(c, UiAdaptive.isRtl(getContext())));
        // TMDB enrichment: provider artwork shows instantly; a confident
        // match upgrades backdrop/overview/rating in place. No key or no
        // match = provider data stands, nothing invented.
        TmdbClient.init(getContext());
        final String enrichKey = c.key();
        TmdbClient.enrich(c, UiAdaptive.isRtl(getContext()), meta -> {
            // Identity by key, not ==: a silent snapshot swap replaces
            // the instance while enrichment is in flight, and the old
            // == check dropped the upgrade (or rendered a stale one).
            if (!meta.found || isMatchIndex(index) || focusOverride != null)
                return;
            int cur = index - (matchFixture != null ? 1 : 0);
            if (cur >= 0 && cur < items.size()
                    && enrichKey.equals(items.get(cur).key()))
                render(items.get(cur), meta);
        });
        // Preload only the next featured item (low-memory rule): its
        // metadata and its backdrop image at drawn size, nothing more.
        if (items.size() > 1) {
            int cur = index - (matchFixture != null ? 1 : 0);
            Channel next = items.get((cur + 1) % items.size());
            boolean ar = UiAdaptive.isRtl(getContext());
            TmdbClient.Meta nm = TmdbClient.cached(next, ar);
            String nextArt = nm.found && !nm.backdrop.isEmpty() ? nm.backdrop
                    : (tv ? "" : next.logo);
            if (nextArt != null && !nextArt.isEmpty())
                ImageLoader.prefetchBackdrop(getContext(), nextArt,
                        tv ? 1280 : 900, tv ? 720 : 540);
            TmdbClient.enrich(next, ar, meta -> {
                if (meta.found && !meta.backdrop.isEmpty())
                    ImageLoader.prefetchBackdrop(getContext(), meta.backdrop,
                            tv ? 1280 : 900, tv ? 720 : 540);
            });
        }
        updateDots();
        restoreHeldFocus(heldAction, heldChip);
        // No whole-hero blink: the backdrop layer crossfades in place.
        schedule(manual);
    }

    /** After a slide change, if hero focus was dropped, restore the
     *  equivalent action/chip (clamped to what the new slide offers).
     *  Focus still inside the hero, or never there, is left alone —
     *  rotation must never steal focus from the bar/rows. */
    private void restoreHeldFocus(int heldAction, int heldChip) {
        if (!tv || (heldAction < 0 && heldChip < 0) || hasFocus()) return;
        // Chips exist only on the match slide: requesting focus on a
        // chip under a GONE row could focus an invisible view.
        if (heldChip >= 0 && isMatchIndex(index) && hero.chipCount() > 0
                && hero.focusChip(Math.min(heldChip, hero.chipCount() - 1)))
            return;
        int[] order = {heldAction, 0, 1, 2};
        for (int a : order)
            if (a >= 0 && hero.focusAction(a)) return;
    }

    private void updateDots() {
        for (int i = 0; i < dotViews.size(); i++) {
            boolean cur = i == index;
            dotViews.get(i).setBackground(Theme.rounded(getContext(),
                    cur ? Theme.GOLD : DesignTokens.COLOR_73FFFFFF, 4));
            FrameLayout.LayoutParams dl = (FrameLayout.LayoutParams)
                    dotViews.get(i).getLayoutParams();
            dl.width = dp(getContext(), cur ? 26 : 8);
            dl.height = dp(getContext(), 8);
            dotViews.get(i).setLayoutParams(dl);
            View parent = (View) dotViews.get(i).getParent();
            parent.setAlpha(cur ? 1f : 0.75f);
        }
    }

    private String matchBadge() {
        long now = System.currentTimeMillis();
        boolean ar = UiAdaptive.isRtl(getContext());
        int st = MatchPolicy.stateOf(matchFixture, now);
        String when;
        if (st == MatchPolicy.STATE_LIVE)
            when = getContext().getString(R.string.match_live_now);
        else {
            int dd = MatchPolicy.dayDistance(matchFixture.kickoffMs, now);
            when = getContext().getString(dd <= 0 ? R.string.match_today
                    : dd == 1 ? R.string.match_tomorrow : R.string.match_in_days, dd);
        }
        String liveTag = st == MatchPolicy.STATE_LIVE
                ? "\u25CF " + getContext().getString(R.string.hero_live) + " \u00B7 " : "";
        return liveTag + getContext().getString(R.string.match_top_badge)
                + " \u00B7 " + when + " \u00B7 "
                + MatchPolicy.leagueName(matchFixture.league, ar);
    }

    private String matchMetaLine() {
        long now = System.currentTimeMillis();
        int st = MatchPolicy.stateOf(matchFixture, now);
        int dd = MatchPolicy.dayDistance(matchFixture.kickoffMs, now);
        String day = getContext().getString(dd <= 0 ? R.string.match_today
                : dd == 1 ? R.string.match_tomorrow : R.string.match_in_days, dd);
        if (!matchFixture.hasTime)
            return day + " \u00B7 " + getContext().getString(R.string.match_time_tba);
        String clock = MatchPolicy.algiersClock(matchFixture.kickoffMs);
        String date = MatchPolicy.algiersDate(matchFixture.kickoffMs);
        if (st == MatchPolicy.STATE_LIVE)
            return getContext().getString(R.string.match_live_now)
                    + " \u00B7 " + date + " \u00B7 " + getContext().getString(
                            R.string.match_kickoff_algiers, clock);
        return day + " " + date + " \u00B7 " + clock + " "
                + getContext().getString(R.string.match_algiers_time)
                + " \u2022 " + getContext().getString(R.string.match_starts_in,
                        MatchPolicy.countdownHms(matchFixture.kickoffMs - now));
    }

    private void renderMatch() {
        if (matchFixture == null) return;
        boolean ar = UiAdaptive.isRtl(getContext());
        final Channel best = matchChannels.isEmpty() ? null : matchChannels.get(0);
        String heading = MatchPolicy.teamName(matchFixture.team1, ar)
                + "  VS  " + MatchPolicy.teamName(matchFixture.team2, ar);
        lastMatchState = MatchPolicy.stateOf(matchFixture,
                System.currentTimeMillis());
        hero.bindMatch(matchBadge(), heading, matchMetaLine(),
                matchChannels.isEmpty()
                        ? getContext().getString(R.string.match_no_channel)
                        : getContext().getString(R.string.match_channels_from_sources),
                matchChannels, matchFixture.team1, matchFixture.team2,
                MatchPolicy.teamName(matchFixture.team1, ar),
                MatchPolicy.teamName(matchFixture.team2, ar),
                matchFixture.league,
                MatchPolicy.leagueName(matchFixture.league, ar),
                matchListener != null && matchListener.reminderSet(matchFixture),
                MatchPolicy.isLive(matchFixture, System.currentTimeMillis()),
                best == null ? null : v -> {
                    if (matchListener != null) matchListener.onWatch(best);
                },
                v -> {
                    if (matchListener != null) {
                        matchListener.onRemind(matchFixture, best);
                        renderMatch();
                    }
                },
                v -> {
                    if (matchListener != null)
                        matchListener.onDetails(matchFixture, matchChannels);
                },
                ch -> { if (matchListener != null) matchListener.onWatch(ch); });
    }

    private void render(final Channel c, TmdbClient.Meta meta) {
        String quality = Theme.qualityBadge(c.name);
        StringBuilder metaLine = new StringBuilder();
        String rating = HeroPolicy.cleanRating(
                meta.found && !meta.rating.isEmpty() ? meta.rating : c.rating);
        if (rating != null && !rating.isEmpty())
            metaLine.append("\u2605 ").append(rating);
        String year = meta.found && !meta.year.isEmpty() ? meta.year : Channel.yearOf(c.name);
        if (!year.isEmpty()) {
            if (metaLine.length() > 0) metaLine.append("  \u00B7  ");
            metaLine.append(year);
        }
        if (!quality.isEmpty()) {
            if (metaLine.length() > 0) metaLine.append("  \u00B7  ");
            metaLine.append(quality);
        }
        if (meta.found && !meta.genres.isEmpty()) {
            if (metaLine.length() > 0) metaLine.append("  \u00B7  ");
            metaLine.append(meta.genres);
        }
        if (focusOverride != null && c.key().equals(focusOverride.key())
                && !focusExtra.isEmpty()) {
            if (metaLine.length() > 0) metaLine.append("  \u00B7  ");
            metaLine.append(focusExtra);
        }
        String group = CategoryLabels.display(getContext(),
                HeroPolicy.cleanGroup(c.group, year));
        if (!group.isEmpty() && !group.equalsIgnoreCase(cleanTitle(c.name))) {
            if (metaLine.length() > 0) metaLine.append("  \u00B7  ");
            metaLine.append(group);
        }
        String heading = meta.found && !meta.title.isEmpty()
                ? meta.title : cleanTitle(c.name);
        boolean realBackdrop = meta.found && !meta.backdrop.isEmpty();
        // TV: scene ONLY from a real TMDB backdrop. A provider poster/logo
        // enlarged is the washed fake scene the owner rejected — while
        // enrichment is in flight the honest purple gradient stands.
        // Focused Continue card (owner field defect 2026-12-20): the
        // top must never vanish to black. No proven backdrop = the
        // poster itself becomes the dimmed scene under the shade.
        boolean focusPosterScene = !realBackdrop && focusOverride != null
                && c.key().equals(focusOverride.key());
        String backdrop = realBackdrop ? meta.backdrop
                : focusPosterScene
                        ? (meta.found && !meta.poster.isEmpty()
                                ? meta.poster : c.logo)
                        : (tv ? "" : c.logo);
        // Snapshot first frame: pinned local bytes beat any network path.
        if (realBackdrop && c.key().equals(pinnedKey)
                && !pinnedBackdropPath.isEmpty())
            backdrop = pinnedBackdropPath;
        String poster = meta.found && !meta.poster.isEmpty() ? meta.poster : c.logo;
        hero.bindRich(getContext().getString(R.string.hero_featured_tonight),
                heading, metaLine.toString(),
                meta.found ? HeroPolicy.truncateWords(meta.overview, 110) : "",
                backdrop, poster, realBackdrop || focusPosterScene, StoreFavourites.isFav(c),
                v -> { if (actions != null) actions.onPlay(c); },
                v -> {
                    boolean added = StoreFavourites.toggleFav(c);
                    android.widget.Toast.makeText(getContext(),
                            added ? R.string.fav_added : R.string.fav_removed,
                            android.widget.Toast.LENGTH_SHORT).show();
                    if (focusOverride != null) {
                        TmdbClient.Meta curMeta = metaOverrides.get(c.key());
                        render(c, curMeta != null ? curMeta
                                : TmdbClient.cached(c, UiAdaptive.isRtl(getContext())));
                    } else {
                        show(index, false);
                    }
                },
                v -> { if (actions != null) actions.onDetails(c); });
    }

    /** Provider names carry year/quality tails ("(2026)WEB-DL 4K"); the
     *  hero title shows the work's name, meta line carries year/quality. */
    static String cleanTitle(String name) { return TmdbPolicy.cleanTitle(name); }

    private void schedule(boolean manual) {
        h.removeCallbacks(tick);
        if (attached && !paused && !rotationPaused && slideCount() > 1)
            h.postDelayed(tick, AUTO_MS);
    }

    /** Pause rotation while rows cover the scene; resume at the top. */
    public void setRotationPaused(boolean pausedRows) {
        if (rotationPaused == pausedRows) return;
        rotationPaused = pausedRows;
        if (pausedRows) h.removeCallbacks(tick);
        else schedule(false);
    }

    /** Scene-only mode: backdrop stays, hero content fades (rows over it). */
    public void resetVisibility() {
        sceneOnlyFlag = false;
        hero.resetVisibility();
        setAlpha(1f);
        setVisibility(View.VISIBLE);
        dots.setVisibility(slideCount() < 2 ? View.GONE : View.VISIBLE);
        setRotationPaused(false);
    }

    public void setSceneOnly(boolean sceneOnly) {
        sceneOnlyFlag = sceneOnly;
        hero.setSceneOnly(sceneOnly && focusOverride == null);
        hero.setRowsOverZone(sceneOnly && focusOverride != null);
        dots.setVisibility(sceneOnly || focusOverride != null || slideCount() < 2 ? View.GONE : View.VISIBLE);
        setRotationPaused(sceneOnly);
    }

    /** Restart auto-advance after the screen becomes visible again. */
    public void resumeAuto() {
        paused = false;
        schedule(false);
    }

    /** Stop auto-advance while the player or another screen is in front. */
    public void pauseAuto() {
        paused = true;
        h.removeCallbacks(tick);
    }

    /** Select the primary hero action on TV. */
    public boolean requestInitialFocus() {
        if (isMatchIndex(index) && matchChannels.isEmpty())
            return hero.focusAction(1);
        return hero.requestInitialFocus();
    }

    private float touchDownX, touchDownY;
    private long touchDownMs;
    private boolean touchOnAction;

    /** Phone touch (field defect 2026-12-20: Hero frozen to touch):
     *  horizontal swipe switches the scene (RTL-aware), a scene tap
     *  plays like TV OK, buttons/chips keep their own clicks, and
     *  vertical movement is left to the parent scroll (rows below). */
    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            touchDownX = ev.getX(); touchDownY = ev.getY();
            touchDownMs = ev.getEventTime();
            touchOnAction = hero.isPointOnAction(ev.getX(), ev.getY());
            // Touch holds the current card for one cycle, not forever.
            h.removeCallbacks(tick);
            if (attached && !paused && slideCount() > 1) h.postDelayed(tick, AUTO_MS);
        } else if (a == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - touchDownX, dy = ev.getY() - touchDownY;
            if (Math.abs(dx) > dp(getContext(), 24) && Math.abs(dx) > Math.abs(dy) * 1.5f
                    && getParent() != null)
                getParent().requestDisallowInterceptTouchEvent(true);
        } else if (a == MotionEvent.ACTION_UP && !tv) {
            float dx = ev.getX() - touchDownX, dy = ev.getY() - touchDownY;
            if (Math.abs(dx) > dp(getContext(), 56)
                    && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                boolean forward = UiAdaptive.isRtl(getContext()) ? dx > 0 : dx < 0;
                manual(forward ? 1 : -1);
                return true; // swipe consumed: no button/scene click
            }
            if (!touchOnAction && Math.abs(dx) < dp(getContext(), 16)
                    && Math.abs(dy) < dp(getContext(), 16)
                    && ev.getEventTime() - touchDownMs < 400) {
                tapScene();
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Scene tap = TV OK: play featured, or watch the match channel. */
    private void tapScene() {
        if (focusOverride != null) {
            if (actions != null) actions.onPlay(focusOverride);
            return;
        }
        if (isMatchIndex(index)) {
            if (matchListener != null && !matchChannels.isEmpty())
                matchListener.onWatch(matchChannels.get(0));
            else if (matchListener != null)
                matchListener.onDetails(matchFixture, matchChannels);
            return;
        }
        int cur = index - (matchFixture != null ? 1 : 0);
        if (actions != null && cur >= 0 && cur < items.size())
            actions.onPlay(items.get(cur));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        // Skip auto-advance on low-end boxes (IRIS 4K etc.) to reduce main-thread load
        schedule(false);
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        h.removeCallbacks(tick);
        h.removeCallbacks(countdownTick);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == View.VISIBLE) {
            attached = true;
            schedule(false);
            if (isMatchIndex(index) && focusOverride == null) {
                h.removeCallbacks(countdownTick);
                h.postDelayed(countdownTick, 1000L);
            }
        } else {
            h.removeCallbacks(tick);
            h.removeCallbacks(countdownTick);
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w <= 0) return;
        float widthDp = w / getContext().getResources().getDisplayMetrics().density;
        int target = preferredHeight(getContext(), tv);
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp != null && lp.height > 0 && Math.abs(lp.height - target) > dp(getContext(), 1)) {
            lp.height = target;
            setLayoutParams(lp);
        }
    }
}
