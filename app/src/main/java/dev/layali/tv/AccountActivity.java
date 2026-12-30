package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Unified Account screen (owner-approved mockup nmwdhj-hsb-layali-lmwhwd,
 * implemented literally): ONE entry via the top R avatar (sources-status
 * ring), no Profile/Account/Search/Sources in the left rail. Profile
 * switch first (kids PIN preserved), then account info / security /
 * source status / sign-out. Source management stays in Settings only.
 * One plain purple background, floating icons/text, gold focus.
 */
public class AccountActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private LinearLayout profileRow;
    private TextView statusLine;
    private LinearLayout rightCol, leftCol, profileRowRef;
    private android.widget.ScrollView scrollRef;
    // Focus ladder state. Card order is snapshotted once in build():
    // deriving it from live child order is unsafe because any
    // bringToFront() on focus reorders a LinearLayout's children, so
    // the focused Settings card became the LAST child and Up jumped
    // to the bottom card instead of back to the profile row (owner
    // defect: Down to Settings, cannot return Up).
    private final java.util.List<View> rightCards = new java.util.ArrayList<>();
    private final java.util.List<View> leftCards = new java.util.ArrayList<>();
    private final java.util.List<View> profileItems = new java.util.ArrayList<>();
    private View lastProfileFocus; // profile item Down was pressed on
    private View profileReturnTarget; // current profile (rebuilt rows)
    private View lastCardFocus; // restored on resume (Back from Settings)
    private int lastRightIdx = -1, lastLeftIdx = -1;
    private boolean signedInAtBuild;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(AppNav.wrap(this, build(), AppNav.TAB_ACCOUNT));
    }

    @Override protected void onResume() {
        super.onResume();
        // Returning from Settings/Diagnostics must land back on the
        // card that opened it (then Up returns to the profile row);
        // only a fresh entry focuses the current profile.
        View restore = lastCardFocus;
        boolean restoreCard = restore != null && restore.isAttachedToWindow()
                && (restore.getParent() == rightCol
                    || restore.getParent() == leftCol);
        refreshProfiles(!restoreCard);
        if (restoreCard) restore.post(() -> restore.requestFocus());
        refreshStatus();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    /** R page focus ladder (owner defect): Down/Up move card by card
     *  inside the same column, profile row above the first card
     *  (Settings), Left/Right cross columns by language direction.
     *  Order comes from the build() snapshot, never live child order. */
    private java.util.List<View> scanCards(LinearLayout col) {
        java.util.List<View> out = new java.util.ArrayList<>();
        if (col == null) return out;
        for (int i = 0; i < col.getChildCount(); i++) {
            View v = col.getChildAt(i);
            if (v.isFocusable()) out.add(v);
        }
        return out;
    }
    private java.util.List<View> cardsOf(LinearLayout col) {
        if (col == rightCol && !rightCards.isEmpty())
            return new java.util.ArrayList<>(rightCards);
        if (col == leftCol && !leftCards.isEmpty())
            return new java.util.ArrayList<>(leftCards);
        return scanCards(col);
    }
    private boolean isFirstCard(View v) {
        if (v == null) return false;
        java.util.List<View> cards = v.getParent() == rightCol
                ? cardsOf(rightCol)
                : v.getParent() == leftCol ? cardsOf(leftCol) : null;
        return cards != null && !cards.isEmpty() && cards.get(0) == v;
    }
    boolean accountKey(android.view.KeyEvent e) {
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
        int code = e.getKeyCode();
        boolean up = code == android.view.KeyEvent.KEYCODE_DPAD_UP;
        boolean down = code == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        boolean left = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT;
        boolean right = code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!up && !down && !left && !right) return false;
        View focused = getCurrentFocus();
        if (focused == null) return false;
        // profile row: Down -> Settings (first card), Left/Right step
        // along the row (RTL Left = next, LTR Right = next), Up is
        // left to the top bar. Remember the item so Up from Settings
        // returns to this same profile, in both directions.
        if (profileRowRef != null && focused.getParent() == profileRowRef) {
            lastProfileFocus = focused;
            if (down) {
                java.util.List<View> cards = cardsOf(rightCol);
                if (!cards.isEmpty()) { focusCard(cards.get(0)); return true; }
                return true;
            }
            if (left || right) {
                int idx = profileItems.indexOf(focused);
                if (idx < 0) return false;
                int target = idx + TrustPolicy.posterDelta(
                        UiAdaptive.isRtl(this), left);
                if (target >= 0 && target < profileItems.size())
                    profileItems.get(target).requestFocus();
                return true; // stay at the row edge, never wrap/jump
            }
            return false;
        }
        LinearLayout col = focused.getParent() == rightCol ? rightCol
                : focused.getParent() == leftCol ? leftCol : null;
        if (col == null) return false;
        java.util.List<View> cards = cardsOf(col);
        int idx = cards.indexOf(focused);
        if (idx < 0) return false;
        if (col == rightCol) lastRightIdx = idx; else lastLeftIdx = idx;
        if (down || up) {
            int target = idx + (down ? 1 : -1);
            if (target >= 0 && target < cards.size()) {
                focusCard(cards.get(target)); return true;
            }
            if (up && idx == 0) {
                // Settings/first card -> back to the profile item the
                // user came down from (current profile as fallback).
                View back = lastProfileFocus;
                if (back == null || !back.isAttachedToWindow()
                        || back.getParent() != profileRowRef)
                    back = profileReturnTarget;
                if (back != null && back.isAttachedToWindow()) {
                    final View target2 = back;
                    target2.requestFocus();
                    if (scrollRef != null)
                        scrollRef.post(() -> scrollRef.scrollTo(0, 0));
                    return true;
                }
            }
            return true; // stop at column end, never jump randomly
        }
        // Cross column by visual direction: in RTL the first column
        // is visually right, so Left crosses to the second column;
        // in LTR the first column is visually left, so Right crosses.
        // posterDelta encodes exactly that, so both languages work.
        boolean forward = TrustPolicy.posterDelta(UiAdaptive.isRtl(this), left) > 0;
        LinearLayout other = col == rightCol ? leftCol : rightCol;
        boolean wantOther = (col == rightCol) == forward;
        if (!wantOther) return true; // outer edge: stay, no wrap
        java.util.List<View> oc = cardsOf(other);
        if (!oc.isEmpty()) {
            int remembered = other == rightCol ? lastRightIdx : lastLeftIdx;
            int target = remembered >= 0
                    ? Math.min(remembered, oc.size() - 1)
                    : Math.min(idx, oc.size() - 1);
            focusCard(oc.get(target));
        }
        return true;
    }
    private void focusCard(View v) {
        v.requestFocus();
        v.post(() -> {
            if (scrollRef == null) return;
            if (isFirstCard(v)) {
                // Settings/first card: pin the page top so the profile
                // row above it stays visible and the next Up press is
                // seen as "content above", not a jump to the top bar.
                scrollRef.scrollTo(0, 0);
                return;
            }
            int[] loc = new int[2]; v.getLocationOnScreen(loc);
            int[] sloc = new int[2]; scrollRef.getLocationOnScreen(sloc);
            int top = loc[1] - sloc[1];
            // Scroll only when the card is (partly) out of view, and
            // stop with the card above still visible for the Up step.
            if (top < dp(56)
                    || top + v.getHeight() > scrollRef.getHeight() - dp(16))
                scrollRef.smoothScrollBy(0, top - dp(90));
        });
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (accountKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    private LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(top);
        return p;
    }

    private View build() {
        try {
            StoreSession.putAccountPref("sb_app_version", getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        ScrollView sv = new ScrollView(this);
        Theme.applyBackground(sv);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        boolean phone = !UiAdaptive.isTV(this);
        col.setPadding(dp(phone ? 16 : 44), dp(phone ? 16 : 30), dp(phone ? 16 : 44), dp(26));
        scrollRef = sv;
        sv.addView(col, new ViewGroup.LayoutParams(MATCH, WRAP));

        // Header: الحساب gold + aggregate source status + clock
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Theme.text(this, getString(phone ? R.string.phone_nav_account
                : R.string.acct_title), phone ? 22 : 34, Theme.GOLD, true));
        statusLine = Theme.text(this, "", 15, Theme.MUTED, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(WRAP, WRAP);
        slp.setMarginStart(dp(22));
        head.addView(statusLine, slp);
        View spacer = new View(this);
        head.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView clock = Theme.text(this,
                PlayerFormats.timeFmt(System.currentTimeMillis()),
                15, Theme.MUTED, false);
        clock.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        head.addView(clock);
        col.addView(head);

        // Section 1: profile switch first
        col.addView(Theme.text(this, getString(R.string.acct_who), 19, Theme.TEXT, true), lp(24));
        col.addView(Theme.text(this,
                getString(R.string.acct_who_sub),
                13, Theme.MUTED, false), lp(4));
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        profileRow = new LinearLayout(this);
        profileRow.setOrientation(LinearLayout.HORIZONTAL);
        profileRow.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        profileRowRef = profileRow;
        hsv.addView(profileRow);
        col.addView(hsv, lp(14));

        // Two columns: right account+security, left sources+sign-out
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(phone ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        cols.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        // Focus lift (scale/elevation) must overflow neighbours
        // without bringToFront(), which reorders children and broke
        // the Up ladder. The ScrollView still clips to the viewport.
        col.setClipChildren(false);
        cols.setClipChildren(false);
        right.setClipChildren(false);
        left.setClipChildren(false);
        rightCol = right;
        cols.addView(right, phone ? new LinearLayout.LayoutParams(MATCH, WRAP) : new LinearLayout.LayoutParams(0, WRAP, 1f));
        View gap = new View(this);
        cols.addView(gap, new LinearLayout.LayoutParams(dp(phone ? 1 : 48), 1));
        leftCol = left;
        cols.addView(left, phone ? new LinearLayout.LayoutParams(MATCH, WRAP) : new LinearLayout.LayoutParams(0, WRAP, 1f));
        col.addView(cols, lp(10));

        // Settings entry (owner 2026-12-16): no Settings icon in the TV
        // top bar — it is a clear first entry inside the R/account page.
        right.addView(row(R.drawable.ic_nav_settings, getString(R.string.btn_settings),
                getString(R.string.acct_in_settings),
                v -> kidsGate(() -> startActivity(
                        new android.content.Intent(this, SettingsActivity.class)))));
        if (phone) {
            // Phone model (2026-12-23): sources, sync and settings
            // are all one tap from حسابي. Sync row is below; sources
            // get a direct row here on phone only (TV page keeps the
            // earlier owner rule: sources inside Settings, ring alerts).
            right.addView(row(R.drawable.ic_nav_sources,
                    getString(R.string.nav_sources),
                    getString(R.string.d_sources),
                    v -> kidsGate(() -> startActivity(
                            new android.content.Intent(this, SourcesActivity.class)))));
        }
        // Owner decision: diagnostics shortcut inside the circle page.
        right.addView(row(R.drawable.ic_nav_guide, getString(R.string.set_diag),
                getString(R.string.diag_run_check),
                v -> kidsGate(() -> startActivity(
                        new android.content.Intent(this, DiagActivity.class)))));
        right.addView(sectionTitle(getString(R.string.acct_info)));
        boolean in = SbSync.signedIn();
        signedInAtBuild = in;
        boolean tv = UiAdaptive.isTV(this);
        right.addView(row(R.drawable.ic_nav_profile, getString(R.string.acct_google),
                in ? getString(R.string.acct_linked_email, SbSync.accountEmail())
                   : getString(tv ? R.string.acct_not_linked_tv
                                  : R.string.acct_not_linked),
                v -> linkPress(false)));
        right.addView(row(R.drawable.ic_nav_guide, getString(R.string.acct_sync),
                in ? syncValue() : getString(tv ? R.string.acct_sync_off_tv
                                                 : R.string.acct_sync_off),
                v -> linkPress(true)));

        right.addView(row(R.drawable.ic_nav_account, getString(R.string.acct_e2e),
                in ? e2eValue() : getString(R.string.acct_e2e_guest),
                v -> { if (in) showE2e(); else toast(getString(R.string.acct_e2e_guest)); }));
        right.addView(sectionTitle(getString(R.string.acct_security)));
        right.addView(row(R.drawable.ic_nav_settings, getString(R.string.acct_kids_pin),
                kidsPinValue(),
                v -> startActivity(new android.content.Intent(this, ProfilesActivity.class))));
        right.addView(row(R.drawable.ic_nav_sources, getString(R.string.acct_pair_new), getString(R.string.acct_pair_code),
                v -> startActivity(new android.content.Intent(this, SbPairActivity.class))));
        right.addView(row(R.drawable.ic_nav_account, getString(R.string.acct_confirm_code), getString(R.string.acct_enter_code),
                v -> showConfirmCode()));
        right.addView(row(R.drawable.ic_nav_live, getString(R.string.acct_devices), in ? getString(R.string.acct_devices_both) : getString(R.string.acct_this_device),
                v -> { if (in) showDevices(); else toast(getString(R.string.acct_devices_signin)); }));
        right.addView(row(R.drawable.ic_nav_sources, getString(R.string.acct_export),
                getString(R.string.acct_export_sub), v -> showExportWarn()));
        right.addView(row(R.drawable.ic_nav_sources, getString(R.string.acct_import),
                getString(R.string.acct_import_sub), v -> pickBackup()));

        // Owner decision: sources are hidden from this page entirely;
        // management lives in Settings only. Ring keeps the alert.
        left.addView(sectionTitle(""));
        if (in) {
            View del = row(R.drawable.ic_nav_account,
                    getString(R.string.acct_delete_account),
                    getString(R.string.acct_delete_sub),
                    v -> showDeleteAccount());
            
            left.addView(del);
        }
        View out = row(R.drawable.ic_nav_account, getString(R.string.acct_sign_out), "",
                v -> showSignOutConfirm());
        
        left.addView(out);
        // Snapshot the ladder order now, before focus exists.
        rightCards.clear(); rightCards.addAll(scanCards(right));
        leftCards.clear(); leftCards.addAll(scanCards(left));
        return sv;
    }

    private TextView sectionTitle(String t) {
        TextView tv = Theme.text(this, t, 19, Theme.TEXT, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(20);
        tv.setLayoutParams(p);
        return tv;
    }

    /** R model 2 card grid (owner approved): every account entry is
     *  a black/gold card with floating icon, label and value; focus
     *  is literal 3D lift + gold stroke. Actions unchanged. */
    private View row(int icon, String label, String value,
                     View.OnClickListener click) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        android.graphics.drawable.GradientDrawable bgd =
                new android.graphics.drawable.GradientDrawable();
        bgd.setColor(DesignTokens.COLOR_FF12071F);
        bgd.setCornerRadius(dp(14));
        bgd.setStroke(0, DesignTokens.COLOR_0012071F); // no gold frame (owner)
        card.setBackground(bgd);
        android.widget.ImageView iv = Theme.icon(this, icon, 26, Theme.GOLD);
        card.addView(iv, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.setMarginStart(dp(12));
        card.addView(texts, tlp);
        TextView t = Theme.text(this, label, 16, Theme.TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        if (value != null && !value.isEmpty()) {
            TextView v = Theme.text(this, value, 12, Theme.MUTED, false);
            v.setSingleLine(true);
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(v);
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(8);
        card.setLayoutParams(clp);
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnClickListener(click);
        card.setOnFocusChangeListener((view, has) -> {
            android.graphics.drawable.GradientDrawable d =
                    new android.graphics.drawable.GradientDrawable();
            d.setColor(has ? DesignTokens.COLOR_FF211C10 : DesignTokens.COLOR_FF12071F);
            d.setCornerRadius(dp(14));
            d.setStroke(0, DesignTokens.COLOR_0012071F); // focus = gold title + lift, no frame
            view.setBackground(d);
            t.setTextColor(has ? Theme.GOLD : Theme.TEXT);
            view.setElevation(has ? dp(24) : 0f);
            view.animate().cancel();
            // NO bringToFront(): it moves the focused card to the end
            // of its column, corrupting ladder order (the owner
            // defect). Elevation/translationZ already lift it.
            if (has && (view.getParent() == rightCol
                    || view.getParent() == leftCol)) {
                lastCardFocus = view;
                java.util.List<View> cards = cardsOf(
                        view.getParent() == rightCol ? rightCol : leftCol);
                int idx = cards.indexOf(view);
                if (idx >= 0) {
                    if (view.getParent() == rightCol) lastRightIdx = idx;
                    else lastLeftIdx = idx;
                }
                if (isFirstCard(view) && scrollRef != null)
                    scrollRef.post(() -> scrollRef.scrollTo(0, 0));
            }
            view.animate().scaleX(has ? 1.04f : 1f).scaleY(has ? 1.04f : 1f)
                    .translationY(has ? -dp(5) : 0f)
                    .translationZ(has ? dp(28) : 0f)
                    .setDuration(Theme.FOCUS_MS).start();
        });
        return card;
    }

    private String syncValue() {
        long at = SbSync.lastSyncAt();
        if (at <= 0) return getString(R.string.acct_sync_on_pending);
        return getString(R.string.acct_last_sync, PlayerFormats.timeFmt(at));
    }

    private String kidsPinValue() {
        try {
            for (StoreProfiles.ProfileInfo p : StoreProfiles.profiles())
                if (p.kids) return StorePins.profileHasPin(p.id) ? getString(R.string.acct_on) : getString(R.string.acct_off);
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        return getString(R.string.acct_no_kids);
    }

    private void refreshStatus() {
        // Sources hidden from the circle page (owner decision): the
        // header carries no source status text; the ring is the alert.
        if (statusLine != null) statusLine.setText("");
    }

    /** Profile-item focus: same gold name/edge + 3D lift as
     *  Theme.focusFxRing but WITHOUT bringToFront(), which reordered
     *  the profile row on every focus pass. */
    private void profileFocusFx(final View item, final GoldenRingView ring,
                                final TextView nm) {
        item.setFocusable(true);
        item.setClickable(true);
        if (ring != null) ring.setActive(false);
        item.setOnFocusChangeListener((view, has) -> {
            if (ring != null) ring.setActive(false);
            nm.setTextColor(has ? Theme.GOLD : Theme.MUTED);
            if (has) {
                android.graphics.drawable.GradientDrawable edge =
                        new android.graphics.drawable.GradientDrawable();
                edge.setColor(DesignTokens.COLOR_0012071F);
                edge.setCornerRadius(dp(14));
                edge.setStroke(0, DesignTokens.COLOR_0012071F); // no gold frame (owner)
                view.setForeground(null);
                lastProfileFocus = view;
                lastCardFocus = null;
            } else {
                view.setForeground(null);
            }
            view.setElevation(has ? dp(28) : 0f);
            view.animate().cancel();
            view.animate().scaleX(has ? 1.10f : 1f)
                    .scaleY(has ? 1.10f : 1f)
                    .translationY(has ? -dp(8) : 0f)
                    .translationZ(has ? dp(32) : 0f)
                    .setDuration(Theme.FOCUS_MS)
                    .setInterpolator(
                            new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
        });
    }

    private void refreshProfiles(boolean focusCurrent) {
        if (profileRow == null) return;
        profileRow.removeAllViews();
        profileItems.clear();
        List<StoreProfiles.ProfileInfo> list = StoreProfiles.profiles();
        View currentItem = null;
        for (final StoreProfiles.ProfileInfo p : list) {
            boolean cur = p.id == StoreProfiles.currentProfileId();
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setFocusable(true);
            item.setClickable(true);
            FrameLayout wrap = new FrameLayout(this);
            wrap.setClipChildren(false);
            TextView av = Theme.text(this, Channel.initialsOf(p.name), 30, Theme.GOLD, true);
            av.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(p.color != 0 ? p.color : DesignTokens.COLOR_FF3A2E14);
            av.setBackground(bg);
            int avS = UiAdaptive.isTV(this) ? 84 : 64;
            wrap.addView(av, new FrameLayout.LayoutParams(dp(avS), dp(avS), Gravity.CENTER));
            GoldenRingView ring = new GoldenRingView(this);
            int ringS = UiAdaptive.isTV(this) ? 98 : 76;
            FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(dp(ringS), dp(ringS), Gravity.CENTER);
            wrap.addView(ring, rlp);
            item.addView(wrap, new LinearLayout.LayoutParams(dp(ringS), dp(ringS)));
            TextView nm = Theme.text(this, ProfilesActivity.displayName(this, p.name), 16, Theme.MUTED, true);
            nm.setGravity(Gravity.CENTER);
            item.addView(nm);
            TextView tag = Theme.text(this, cur ? getString(R.string.acct_current) : (p.kids ? "PIN" : ""),
                    12, cur ? Theme.GOLD : Theme.MUTED, cur);
            tag.setGravity(Gravity.CENTER);
            item.addView(tag);
            profileFocusFx(item, ring, nm);
            item.setOnClickListener(v -> switchTo(p));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(WRAP, WRAP);
            ilp.setMarginEnd(dp(30));
            profileRow.addView(item, ilp);
            profileItems.add(item);
            if (cur) currentItem = item;
        }
        // Add profile (existing form preserved in ProfilesActivity)
        LinearLayout add = new LinearLayout(this);
        add.setOrientation(LinearLayout.VERTICAL);
        add.setGravity(Gravity.CENTER_HORIZONTAL);
        add.setFocusable(true);
        add.setClickable(true);
        TextView plus = Theme.text(this, "+", 36, Theme.MUTED, false);
        plus.setGravity(Gravity.CENTER);
        GradientDrawable dash = new GradientDrawable();
        dash.setShape(GradientDrawable.OVAL);
        dash.setColor(DesignTokens.COLOR_0012071F);
        dash.setStroke(dp(2), DesignTokens.COLOR_73C0851E);
        plus.setBackground(dash);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setClipChildren(false);
        int avS2 = UiAdaptive.isTV(this) ? 84 : 64;
        wrap.addView(plus, new FrameLayout.LayoutParams(dp(avS2), dp(avS2), Gravity.CENTER));
        GoldenRingView ring = new GoldenRingView(this);
        int ringS2 = UiAdaptive.isTV(this) ? 98 : 76;
        wrap.addView(ring, new FrameLayout.LayoutParams(dp(ringS2), dp(ringS2), Gravity.CENTER));
        add.addView(wrap, new LinearLayout.LayoutParams(dp(ringS2), dp(ringS2)));
        TextView nm = Theme.text(this, getString(R.string.acct_add), 16, Theme.MUTED, true);
        nm.setGravity(Gravity.CENTER);
        add.addView(nm);
        add.addView(Theme.text(this, "", 12, Theme.MUTED, false));
        profileFocusFx(add, ring, nm);
        add.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, ProfilesActivity.class)));
        profileRow.addView(add);
        profileItems.add(add);
        profileReturnTarget = currentItem != null ? currentItem : add;
        lastProfileFocus = profileReturnTarget;
        if (focusCurrent && currentItem != null) {
            final View target = currentItem;
            profileRow.post(() -> target.requestFocus());
        }
    }

    /** Owner decision: PIN lock for the kids profile only — Settings
     *  and Diagnostics ask the kids PIN while a kids profile is active;
     *  every other profile opens directly. */
    private void kidsGate(Runnable action) {
        if (!StorePins.isKidsProfile() || !StorePins.profileHasPin(StoreProfiles.currentProfileId())) {
            action.run();
            return;
        }
        final int pid = StoreProfiles.currentProfileId();
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(30), dp(26), dp(30), dp(26));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.acct_kids_pin), 28, Theme.GOLD, true));
        final EditText pin = Theme.field(this, "\u2022\u2022\u2022\u2022", Theme.INPUT_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        pin.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(220), WRAP);
        plp.topMargin = dp(14);
        panel.addView(pin, plp);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = Theme.pill(this, getString(R.string.acct_cancel), false);
        TextView ok = Theme.pill(this, getString(R.string.acct_confirm), true);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        olp.setMarginStart(dp(14));
        btns.addView(ok, olp);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.topMargin = dp(18);
        panel.addView(btns, blp);
        cancel.setOnClickListener(v -> d.dismiss());
        ok.setOnClickListener(v -> {
            if (StorePins.verifyPin(pid, pin.getText().toString())) {
                d.dismiss();
                action.run();
            } else {
                toast(getString(R.string.profile_pin_wrong));
                pin.setText("");
            }
        });
        showDialog(d, panel);
        pin.requestFocus();
    }

    private void switchTo(StoreProfiles.ProfileInfo p) {
        if (p.id == StoreProfiles.currentProfileId()) return;
        if (StorePins.profileHasPin(p.id)) {
            showPin(p);
            return;
        }
        StoreProfiles.setCurrentProfile(p.id);
        toast(getString(R.string.acct_switched_to, p.name));
        refreshProfiles(true);
    }

    private void showPin(final StoreProfiles.ProfileInfo p) {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(30), dp(26), dp(30), dp(26));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.acct_kids_pin), 28, Theme.GOLD, true));
        TextView sub = Theme.text(this, getString(R.string.acct_pin_sub),
                15, Theme.MUTED, false);
        sub.setPadding(0, dp(10), 0, dp(14));
        panel.addView(sub);
        final EditText pin = Theme.field(this, "••••", Theme.INPUT_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        pin.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        panel.addView(pin, new LinearLayout.LayoutParams(dp(220), WRAP));
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = Theme.pill(this, getString(R.string.acct_cancel), false);
        TextView ok = Theme.pill(this, getString(R.string.acct_confirm), true);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        olp.setMarginStart(dp(14));
        btns.addView(ok, olp);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.topMargin = dp(18);
        panel.addView(btns, blp);
        cancel.setOnClickListener(v -> d.dismiss());
        ok.setOnClickListener(v -> {
            if (StorePins.verifyPin(p.id, pin.getText().toString())) {
                d.dismiss();
                StoreProfiles.setCurrentProfile(p.id);
                toast(getString(R.string.acct_switched_kids));
                refreshProfiles(true);
            } else {
                toast(getString(R.string.profile_pin_wrong));
                pin.setText("");
            }
        });
        showDialog(d, panel);
        pin.requestFocus();
    }

    private void showConfirmCode() {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(30), dp(26), dp(30), dp(26));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.sb_confirm_title), 20, Theme.GOLD, true));
        final EditText code = Theme.field(this, getString(R.string.sb_confirm_hint),
                android.text.InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(14);
        panel.addView(code, clp);
        TextView ok = Theme.pill(this, getString(R.string.sb_confirm_btn), true);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(MATCH, WRAP);
        olp.topMargin = dp(16);
        panel.addView(ok, olp);
        ok.setOnClickListener(v -> SbSync.confirmPairing(code.getText().toString(), (good, msg) -> {
            toast(SbMessages.describe(this, msg));
            if (good) d.dismiss();
        }));
        showDialog(d, panel);
        code.requestFocus();
    }


    // ---- end-to-end sync (v1.105; off by default, user-activated) ----

    private String e2eValue() {
        switch (SbSync.e2eState()) {
            case SyncKeyPolicy.MODE_L2:
                return getString(R.string.acct_e2e_on);
            case SyncKeyPolicy.NEEDS_UNLOCK:
                return getString(R.string.acct_e2e_locked);
            case SyncKeyPolicy.NEEDS_ACTIVATION:
                return getString(R.string.acct_e2e_new);
            default:
                return getString(R.string.acct_e2e_plain);
        }
    }

    private void showE2e() {
        int st = SbSync.e2eState();
        if (st == SyncKeyPolicy.MODE_L2) showE2eOn();
        else if (st == SyncKeyPolicy.NEEDS_UNLOCK) showE2eUnlock();
        else showE2eEnable();
    }

    private LinearLayout e2ePanel(Dialog d, String title, String body) {
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(30), dp(26), dp(30), dp(26));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, title, 22, Theme.GOLD, true));
        TextView sub = Theme.text(this, body, 15, Theme.MUTED, false);
        sub.setPadding(0, dp(12), 0, dp(16));
        panel.addView(sub);
        return panel;
    }

    private TextView e2ePill(LinearLayout panel, String label, boolean primary) {
        TextView b = Theme.pill(this, label, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(10);
        panel.addView(b, lp);
        return b;
    }

    private void showE2eEnable() {
        final Dialog d = new Dialog(this);
        LinearLayout panel = e2ePanel(d, getString(R.string.e2e_title),
                getString(R.string.e2e_enable_body));
        TextView go = e2ePill(panel, getString(R.string.e2e_enable), true);
        TextView cancel = e2ePill(panel, getString(R.string.acct_cancel), false);
        go.setOnClickListener(v -> { d.dismiss(); showE2eCode(false); });
        cancel.setOnClickListener(v -> d.dismiss());
        showDialog(d, panel);
        go.requestFocus();
    }

    /** Mandatory code display BEFORE any l2 write: activation/rotation
     *  commits only from the explicit "I saved the code" button. */
    private void showE2eCode(final boolean rotation) {
        final String code = SbSync.e2eBegin(rotation);
        if (code == null) { toast(getString(R.string.e2e_activate_failed)); return; }
        final Dialog d = new Dialog(this);
        LinearLayout panel = e2ePanel(d, getString(R.string.e2e_code_title),
                getString(rotation ? R.string.e2e_rotate_body
                        : R.string.e2e_code_body));
        TextView codeView = Theme.text(this, code, 24, Theme.GOLD, true);
        codeView.setGravity(Gravity.CENTER);
        codeView.setTextDirection(View.TEXT_DIRECTION_LTR);
        codeView.setPadding(0, dp(8), 0, dp(8));
        panel.addView(codeView);
        TextView copy = e2ePill(panel, getString(R.string.e2e_copy), false);
        TextView saved = e2ePill(panel, getString(rotation
                ? R.string.e2e_rotate_saved : R.string.e2e_code_saved), true);
        TextView cancel = e2ePill(panel, getString(R.string.acct_cancel), false);
        copy.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(
                    android.content.ClipData.newPlainText("layali", code));
            toast(getString(R.string.e2e_copied));
        });
        saved.setOnClickListener(v -> SbSync.e2eCommit(rotation, (ok, msg) -> {
            if (ok) {
                d.dismiss();
                toast(SbMessages.describe(this, msg));
                recreate();
            } else if ("e2e_already_exists".equals(msg)
                    || "e2e_race_lost".equals(msg)) {
                d.dismiss();
                toast(getString(R.string.e2e_exists));
                recreate();
            } else if ("e2e_key_fetch_failed".equals(msg)) {
                // Server table layali_account_keys not created yet: say so honestly.
                toast(getString(R.string.e2e_not_ready));
            } else {
                toast(getString(R.string.e2e_activate_failed));
            }
        }));
        cancel.setOnClickListener(v -> {
            SbSync.e2eCancelPending();
            d.dismiss();
        });
        d.setOnCancelListener(x -> SbSync.e2eCancelPending());
        showDialog(d, panel);
        saved.requestFocus();
    }

    private void showE2eUnlock() {
        final Dialog d = new Dialog(this);
        LinearLayout panel = e2ePanel(d, getString(R.string.e2e_unlock_title),
                getString(R.string.e2e_unlock_body));
        final EditText code = Theme.field(this,
                getString(R.string.e2e_unlock_hint),
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        code.setTextDirection(View.TEXT_DIRECTION_LTR);
        panel.addView(code, new LinearLayout.LayoutParams(MATCH, WRAP));
        TextView ok = e2ePill(panel, getString(R.string.e2e_unlock_ok), true);
        TextView cancel = e2ePill(panel, getString(R.string.acct_cancel), false);
        ok.setOnClickListener(v -> SbSync.e2eUnlock(
                code.getText().toString(), (good, msg) -> {
                    if (good) {
                        d.dismiss();
                        toast(getString(R.string.e2e_unlocked));
                        recreate();
                    } else if ("e2e_key_fetch_failed".equals(msg)) {
                        toast(getString(R.string.e2e_not_ready));
                    } else {
                        toast(getString("e2e_wrong_code".equals(msg)
                                || "e2e_bad_code".equals(msg)
                                ? R.string.e2e_bad_code
                                : R.string.e2e_activate_failed));
                    }
                }));
        cancel.setOnClickListener(v -> d.dismiss());
        showDialog(d, panel);
        code.requestFocus();
    }

    private void showE2eOn() {
        final Dialog d = new Dialog(this);
        LinearLayout panel = e2ePanel(d, getString(R.string.e2e_title),
                getString(R.string.e2e_on_body));
        TextView show = e2ePill(panel, getString(R.string.e2e_show_code), false);
        TextView reenc = e2ePill(panel, getString(R.string.e2e_reencrypt), false);
        TextView off = e2ePill(panel, getString(R.string.e2e_disable), false);
        TextView cancel = e2ePill(panel, getString(R.string.acct_cancel), true);
        show.setOnClickListener(v -> {
            String code = SbSync.e2eRecoveryCode();
            toast(code.isEmpty() ? getString(R.string.e2e_code_missing) : code);
        });
        reenc.setOnClickListener(v -> {
            SbSync.e2eReencrypt();
            toast(getString(R.string.e2e_reencrypt_queued));
            d.dismiss();
        });
        off.setOnClickListener(v -> {
            SbSync.e2eDisable();
            toast(getString(R.string.e2e_disabled));
            d.dismiss();
            recreate();
        });
        cancel.setOnClickListener(v -> d.dismiss());
        showDialog(d, panel);
        cancel.requestFocus();
    }

    private void showSignOutConfirm() {
        if (!SbSync.signedIn()) { toast(getString(R.string.acct_guest_no_account)); return; }
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(34), dp(28), dp(34), dp(28));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.acct_sign_out_q), 28, Theme.GOLD, true));
        TextView sub = Theme.text(this,
                getString(R.string.acct_sign_out_sub),
                15, Theme.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(12), 0, dp(20));
        panel.addView(sub);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = Theme.pill(this, getString(R.string.acct_cancel), false);
        TextView out = Theme.pill(this, getString(R.string.acct_sign_out), false);
        out.setTextColor(DesignTokens.COLOR_FFFF5A5A);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        olp.setMarginStart(dp(20));
        btns.addView(out, olp);
        panel.addView(btns, new LinearLayout.LayoutParams(MATCH, WRAP));
        cancel.setOnClickListener(v -> d.dismiss());
        out.setOnClickListener(v -> {
            SbSync.signOut();
            d.dismiss();
            toast(getString(R.string.acct_signed_out));
            recreate();
        });
        showDialog(d, panel);
        cancel.requestFocus();
    }


    // ---- devices / backup / delete account (v1.44) ----

    private void showDevices() {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(30), dp(26), dp(30), dp(26));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.acct_devices),
                22, Theme.GOLD, true));
        final TextView body = Theme.text(this,
                getString(R.string.acct_devices_loading), 15, Theme.MUTED, false);
        body.setPadding(0, dp(14), 0, dp(14));
        panel.addView(body);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        panel.addView(list);
        TextView close = Theme.pill(this, getString(R.string.acct_cancel), true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(16);
        panel.addView(close, clp);
        close.setOnClickListener(v -> d.dismiss());
        showDialog(d, panel);
        SbSync.fetchDevices((activated, devices) -> {
            if (!activated) {
                body.setText(getString(R.string.acct_not_activated));
                return;
            }
            if (devices.isEmpty()) {
                body.setText(getString(R.string.acct_devices_none));
                return;
            }
            body.setVisibility(View.GONE);
            for (final SbSync.DeviceInfo dev : devices) {
                String label = (dev.name.isEmpty() ? dev.kind : dev.name)
                        + "  ·  " + dev.kind
                        + (dev.thisDevice
                            ? "  ·  " + getString(R.string.acct_device_this) : "")
                        + (dev.revokedAt.isEmpty() ? ""
                            : "  ·  " + getString(R.string.acct_device_revoke));
                View r = row(R.drawable.ic_nav_live, label,
                        dev.thisDevice || !dev.revokedAt.isEmpty() ? ""
                                : getString(R.string.acct_device_revoke),
                        v -> {
                            if (dev.thisDevice || !dev.revokedAt.isEmpty()) return;
                            SbSync.revokeDevice(dev.id, (ok, msg) -> {
                                toast(ok ? getString(R.string.acct_device_revoked)
                                        : getString(R.string.acct_not_activated));
                                if (ok) {
                                    d.dismiss();
                                    // Revoked device may hold the old
                                    // DEK: rotate behind a mandatory
                                    // new recovery-code display.
                                    if (SbSync.e2eEnabled()) showE2eCode(true);
                                    else showDevices();
                                }
                            });
                        });
                list.addView(r);
            }
        });
    }

    private void showExportWarn() {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(34), dp(28), dp(34), dp(28));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.acct_export),
                24, Theme.GOLD, true));
        TextView sub = Theme.text(this, getString(R.string.acct_export_warn),
                15, Theme.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(12), 0, dp(20));
        panel.addView(sub);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = Theme.pill(this, getString(R.string.acct_cancel), false);
        TextView ok = Theme.pill(this, getString(R.string.acct_export), true);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        olp.setMarginStart(dp(20));
        btns.addView(ok, olp);
        panel.addView(btns, new LinearLayout.LayoutParams(MATCH, WRAP));
        cancel.setOnClickListener(v -> d.dismiss());
        ok.setOnClickListener(v -> { d.dismiss(); exportBackup(); });
        showDialog(d, panel);
        cancel.requestFocus();
    }

    private void exportBackup() {
        new Thread(() -> {
            String json = SbSync.exportBackupJson();
            runOnUiThread(() -> {
                if (json == null) { toast(getString(R.string.acct_import_failed)); return; }
                try {
                    java.io.File dir = new java.io.File(getCacheDir(), "backup");
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss",
                            Locale.US).format(new Date());
                    java.io.File f = new java.io.File(dir,
                            "layali-backup-" + stamp + ".json");
                    try (java.io.FileOutputStream o =
                                 new java.io.FileOutputStream(f)) {
                        o.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    android.net.Uri uri = androidx.core.content.FileProvider
                            .getUriForFile(this, "dev.layali.tv.fileprovider", f);
                    android.content.Intent i =
                            new android.content.Intent(android.content.Intent.ACTION_SEND);
                    i.setType("application/json");
                    i.putExtra(android.content.Intent.EXTRA_SUBJECT,
                            "Layali backup");
                    i.putExtra(android.content.Intent.EXTRA_STREAM, uri);
                    i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(android.content.Intent.createChooser(i,
                            getString(R.string.acct_export)));
                } catch (Exception e) {
                    toast(getString(R.string.acct_import_failed));
                }
            });
        }).start();
    }

    private static final int REQ_IMPORT = 4401;

    private void pickBackup() {
        try {
            android.content.Intent i =
                    new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT);
        } catch (Exception e) {
            toast(getString(R.string.acct_import_failed));
        }
    }

    @Override protected void onActivityResult(int req, int res,
                                              android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_IMPORT || res != RESULT_OK || data == null
                || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        new Thread(() -> {
            String text = null;
            try (java.io.InputStream in =
                         getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    java.io.ByteArrayOutputStream bos =
                            new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                    text = new String(bos.toByteArray(),
                            java.nio.charset.StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
            final boolean ok = text != null && SbSync.importBackupJson(text);
            runOnUiThread(() -> {
                toast(getString(ok ? R.string.acct_import_done
                        : R.string.acct_import_failed));
                if (ok) {
                    CatalogSources.refresh(this, "");
                    recreate();
                }
            });
        }).start();
    }

    private void showDeleteAccount() {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(34), dp(28), dp(34), dp(28));
        Theme.applyBackground(panel);
        panel.addView(Theme.text(this, getString(R.string.acct_delete_q),
                24, Theme.GOLD, true));
        TextView sub = Theme.text(this, getString(R.string.acct_delete_warn),
                15, Theme.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(12), 0, dp(20));
        panel.addView(sub);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = Theme.pill(this, getString(R.string.acct_cancel), false);
        TextView del = Theme.pill(this,
                getString(R.string.acct_delete_account), false);
        del.setTextColor(DesignTokens.COLOR_FFFF5A5A);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        olp.setMarginStart(dp(20));
        btns.addView(del, olp);
        panel.addView(btns, new LinearLayout.LayoutParams(MATCH, WRAP));
        cancel.setOnClickListener(v -> d.dismiss());
        del.setOnClickListener(v -> SbSync.deleteAccount((ok, msg) -> {
            d.dismiss();
            if (ok) {
                toast(getString(R.string.acct_delete_done));
                recreate();
            } else {
                toast(getString(R.string.acct_not_activated));
            }
        }));
        showDialog(d, panel);
        cancel.requestFocus();
    }

    private void showDialog(Dialog d, View panel) {
        d.setContentView(panel);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(DesignTokens.COLOR_FF2A164D));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * (UiAdaptive.isTV(this) ? 0.62f : 0.92f)), WRAP);
            w.setGravity(Gravity.CENTER);
        }
        d.show();
    }

    /** Google/sync row press: TV pairs by code, phone uses browser. */
    private void linkPress(boolean syncRow) {
        switch (SbPairing.linkAction(UiAdaptive.isTV(this),
                SbSync.signedIn(), syncRow)) {
            case PAIR:
                startActivity(new android.content.Intent(
                        this, SbPairActivity.class));
                break;
            case BROWSER: SbSync.signInBrowser(this); break;
            case SYNC: doSync(); break;
            default: toast(getString(R.string.acct_google_linked));
        }
    }

    private void doSync() {
        SbSync.syncNow((ok, msg) -> {
            toast(SbMessages.describe(this, msg));
            if (ok && SbSync.lastSyncChanged()) CatalogSources.refresh(this, "");
            recreate();
        });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
