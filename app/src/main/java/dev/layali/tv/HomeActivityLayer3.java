package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Split layer of HomeActivity (generated from original methods). */
abstract class HomeActivityLayer3 extends HomeActivityLayer2 implements Catalog.Listener {
    final Runnable filterTask = new Runnable() {
        @Override public void run() { applyFilter(); }
    };


    @Override public void onBackPressed() {
        if (search.getText().length() > 0 || curGroup != null || favOnly) {
            search.setText("");
            curGroup = null;
            favOnly = false;
            refreshChips();
            applyFilter();
            return;
        }
        if (UiAdaptive.capabilities(this).tv && !liveMode) {
            long now = System.currentTimeMillis();
            if (now - lastBackAt > 2000) {
                lastBackAt = now;
                Toast.makeText(this, R.string.press_again_exit,
                        Toast.LENGTH_SHORT).show();
                return;
            }
        }
        super.onBackPressed();
    }



    void postInitialFocus() {
        if (!UiAdaptive.capabilities(this).tv) return;
        if (hasReturnState) { restoreReturnState(); return; }
        focusFirstTarget(0);
    }


    /** Prefer the hero's Play button, fall back to the grid, retrying while views settle. */
    void focusFirstTarget(final int attempt) {
        focusFirstTarget(attempt, focusGen);
    }


    void focusFirstTarget(final int attempt, final int gen) {
        grid.post(new Runnable() {
            @Override public void run() {
                if (isFinishing() || gen != focusGen) return;
                // A return state / real navigation always wins over the
                // launch landing: never scrollToPosition(0) over it.
                if (hasReturnState) { restoreReturnState(); return; }
                if (userNavigated) return;
                // Align the header (position 0) with the top of the viewport first, so
                // requesting Play focus can never scroll the hero half off screen.
                grid.scrollToPosition(0);
                if (!liveMode && heroCarousel != null && heroCarousel.requestInitialFocus()) {
                    if (sceneOnly) { sceneOnly = false; heroCarousel.setSceneOnly(false); }
                    return;
                }
                // If a real hero exists, retry once after layout settles instead of
                // falling back to the first poster (which scrolls the hero away).
                // Full-screen Hero (owner 2026-12-16): NEVER fall back to a
                // poster/channel while the Hero pipeline is still proving
                // backdrops — that scrolls the 100% scene off screen and
                // the owner sees rows instead of the Hero. Wait for it.
                if (!liveMode && UiAdaptive.capabilities(((HomeActivity) HomeActivityLayer3.this)).tv
                        && heroCarousel != null && attempt < 40) {
                    grid.scrollToPosition(0);
                    postDelayed(grid, new Runnable() {
                        @Override public void run() {
                            if (gen == focusGen)
                                focusFirstTarget(attempt + 1, gen);
                        }
                    }, 500);
                    return;
                }
                if (focusFirstChannel()) return;
                if (attempt < 1) {
                    postDelayed(grid, new Runnable() {
                        @Override public void run() {
                            if (gen == focusGen)
                                focusFirstTarget(attempt + 1, gen);
                        }
                    }, 300);
                }
            }
        });
    }


    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN)
            return super.dispatchKeyEvent(e);
        userNavigated = true;
        recordFocusMemory();
        if (!fixedHero) return super.dispatchKeyEvent(e);
        FocusDirectionPolicy.Dir dir;
        switch (e.getKeyCode()) {
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                dir = FocusDirectionPolicy.Dir.LEFT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                dir = FocusDirectionPolicy.Dir.RIGHT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
                dir = FocusDirectionPolicy.Dir.UP; break;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                dir = FocusDirectionPolicy.Dir.DOWN; break;
            default:
                return super.dispatchKeyEvent(e);
        }
        View focused = getCurrentFocus();
        FocusDirectionPolicy.Zone zone = classifyZone(focused);
        FocusDirectionPolicy.Action action =
                FocusDirectionPolicy.decide(zone, dir);
        boolean left = dir == FocusDirectionPolicy.Dir.LEFT;
        boolean handled;
        switch (action) {
            case ROW_STEP: handled = rowStep(focused, left); break;
            case CHIP_STEP: handled = chipStep(focused, left); break;
            case GRID_STEP:
                handled = gridStep(focused, left,
                        dir == FocusDirectionPolicy.Dir.DOWN);
                break;
            case GRID_UP: handled = gridUp(focused); break;
            case PENDING_GRID_STEP: handled = pendingGridStep(dir, left); break;
            case PENDING_ROW_STEP: handled = pendingRowStep(left); break;
            case SWITCH_ROW_DOWN: handled = switchRowAction(1, focused); break;
            case SWITCH_ROW_UP: handled = switchRowAction(-1, focused); break;
            case HERO_TO_ROW: handled = heroToRow(); break;
            case HERO_ALIGN_TOP: handled = heroAlignTop(focused); break;
            case LEFT_EDGE_GUARD: handled = leftEdgeGuard(focused); break;
            default: handled = false; break;
        }
        return handled || super.dispatchKeyEvent(e);
    }


    boolean switchRowAction(int dir, View focused) {
        if (switchRow(dir)) return true;
        // Home ends at the trend row: Down at the last row is consumed,
        // never a fall into chips/grid (deleted from Home, v1.99).
        if (dir > 0 && !liveMode
                && search.getText().toString().trim().isEmpty()) return true;
        // Up from the first row returns to the fixed Hero (owner bug:
        // rows never gave the Hero back).
        if (dir < 0 && focused != null && headerBox != null
                && HomeHelpers.isInside(headerBox, focused)
                && isFirstRowFocus(focused)
                && grid != null && heroCarousel != null && !liveMode) {
            returnToHeroTop();
            return true;
        }
        return false;
    }


    boolean heroToRow() {
        // A pending row switch outranks the ladder (rapid repeats).
        if (pendingRowIdx >= 0 && switchRow(1)) return true;
        if (heroCarousel == null || heroCarousel.isChipFocused())
            return false;
        setRowsOverHero(true);
        // Fixed ladder (owner 2026-12-26): Down from Hero always
        // lands on the first present row (Continue, else Matches,
        // else Trending) — never a remembered row, never geometric.
        if (focusFirstRowCard()) return true;
        setRowsOverHero(false);
        return false;
    }


    boolean heroAlignTop(View focused) {
        if (pendingRowIdx >= 0 && switchRow(-1)) return true;
        if (grid == null || heroCarousel == null || liveMode) return false;
        // Only consume UP when the header is scrolled away from the
        // top; aligned, the platform moves focus to Play/Details.
        boolean headerMisaligned = headerBox != null
                && headerBox.getTop() < grid.getPaddingTop();
        if (headerMisaligned) {
            grid.scrollToPosition(0);
            return true;
        }
        return false;
    }


    void buildChips() {
        // Category list first: the signature must include it, or new
        // categories arriving with a refreshed catalogue never got
        // chips until the filter selection happened to change.
        java.util.LinkedHashSet<String> splitGroups = new java.util.LinkedHashSet<>();
        for (String g : Catalog.get().groups()) {
            if (g == null) continue;
            for (String part : g.split(";")) {
                String t = part.trim();
                if (!t.isEmpty()) splitGroups.add(t);
            }
        }
        java.util.List<String> categories = orderedCategories(
                new ArrayList<>(splitGroups), null);
        StringBuilder sb = new StringBuilder("chips|");
        sb.append(favOnly ? 1 : 0).append('|')
                .append(curGroup == null ? "" : curGroup).append('|')
                .append(Locale.getDefault().getLanguage()).append('|')
                .append(StoreSettings.settingInt("catorder", 0));
        for (String g : categories) sb.append('\u0001').append(g);
        String sig = sb.toString();
        if (sig.equals(lastChipSig)) return;
        lastChipSig = sig;
        // Capture the focused chip identity: removeAllViews destroys
        // it, and focus must land on the same category, not fallback.
        View focusedChip = getCurrentFocus();
        String focusGroup = null;
        boolean focusFav = false, hadChipFocus = false;
        if (focusedChip != null && focusedChip.getParent() == chipRow) {
            for (ChipInfo ci : chips) if (ci.tv == focusedChip) {
                hadChipFocus = true;
                focusGroup = ci.group;
                focusFav = ci.fav;
            }
        }
        final String chipFocusGroup = focusGroup;
        final boolean chipFocusFav = focusFav;
        final boolean[] chipFocusPending = {hadChipFocus};
        chipRow.removeAllViews();
        chips.clear();
        addChip(getString(R.string.chip_all), null, false);
        addChip(getString(R.string.chip_fav), null, true);
        // Owner order (same as Live): Quran, beIN Sports, beIN Entertainment,
        // Arab/Algerian, rest; every category reachable, no cap.
        // Freeze fix (v1.89 field: main thread blocked 2.5s on first
        // Down): hundreds of category pills were built in ONE main-thread
        // pass inside the RecyclerView header, so first measure/layout
        // froze the interface. Build in small batches across frames;
        // every category still arrives, none is capped away.
        final int chipGen = ++chipBuildGen;
        final java.util.List<String> pending = categories;
        final int[] nextChip = {0};
        Runnable[] batch = new Runnable[1];
        batch[0] = () -> {
            if (chipGen != chipBuildGen || isFinishing()) return;
            int end = Math.min(pending.size(), nextChip[0] + 24);
            for (int i = nextChip[0]; i < end; i++) {
                String g = pending.get(i);
                addChip(CategoryLabels.display(this, g), g, false);
            }
            nextChip[0] = end;
            refreshChips();
            if (chipFocusPending[0]) {
                View now = getCurrentFocus();
                if (now == null || now.getParent() != chipRow) {
                    for (ChipInfo ci : chips) {
                        boolean match = ci.fav == chipFocusFav
                                && (chipFocusGroup == null ? ci.group == null
                                        : chipFocusGroup.equals(ci.group));
                        if (match && ci.tv.requestFocus()) {
                            chipFocusPending[0] = false;
                            break;
                        }
                    }
                } else chipFocusPending[0] = false;
            }
            if (end < pending.size()) postDelayed(batch[0], 16);
        };
        batch[0].run();
    }


    void addChip(String label, String group, boolean fav) {
        final ChipInfo ci = new ChipInfo();
        ci.group = group;
        ci.fav = fav;
        ci.tv = Theme.pill(this, label, false);
        ci.tv.setTextSize(13);
        ci.tv.setPadding(dp(16), dp(7), dp(16), dp(7));
        ci.tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cancelPendingFocus();
                favOnly = ci.fav;
                curGroup = ci.fav ? null : ci.group;
                refreshChips();
                applyFilter();
            }
        });
        chips.add(ci);
        chipRow.addView(ci.tv, lp(WRAP, WRAP, dp(8)));
    }



    // ------------------------------------------------------------------ discovery (hero + rails)

    final HeroCarousel.ActionListener heroActions = new HeroCarousel.ActionListener() {
        @Override public void onPlay(Channel c) { playHero(c); }
        @Override public void onDetails(Channel c) { detailsHero(c); }
    };


    final HeroCarousel.MatchListener matchActions =
            new HeroCarousel.MatchListener() {
        @Override public void onWatch(Channel c) {
            if (c == null) return;
            List<Channel> list = new ArrayList<>(matchChannels);
            if (!list.contains(c)) list.add(0, c);
            Catalog.get().setPlaylist(list);
            openPlayer(list.indexOf(c));
        }
        @Override public boolean onRemind(MatchPolicy.Fixture f, Channel best) {
            boolean set = MatchReminder.toggle(((HomeActivity) HomeActivityLayer3.this), f, best);
            if (set) {
                maybeRequestNotificationPermission();
                Toast.makeText(((HomeActivity) HomeActivityLayer3.this), getString(
                        R.string.match_remind_on,
                        MatchPolicy.algiersClock(f.kickoffMs)),
                        Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(((HomeActivity) HomeActivityLayer3.this), R.string.match_remind_off,
                        Toast.LENGTH_SHORT).show();
            }
            return set;
        }
        @Override public boolean reminderSet(MatchPolicy.Fixture f) {
            return MatchReminder.isSet(f);
        }
        @Override public void onDetails(MatchPolicy.Fixture f,
                                        List<Channel> channels) {
            showMatchDetails(f, channels);
        }
    };


    /** Fixtures refresh (bg); slide + upcoming row update on arrival. */
    void refreshMatch() {
        MatchClient.refresh(this, (top, upcoming) -> {
            if (isFinishing() || liveMode) return;
            matchFixture = top;
            upcomingFixtures = upcoming == null ? new ArrayList<>() : upcoming;
            resolveMatchChannels();
            buildMatchRow();
            if (top != null && heroCarousel != null) {
                heroCarousel.setVisibility(View.VISIBLE);
                if (heroSpacer != null) heroSpacer.setVisibility(View.VISIBLE);
                if (discoveryBox != null) discoveryBox.setPadding(0, 0, 0, 0);
                if (!focusedOnce && UiAdaptive.capabilities(this).tv) {
                    focusedOnce = true;
                    postInitialFocus();
                }
            }
        });
    }


    /** Broadcaster chips from the user's own catalogue only: live,
     *  non-adult, healthy preferred (dead-health dropped when any
     *  healthy alternative exists). */
    void resolveMatchChannels() {
        if (matchFixture == null || heroCarousel == null) {
            if (heroCarousel != null)
                heroCarousel.setMatchSlide(null, null, matchActions);
            return;
        }
        final MatchPolicy.Fixture fixture = matchFixture;
        final List<Channel> all = Catalog.get().all();
        final int gen = ++matchGen;
        if (homeBg.isShutdown()) return;
        homeBg.execute(() -> {
            List<Channel> pool = new ArrayList<>();
            java.util.Set<String> adultAllowed =
                    CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
            for (Channel c : all) {
                if (c.kind() != Channel.KIND_LIVE) continue;
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
                pool.add(c);
            }
            List<Channel> picked = MatchPolicy.pickChannels(
                    pool, fixture.league, 8);
            List<Channel> healthy = new ArrayList<>();
            for (Channel c : picked)
                if (CatalogHealth.healthStateFor(c.url) < 2) healthy.add(c);
            List<Channel> chosen = healthy.isEmpty() ? picked : healthy;
            final List<Channel> capped = new ArrayList<>(chosen.subList(0,
                    Math.min(4, chosen.size())));
            h.post(() -> {
                if (gen != matchGen || isFinishing()
                        || matchFixture == null
                        || !fixture.id().equals(matchFixture.id())) return;
                boolean sameFixture =
                        fixture.id().equals(matchChannelsFixtureId);
                int decision = TrustPolicy.matchMergeDecision(sameFixture,
                        Catalog.get().isCatalogueComplete()
                                && Catalog.get().state() == Catalog.State.READY,
                        capped.size(),
                        sameFixture ? matchChannels.size() : 0);
                if (decision == TrustPolicy.MATCH_REPLACE) {
                    matchChannels = capped;
                    matchChannelsFixtureId = fixture.id();
                    MatchClient.persistChips(fixture, matchChannels);
                } else if (decision == TrustPolicy.MATCH_CLEAR) {
                    matchChannels = new ArrayList<>();
                    matchChannelsFixtureId = fixture.id();
                    MatchClient.clearChips();
                }
                heroCarousel.setMatchSlide(fixture, matchChannels, matchActions);
                DiagLog.log(this, "match channels matched=" + capped.size()
                        + " shown=" + matchChannels.size()
                        + " complete=" + Catalog.get().isCatalogueComplete());
            });
        });
    }


    /** Upcoming-matches row under the Hero (model). Card OK watches the
     *  best matched channel for that league, else toggles a reminder. */
    void buildMatchRow() {
        if (matchRowBox == null || matchRow == null) return;
        int focusIdx = HomeHelpers.focusedRowCardIdx(getCurrentFocus());
        boolean hadFocus = getCurrentFocus() != null
                && HomeHelpers.isInside(matchRow, getCurrentFocus());
        matchRow.removeAllViews();
        matchCountdownViews.clear();
        matchCountdownFixtures.clear();
        cancelDelayed(matchCountdownTick);
        if (upcomingFixtures.isEmpty() || liveMode) {
            matchRowBox.setVisibility(View.GONE);
            if (hadFocus && getCurrentFocus() == null) {
                final int gen = focusGen;
                matchRowBox.post(() -> {
                    if (gen == focusGen && getCurrentFocus() == null
                            && !focusFirstRowCard()
                            && heroCarousel != null && !sceneOnly)
                        heroCarousel.requestInitialFocus();
                });
            }
            return;
        }
        boolean ar = UiAdaptive.isRtl(this);
        long now = System.currentTimeMillis();
        int i = 0;
        for (final MatchPolicy.Fixture f : upcomingFixtures) {
            LinearLayout card = new LinearLayout(this);
            card.setTag("match:" + f.id()); // stable focus-memory identity
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(18), dp(14), dp(18), dp(14));
            card.setFocusable(true);
            card.setClickable(true);
            final GradientDrawable bg = Theme.rounded(this, DesignTokens.COLOR_E612071F, 14); // landscape match card, black-gold
            card.setBackground(bg);
            card.setOnFocusChangeListener((v, foc) -> {
                if (foc) setRowsOverHero(true);
                GradientDrawable g = Theme.rounded(((HomeActivity) HomeActivityLayer3.this),
                        foc ? DesignTokens.COLOR_E62A2110 : DesignTokens.COLOR_E612071F, 14);
                v.setBackground(g);
                // No bringToFront (child reorder breaks row stepping);
                // elevation + translationZ carry the lift.
                v.setElevation(foc ? dp(24) : 0f);
                v.animate().translationY(foc ? -dp(6) : 0f)
                        .translationZ(foc ? dp(24) : 0f)
                        .scaleX(foc ? 1.05f : 1f)
                        .scaleY(foc ? 1.05f : 1f)
                        .setDuration(Theme.FOCUS_MS).start();
            });
            int dd = MatchPolicy.dayDistance(f.kickoffMs, now);
            String when = getString(dd <= 0 ? R.string.match_today
                    : dd == 1 ? R.string.match_tomorrow
                    : R.string.match_in_days, dd)
                    + " " + MatchPolicy.algiersDate(f.kickoffMs)
                    + (f.hasTime ? " \u00B7 "
                            + MatchPolicy.algiersClock(f.kickoffMs) + " "
                            + getString(R.string.match_algiers_time) : "");
            TextView head = Theme.text(this,
                    MatchPolicy.leagueName(f.league, ar) + " \u00B7 " + when,
                    11, Theme.GOLD, true);
            head.setSingleLine(true);
            card.addView(head);
            TextView teams = Theme.text(this,
                    MatchPolicy.teamName(f.team1, ar) + "  VS  "
                            + MatchPolicy.teamName(f.team2, ar),
                    15, Theme.TEXT, true);
            teams.setMaxLines(2);
            teams.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tlp2 =
                    new LinearLayout.LayoutParams(MATCH, WRAP);
            tlp2.topMargin = dp(6);
            card.addView(teams, tlp2);
            // Both crests (loaded, initial-shield fallback) + gold VS.
            LinearLayout crests = new LinearLayout(this);
            crests.setOrientation(LinearLayout.HORIZONTAL);
            crests.setGravity(Gravity.CENTER_VERTICAL);
            crests.addView(matchCrestView(f.team1, 64));
            TextView vs = Theme.text(this, "VS", 14, Theme.GOLD, true);
            vs.setGravity(Gravity.CENTER);
            vs.setIncludeFontPadding(false);
            LinearLayout.LayoutParams vsLp =
                    new LinearLayout.LayoutParams(WRAP, WRAP);
            vsLp.setMarginStart(dp(14));
            vsLp.setMarginEnd(dp(14));
            crests.addView(vs, vsLp);
            crests.addView(matchCrestView(f.team2, 64));
            TextView countdown = Theme.text(this,
                    MatchPolicy.isLive(f, now)
                            ? getString(R.string.match_live_now)
                            : MatchPolicy.countdownHms(f.kickoffMs - now),
                    15, Theme.GOLD, true);
            countdown.setIncludeFontPadding(false);
            countdown.setSingleLine(true);
            LinearLayout.LayoutParams cdLp =
                    new LinearLayout.LayoutParams(WRAP, WRAP);
            cdLp.setMarginStart(dp(16));
            crests.addView(countdown, cdLp);
            matchCountdownViews.add(countdown);
            matchCountdownFixtures.add(f);
            LinearLayout.LayoutParams crLp =
                    new LinearLayout.LayoutParams(MATCH, WRAP);
            crLp.topMargin = dp(10);
            card.addView(crests, crLp);
            card.setOnClickListener(v -> {
                List<Channel> pool = new ArrayList<>();
                java.util.Set<String> adultAllowed =
                        CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
                for (Channel c : Catalog.get().all()) {
                    if (c.kind() != Channel.KIND_LIVE) continue;
                    if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
                    pool.add(c);
                }
                List<Channel> chans = MatchPolicy.pickChannels(pool, f.league, 4);
                if (!chans.isEmpty()) {
                    Catalog.get().setPlaylist(chans);
                    openPlayer(0);
                } else {
                    boolean set = MatchReminder.toggle(this, f, null);
                    Toast.makeText(this, set ? getString(
                            R.string.match_remind_on,
                            MatchPolicy.algiersClock(f.kickoffMs))
                            : getString(R.string.match_remind_off),
                            Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    dp(340), dp(170)); // wide match card
            clp.setMarginStart(i == 0 ? 0 : dp(12));
            matchRow.addView(card, clp);
            i++;
        }
        matchRowBox.setVisibility(View.VISIBLE);
        if (hadFocus && getCurrentFocus() == null
                && matchRow.getChildCount() > 0)
            matchRow.getChildAt(Math.max(0, Math.min(focusIdx,
                    matchRow.getChildCount() - 1))).requestFocus();
        applyOneRow();
        if (!matchCountdownViews.isEmpty())
            postDelayed(matchCountdownTick, 1000L);
        if (cwBox == null || cwBox.getVisibility() != View.VISIBLE)
            firstRowContainer = matchRowScroll;
    }


    void playHero(Channel c) {
        if (c.url == null || c.url.isEmpty()) {
            Channel resolved = resolveByKey(c.key());
            if (resolved == null) {
                // Honest queue: play the moment the pipeline resolves it.
                pendingHeroKey = c.key();
                pendingHeroDetails = false;
                Toast.makeText(this, R.string.state_loading,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            c = resolved;
        }
        List<Channel> list = new ArrayList<>();
        for (Channel x : heroItems) if (x.kind() == c.kind()) list.add(x);
        if (list.isEmpty()) list.add(c);
        Catalog.get().setPlaylist(list);
        openPlayer(list.indexOf(c));
    }


    void detailsHero(Channel c) {
        if (c.url == null || c.url.isEmpty()) {
            Channel resolved = resolveByKey(c.key());
            if (resolved == null) {
                pendingHeroKey = c.key();
                pendingHeroDetails = true;
                Toast.makeText(this, R.string.state_loading,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            c = resolved;
        }
        List<Channel> all = Catalog.get().all();
        int found = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).key().equals(c.key())) { found = i; break; }
        }
        if (found < 0) { playHero(c); return; }
        Catalog.get().setPlaylist(all);
        Intent di = new Intent(this, DetailActivity.class);
        di.putExtra("pos", found);
        startActivity(di);
    }
}
