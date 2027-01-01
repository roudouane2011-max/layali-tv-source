package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.ViewModelStore;
import androidx.lifecycle.ViewModelStoreOwner;
import androidx.lifecycle.ViewTreeLifecycleOwner;
import androidx.lifecycle.ViewTreeViewModelStoreOwner;
import androidx.savedstate.SavedStateRegistry;
import androidx.savedstate.SavedStateRegistryController;
import androidx.savedstate.SavedStateRegistryOwner;
import androidx.savedstate.ViewTreeSavedStateRegistryOwner;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.settings.SettingsComposeKt;

/** Settings FULL GRID (owner-approved model nmwdhj-ddt-layali-lmmtly,
 *  2026-12-15): every setting visible in one large floating grid
 *  (4 columns on TV), big icon + name + value, NO tile backgrounds,
 *  NO categories hiding content. Gold icon+name+value on focus with a
 *  golden ring around the icon. Arrows move, OK changes/opens.
 *  No Account/Profiles cells (behind top R), Diagnostics merged one
 *  cell, app language / subtitle size / clear cache / about included.
 *  The 27 model cells come first in model order; pre-existing real
 *  settings the model omitted (buffer, subtitle font/sources, hide
 *  unavailable, display mode, stream-health page) follow so no working
 *  feature is lost. */
public class SettingsActivity extends LayaliActivity
        implements LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    // Compose proof page (v1.108): plain Activity hosts ComposeView,
    // so it supplies the lifecycle/saved-state/viewmodel owners itself.
    private final LifecycleRegistry lifecycleRegistry = new LifecycleRegistry(this);
    private final SavedStateRegistryController savedStateController =
            SavedStateRegistryController.create(this);
    private final ViewModelStore viewModelStore = new ViewModelStore();
    @Override public Lifecycle getLifecycle() { return lifecycleRegistry; }
    @Override public SavedStateRegistry getSavedStateRegistry() {
        return savedStateController.getSavedStateRegistry();
    }
    @Override public ViewModelStore getViewModelStore() { return viewModelStore; }
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** Shared by the classic page and the Compose proof page so the
     *  two renderings can never drift in cells, order or actions. */
    public static final class Cell {
        public int icon, name, desc, group, color;
        public String key; public int def;
        public String[] values; public String fixedValue;
        public Runnable action; public String tag;
        Cell(int icon, int name, int desc, int group, int color) {
            this.icon = icon; this.name = name; this.desc = desc;
            this.group = group; this.color = color;
        }
    }

    private final List<View> focusables = new ArrayList<>();
    private TextView detail;
    private int focusIdx = 0;
    private boolean about;
    // Focus ladder state: cells are focusables[0..cellCount), the
    // Back pill is focusables[cellCount] (About: links then Back).
    // Explicit ladder below replaces geometric focus search, which
    // could jump rows/columns or strand focus on the Back pill.
    private int cellCount = 0;
    private int gridCols = 4;
    private int lastCellIdx = 0;
    private int lastAboutIdx = 0;
    private int preAboutFocusIdx = -1;

    private int dp(float v) { return Theme.dp(this, v); }
    private boolean tv() { return UiAdaptive.isTV(this); }
    private String s(int r) { return getString(r); }
    private String[] vs(int... rs) { String[] o = new String[rs.length]; for (int i = 0; i < rs.length; i++) o[i] = s(rs[i]); return o; }

    @Override protected void onCreate(Bundle b) {
        savedStateController.performRestore(b);
        super.onCreate(b);
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        if (b != null) { focusIdx = b.getInt("focusIdx", 0); about = b.getBoolean("about", false); }
        if (!StoreSettings.hasSetting("hidebad")) StoreSettings.putSetting("hidebad", 1);
        if (!StoreSettings.hasSetting("telemetry")) StoreSettings.putSetting("telemetry", 0);
        render();
    }

    @Override protected void onStart() {
        super.onStart();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START);
    }
    @Override protected void onPause() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE);
        super.onPause();
    }
    @Override protected void onStop() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP);
        super.onStop();
    }
    @Override protected void onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY);
        viewModelStore.clear();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        savedStateController.performSave(b);
        super.onSaveInstanceState(b);
        b.putInt("focusIdx", focusIdx);
        b.putBoolean("about", about);
    }

    @Override protected void onResume() {
        super.onResume();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME);
        if (!about) render();
    }

    @Override public void onBackPressed() {
        if (about) {
            about = false;
            if (preAboutFocusIdx >= 0) focusIdx = preAboutFocusIdx;
            render();
        } else super.onBackPressed();
    }

    /** Settings focus ladder: Down/Up move one grid row (TV 4 cols,
     *  phone 1 col), Left/Right step visually within the row (RTL
     *  Left = next cell, LTR Right = next cell), Down from the last
     *  row lands on Back, Up from Back returns to the cell the user
     *  came from. Up from the first row is left to the top bar.
     *  Edges stay put: no wrap, no geometric jump, no trap. */
    private boolean settingsKey(android.view.KeyEvent e) {
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
        int code = e.getKeyCode();
        boolean up = code == android.view.KeyEvent.KEYCODE_DPAD_UP;
        boolean down = code == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        boolean left = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT;
        boolean right = code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!up && !down && !left && !right) return false;
        View focused = getCurrentFocus();
        int idx = focused == null ? -1 : focusables.indexOf(focused);
        if (idx < 0) return false;
        int backIdx = focusables.size() - 1;
        if (about) {
            if (idx < backIdx) { // contact links row
                if (down) return moveFocus(backIdx);
                if (left || right) {
                    int target = idx + TrustPolicy.posterDelta(
                            UiAdaptive.isRtl(this), left);
                    if (target >= 0 && target < backIdx)
                        return moveFocus(target);
                    return true;
                }
                return false; // Up: top bar / default
            }
            if (up) return moveFocus(Math.min(lastAboutIdx,
                    Math.max(0, backIdx - 1)));
            return true; // Back pill edge: stay
        }
        if (idx >= cellCount) { // Back pill
            if (up && cellCount > 0)
                return moveFocus(Math.min(lastCellIdx, cellCount - 1));
            return true;
        }
        lastCellIdx = idx;
        if (down) {
            int target = idx + gridCols;
            return moveFocus(target < cellCount ? target : backIdx);
        }
        if (up) {
            if (idx < gridCols) return false; // first row: top bar
            return moveFocus(idx - gridCols);
        }
        if (gridCols == 1) return true; // phone list: no sideways jump
        int target = idx + TrustPolicy.posterDelta(
                UiAdaptive.isRtl(this), left);
        if (target < 0 || target >= cellCount
                || target / gridCols != idx / gridCols)
            return true; // row edge: stay, never wrap to next row
        return moveFocus(target);
    }
    private boolean moveFocus(int idx) {
        if (idx < 0 || idx >= focusables.size()) return true;
        focusIdx = idx;
        if (!about && idx < cellCount) lastCellIdx = idx;
        if (about && idx < focusables.size() - 1) lastAboutIdx = idx;
        focusables.get(idx).requestFocus();
        return true;
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (!composeActive() && settingsKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    private List<Cell> cells() {
        List<Cell> out = new ArrayList<>();
        int G0 = R.string.set_cat_playback, G1 = R.string.set_cat_audio,
            G2 = R.string.set_cat_content, G3 = R.string.set_cat_sources,
            G4 = R.string.set_cat_system;
        // ---- model 27, in model order ----
        // Diagnostics pinned FIRST (owner 2026-12-17 could not find it
        // buried at cell 23 / TV grid row 6): TV row 1, phone first row,
        // initial focus. One merged entry only, group stays System.
        out.add(act(R.drawable.ic_nav_diag, R.string.set_diag, R.string.d_diag, G4, DesignTokens.COLOR_FF6EE7B7,
                s(R.string.v_open), () -> startActivity(new Intent(this, DiagActivity.class))));
        out.add(val(R.drawable.ic_set_speed, R.string.m_quality, R.string.d_abr, G0, DesignTokens.COLOR_FFF7CE6E,
                "quality", 0, new String[]{s(R.string.val_auto), "1080p", "720p", "480p"}));
        out.add(val(R.drawable.ic_set_fit, R.string.m_ratio, R.string.d_screen, G0, DesignTokens.COLOR_FFDAA744,
                "screenmode", 0, vs(R.string.screen_fit, R.string.screen_fill, R.string.screen_stretch)));
        out.add(val(R.drawable.ic_refresh, R.string.m_resume, R.string.d_resume, G0, DesignTokens.COLOR_FFFDA4AF,
                "resume", 0, vs(R.string.v_resume, R.string.v_start, R.string.v_ask)));
        out.add(val(R.drawable.ic_play, R.string.m_nextep, R.string.d_nextep, G0, DesignTokens.COLOR_FF6EE7B7,
                "nextep", 0, vs(R.string.val_on, R.string.val_off)));
        out.add(val(R.drawable.ic_set_pulse, R.string.m_sleep, R.string.d_sleep, G0, DesignTokens.COLOR_FFF59E0B,
                "sleepdef", 0, new String[]{s(R.string.val_off), "15", "30", "45", "60", "90"}));
        out.add(val(R.drawable.ic_set_health, R.string.m_health_beh, R.string.d_health, G0, Theme.MUTED_ALERT,
                "healthbeh", 0, vs(R.string.v_retry, R.string.v_alertonly, R.string.v_stop)));
        out.add(val(R.drawable.ic_set_audio, R.string.set_audio_lang, R.string.d_audiolang, G1, DesignTokens.COLOR_FFF7CE6E,
                "audiolang", 0, vs(R.string.lang_device, R.string.lang_ar, R.string.lang_en)));
        out.add(val(R.drawable.ic_set_audio, R.string.m_volnorm, R.string.d_volnorm, G1, DesignTokens.COLOR_FF6EE7B7,
                "volnorm", 1, vs(R.string.val_off, R.string.val_on)));
        out.add(val(R.drawable.ic_nav_subs, R.string.set_sub_lang, R.string.d_sublang, G1, DesignTokens.COLOR_FFFDA4AF,
                "sublang", 0, vs(R.string.val_auto, R.string.lang_ar, R.string.lang_en, R.string.val_off)));
        Cell subSize = val(R.drawable.ic_set_subsize, R.string.set_sub_size, R.string.d_subsize, G1, DesignTokens.COLOR_FFF59E0B,
                "subsize", 1, vs(R.string.val_small, R.string.val_medium, R.string.val_large, R.string.val_xlarge));
        subSize.tag = s(R.string.v_new); out.add(subSize);
        out.add(val(R.drawable.ic_set_font, R.string.m_subbg, R.string.d_subfont, G1, DesignTokens.COLOR_FFDAA744,
                "subbg", 0, vs(R.string.v_transparent, R.string.v_dark, R.string.v_none)));
        out.add(val(R.drawable.ic_cat_content, R.string.m_catorder, R.string.d_catorder, G2, DesignTokens.COLOR_FFF59E0B,
                "catorder", 0, vs(R.string.v_custom, R.string.v_provider, R.string.v_alpha)));
        out.add(val(R.drawable.ic_cat_playback, R.string.m_freecat, R.string.d_freecat, G2, DesignTokens.COLOR_FF6EE7B7,
                "freecat", -1, vs(R.string.val_off, R.string.val_on)));
        out.add(val(R.drawable.ic_nav_live, R.string.m_radiohome, R.string.d_radiohome, G2, DesignTokens.COLOR_FFF7CE6E,
                "radiohome", 0, vs(R.string.val_on, R.string.val_off)));
        out.add(val(R.drawable.ic_nav_guide, R.string.m_trendrow, R.string.d_trendrow, G2, DesignTokens.COLOR_FF6EE7B7,
                "trendrow", 0, vs(R.string.val_on, R.string.val_off)));
        // Provider promo trailers: OFF by default (owner 2026-12-23).
        out.add(val(R.drawable.ic_play, R.string.m_providertrailers, R.string.d_providertrailers, G2, DesignTokens.COLOR_FFFDA4AF,
                "providertrailers", 0, vs(R.string.val_off, R.string.val_on)));
        out.add(val(R.drawable.ic_set_shield, R.string.set_hide_adult, R.string.d_hideadult, G2, Theme.MUTED_ALERT,
                "hideadult", Distribution.adultFilterDefault(), vs(R.string.val_off, R.string.val_on)));
        out.add(act(R.drawable.ic_set_shield, R.string.m_kidspin, R.string.d_kidspin, G2, DesignTokens.COLOR_FFDAA744,
                s(R.string.v_change_pin), () -> startActivity(new Intent(this, ProfilesActivity.class))));
        out.add(val(R.drawable.ic_nav_guide, R.string.set_epg_auto, R.string.d_epg, G2, DesignTokens.COLOR_FFFDA4AF,
                "epgauto", 0, vs(R.string.val_on, R.string.val_off)));
        out.add(act(R.drawable.ic_nav_sources, R.string.set_sources, R.string.d_sources, G3, DesignTokens.COLOR_FFF7CE6E,
                s(R.string.v_open), () -> startActivity(new Intent(this, SourcesActivity.class))));
        out.add(val(R.drawable.ic_refresh, R.string.m_autorefresh, R.string.d_autorefresh, G3, DesignTokens.COLOR_FFF59E0B,
                "autorefresh", 0, vs(R.string.v_6h, R.string.v_12h, R.string.v_daily, R.string.v_manual)));
        out.add(act(R.drawable.ic_refresh, R.string.m_updatenow, R.string.d_updatenow, G3, DesignTokens.COLOR_FFDAA744,
                s(R.string.v_updatenow), () -> {
                    CatalogSources.refresh(getApplicationContext(), "");
                    Toast.makeText(this, R.string.set_refresh_started, Toast.LENGTH_LONG).show();
                }));
        Cell lang = new Cell(R.drawable.ic_set_lang, R.string.set_app_lang, R.string.d_applang, G4, DesignTokens.COLOR_FFF7CE6E);
        lang.key = "applang"; lang.values = vs(R.string.lang_ar, R.string.lang_en); lang.tag = s(R.string.v_new);
        out.add(lang);
        // UI layout audit (guard): walks the view tree 350 ms after every
        // screen settles. It is a diagnostics aid, so it is OFF unless the
        // owner asks for it — it used to run on the UI thread in release.
        out.add(val(R.drawable.ic_set_pulse, R.string.m_uiaudit, R.string.d_uiaudit, G4, DesignTokens.COLOR_FF93C5FD,
                "uiaudit", 0, vs(R.string.val_off, R.string.val_on)));
        Cell cache = act(R.drawable.ic_set_cache, R.string.set_clear_cache, R.string.d_cache, G4, DesignTokens.COLOR_FFFDA4AF,
                s(R.string.v_updatenow), this::clearCache);
        cache.tag = s(R.string.v_new); out.add(cache);
        // ---- preserved real settings the model omitted ----
        out.add(val(R.drawable.ic_set_buffer, R.string.set_buffer, R.string.d_buffer, G0, DesignTokens.COLOR_FFF7CE6E,
                "buffer", 0, vs(R.string.val_auto, R.string.val_medium, R.string.val_high)));
        out.add(val(R.drawable.ic_set_speed, R.string.set_abr, R.string.d_abr, G0, DesignTokens.COLOR_FF6EE7B7,
                "abr", 0, vs(R.string.val_on, R.string.val_off)));
        out.add(val(R.drawable.ic_set_font, R.string.set_sub_font, R.string.d_subfont, G1, DesignTokens.COLOR_FFF59E0B,
                "subfont", 0, vs(R.string.font_cairo, R.string.font_almarai, R.string.font_default)));
        out.add(act(R.drawable.ic_set_subsrc, R.string.subs_sources_title, R.string.d_subsrc, G1, DesignTokens.COLOR_FFFDA4AF,
                s(R.string.v_open), () -> startActivity(new Intent(this, OpenSubsActivity.class))));
        // v1.152: subtitle source order adjustable in Settings —
        // server proxy (keys on the server, none in the APK) vs the
        // viewer's own provider keys.
        out.add(val(R.drawable.ic_nav_subs, R.string.m_subsproxy, R.string.d_subsproxy, G1, DesignTokens.COLOR_FFFDA4AF,
                "subsproxy", 0, vs(R.string.v_proxy_first, R.string.v_keys_first,
                        R.string.v_proxy_only, R.string.v_proxy_off)));
        out.add(val(R.drawable.ic_set_hide, R.string.set_hide_bad, R.string.d_hidebad, G2, Theme.MUTED_ALERT,
                "hidebad", 1, vs(R.string.val_off, R.string.val_on)));
        out.add(act(R.drawable.ic_set_health, R.string.health_open, R.string.d_health, G3, DesignTokens.COLOR_FF6EE7B7,
                s(R.string.v_open), () -> startActivity(new Intent(this, HealthActivity.class))));
        Cell disp = new Cell(R.drawable.ic_set_display, R.string.set_display_ui, R.string.d_display, G4, DesignTokens.COLOR_FFDAA744);
        disp.key = "displaymode"; disp.values = vs(R.string.disp_auto, R.string.disp_phone, R.string.disp_tv);
        out.add(disp);
        // Rollback switch for the Compose proof page (v1.108):
        // 0 = Compose (new), 1 = classic. Instant, no restart.
        out.add(val(R.drawable.ic_set_display, R.string.m_composeui, R.string.d_composeui, G4, DesignTokens.COLOR_FF93C5FD,
                "composeui", 0, new String[]{"Compose", s(R.string.v_classic)}));
        out.add(act(R.drawable.ic_nav_movies, R.string.set_tmdb, R.string.d_tmdb, G2, DesignTokens.COLOR_FF6EE7B7,
                TmdbClient.hasOwnKey() ? s(R.string.tmdb_connected) : s(R.string.tmdb_not_set),
                this::tmdbDialog));
        // ---- About / Reset / Update: very end of the grid (owner order) ----
        Cell aboutC = act(R.drawable.ic_set_about, R.string.set_about, R.string.d_about, G4, DesignTokens.COLOR_FFDAA744,
                versionLabel(), () -> {
                    preAboutFocusIdx = focusIdx;
                    about = true; focusIdx = 0; lastAboutIdx = 0;
                    render();
                });
        aboutC.tag = s(R.string.v_new); out.add(aboutC);
        out.add(val(R.drawable.ic_set_display, R.string.set_simple_mode, R.string.d_simple_mode, G4, DesignTokens.COLOR_FF6EE7B7,
                "simplemode", 0, vs(R.string.val_off, R.string.val_on)));
        // Per-group reset (v1.98): each settings page resets alone;
        // sources/favourites/history are never touched by any reset.
        for (int g : new int[]{G0, G1, G2, G3, G4}) {
            final int gg = g;
            out.add(act(R.drawable.ic_refresh, R.string.m_reset_group, gg, gg, Theme.MUTED_ALERT,
                    s(R.string.v_reset), () -> resetGroup(gg)));
        }
        out.add(act(R.drawable.ic_refresh, R.string.m_reset, R.string.d_reset, G4, Theme.MUTED_ALERT,
                s(R.string.v_reset), this::resetSettings));
        out.add(act(R.drawable.ic_refresh, R.string.set_update_check, R.string.d_updatecheck, G4, DesignTokens.COLOR_FFF59E0B,
                versionLabel(), () -> UpdateChecker.checkManual(this)));
        return out;
    }

    private Cell val(int icon, int name, int desc, int group, int color,
                     String key, int def, String[] values) {
        Cell c = new Cell(icon, name, desc, group, color);
        c.key = key; c.def = def; c.values = values;
        return c;
    }

    private Cell act(int icon, int name, int desc, int group, int color,
                     String fixed, Runnable action) {
        Cell c = new Cell(icon, name, desc, group, color);
        c.fixedValue = fixed; c.action = action;
        return c;
    }

    private int cellValueIndex(Cell c) {
        if ("applang".equals(c.key)) return AppLocale.displayIndex(this);
        if ("displaymode".equals(c.key)) return UiAdaptive.displayMode(this) % c.values.length;
        if ("freecat".equals(c.key)) return StoreSettings.freeCatalogOn() ? 1 : 0;
        return SettingsPolicy.cycle(StoreSettings.settingInt(c.key, c.def), 0, c.values.length);
    }

    private String cellValueText(Cell c) {
        if (c.values != null) return c.values[cellValueIndex(c)];
        return c.fixedValue == null ? "" : c.fixedValue;
    }

    private View aboutLink(int iconRes, String label, final String url) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(18), dp(12), dp(18), dp(12));
        final ImageView icon = Theme.icon(this, iconRes, 30, Theme.BRAND_SOFT);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(30), dp(30));
        ilp.setMarginEnd(dp(10));
        r.addView(icon, ilp);
        final TextView lab = Theme.text(this, label, 17, Theme.TEXT, true);
        r.addView(lab, new LinearLayout.LayoutParams(WRAP, WRAP));
        r.setFocusable(true);
        r.setClickable(true);
        r.setBackground(null);
        r.setContentDescription(label);
        final int idx = focusables.size();
        focusables.add(r);
        r.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                if (has) { focusIdx = idx; lastAboutIdx = idx; }
                icon.setColorFilter(has ? Theme.GOLD : Theme.BRAND_SOFT);
                lab.setTextColor(has ? Theme.GOLD : Theme.TEXT);
            }
        });
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(SettingsActivity.this, url,
                            Toast.LENGTH_LONG).show();
                }
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(dp(14)); lp.setMarginEnd(dp(14));
        r.setLayoutParams(lp);
        return r;
    }

    /** TMDB key entry: masked field, stored privately, never shown/logged. */
    private void tmdbDialog() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("TMDB");
        input.setSingleLine(true);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.tmdb_dialog_title)
                .setMessage(R.string.tmdb_dialog_msg)
                .setView(input)
                .setPositiveButton(R.string.tmdb_save, (d, w) -> {
                    String v = input.getText().toString().trim();
                    if (!v.isEmpty()) {
                        StoreSession.putAccountPref("tmdb_token", v);
                        TmdbClient.init(this);
                        TmdbClient.clearCache();
                        Toast.makeText(this, R.string.tmdb_saved, Toast.LENGTH_LONG).show();
                        render();
                    }
                })
                .setNeutralButton(R.string.tmdb_clear, (d, w) -> {
                    StoreSession.putAccountPref("tmdb_token", "");
                    TmdbClient.clearCache();
                    Toast.makeText(this, R.string.tmdb_removed, Toast.LENGTH_LONG).show();
                    render();
                })
                .setNegativeButton(R.string.acct_cancel2, null)
                .show();
    }

    /** Compose proof page active unless the owner rolled back. */
    boolean composeActive() {
        return !about && StoreSettings.settingInt("composeui", 0) == 0;
    }

    // ---- AppNav bridge (TV Compose settings, focus audit 2026-12-24):
    // AppNav sees the whole Compose page as ONE view, so its geometric
    // "nothing above" gate stole every UP to the top bar and BACK
    // never exited. The page reports its internal focus instead:
    // UP leaves to the bar only from the first cell row (or when no
    // Compose node holds focus, so the press lands somewhere visible);
    // every other UP is Compose's own row-by-row move, and BACK is
    // the natural exit. Classic page and phone keep the old ladder.
    private boolean composeHasFocus;

    boolean composeTvActive() { return composeActive() && tv(); }

    boolean composeUpExitsToBar() {
        return !composeHasFocus || focusIdx < Math.max(1, gridCols);
    }

    private void handleCell(Cell c) {
        if (c.action != null) { c.action.run(); return; }
        cycleCell(c);
    }

    private void renderCompose() {
        focusables.clear();
        cellCount = 0;
        gridCols = tv() ? 4 : 1;
        List<Cell> cells = cells();
        cellCount = cells.size();
        View compose = SettingsComposeKt.createSettingsComposeView(
                this, this, this, this, cells, tv(),
                s(R.string.set_title),
                getString(R.string.set_count, cells.size()),
                s(R.string.player_back),
                Math.max(0, Math.min(focusIdx, cells.size())),
                this::cellValueText,
                this::handleCell,
                idx -> { focusIdx = idx; if (idx < cellCount) lastCellIdx = idx; },
                has -> composeHasFocus = has,
                this::onBackPressed);
        // Phone: holder frame so AppNav's bottom-nav reserve
        // padding shrinks the Compose surface instead of overlaying
        // its last row (ComposeView may ignore view padding).
        View content = compose;
        if (!tv()) {
            android.widget.FrameLayout holder =
                    new android.widget.FrameLayout(this);
            Theme.applyBackground(holder);
            holder.addView(compose, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            content = holder;
        }
        View rootView = AppNav.wrap(this, content, AppNav.TAB_ACCOUNT);
        // WindowRecomposer resolves owners from the window root, not
        // the ComposeView alone (crash proven on TV 2026-12-21):
        // set them on decor + root + compose view.
        View decor = getWindow().getDecorView();
        ViewTreeLifecycleOwner.set(decor, this);
        ViewTreeSavedStateRegistryOwner.set(decor, this);
        ViewTreeViewModelStoreOwner.set(decor, this);
        ViewTreeLifecycleOwner.set(rootView, this);
        ViewTreeSavedStateRegistryOwner.set(rootView, this);
        ViewTreeViewModelStoreOwner.set(rootView, this);
        setContentView(rootView);
    }

    private void render() {
        if (composeActive()) { renderCompose(); return; }
        focusables.clear();
        cellCount = 0;
        gridCols = tv() ? 4 : 1;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Theme.applyBackground(root);
        int pad = tv() ? 40 : 18;
        root.setPadding(dp(pad), dp(16), dp(pad), dp(10));

        TextView title = Theme.text(this,
                about ? s(R.string.set_about) : s(R.string.set_title), tv() ? 24 : 22, Theme.GOLD, true);
        title.setGravity(tv() ? Gravity.CENTER : Gravity.START);
        root.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));

        if (about) {
            PackageInfo pi = packageInfo();
            TextView body = Theme.text(this, getString(R.string.set_about_body,
                    pi == null || pi.versionName == null ? "?" : pi.versionName,
                    pi == null ? 0 : versionCode(pi), getPackageName()), 16, Theme.TEXT, false);
            body.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = dp(40);
            root.addView(body, lp);
            // About contact row (owner): WhatsApp + website, floating
            // icon+label, gold on focus, no tile backgrounds.
            LinearLayout contact = new LinearLayout(this);
            contact.setOrientation(LinearLayout.HORIZONTAL);
            contact.setGravity(Gravity.CENTER);
            if (!Distribution.PLAY) contact.addView(aboutLink(R.drawable.ic_whatsapp,
                    s(R.string.about_whatsapp), "https://wa.me/213542562194"));
            contact.addView(aboutLink(R.drawable.ic_set_about,
                    s(R.string.about_privacy), "https://roudouane2011-max.github.io/layali-tv-source/play/privacy.html"));
            contact.addView(aboutLink(R.drawable.ic_set_about,
                    s(R.string.about_delete_account), "https://roudouane2011-max.github.io/layali-tv-source/play/delete-account.html"));
            contact.addView(aboutLink(R.drawable.ic_set_about,
                    s(R.string.about_website), "https://elgoleadevl.com"));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
            clp.topMargin = dp(28);
            root.addView(contact, clp);
        } else {
            List<Cell> cells = cells();
            cellCount = cells.size();
            TextView count = Theme.text(this, getString(R.string.set_count, cells.size()),
                    12, Theme.MUTED, false);
            count.setGravity(Gravity.CENTER);
            root.addView(count, new LinearLayout.LayoutParams(MATCH, WRAP));

            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true);
            sv.setClipChildren(false);
            sv.setClipToPadding(false);
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            grid.setClipChildren(false);
            grid.setClipToPadding(false);
            if (!tv()) {
                int lastGroup = -1;
                for (int i = 0; i < cells.size(); i++) {
                    Cell c = cells.get(i);
                    if (c.group != lastGroup) {
                        lastGroup = c.group;
                        TextView gh = Theme.text(this, s(c.group), 17, Theme.GOLD, true);
                        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, WRAP);
                        glp.topMargin = dp(i == 0 ? 12 : 20);
                        grid.addView(gh, glp);
                    }
                    grid.addView(rowView(c, i), new LinearLayout.LayoutParams(MATCH, WRAP));
                }
            } else {
            int cols = gridCols;
            LinearLayout row = null;
            for (int i = 0; i < cells.size(); i++) {
                if (i % cols == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setClipChildren(false);
                    row.setClipToPadding(false);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                    rlp.topMargin = dp(i == 0 ? 10 : 6);
                    grid.addView(row, rlp);
                }
                row.addView(cellView(cells.get(i), i),
                        new LinearLayout.LayoutParams(0, WRAP, 1f));
            }
            }
            sv.addView(grid, new ViewGroup.LayoutParams(MATCH, WRAP));
            root.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1f));

            detail = Theme.text(this, "", 13, Theme.MUTED, false);
            detail.setGravity(Gravity.CENTER);
            detail.setSingleLine(true);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            dlp.topMargin = dp(6);
            if (tv()) root.addView(detail, dlp);
        }

        TextView back = Theme.pill(this, s(R.string.player_back), true);
        back.setContentDescription(s(R.string.player_back));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.topMargin = dp(6);
        root.addView(back, blp);
        back.setOnClickListener(v -> onBackPressed());
        final int backIdx = focusables.size();
        focusables.add(back);
        final View.OnFocusChangeListener backFx =
                back.getOnFocusChangeListener();
        back.setOnFocusChangeListener((v, has) -> {
            if (has) focusIdx = backIdx;
            if (backFx != null) backFx.onFocusChange(v, has);
        });
        // TV: same floating top bar as every internal page (Settings is
        // reached via R; the bar carries sections/search/R, no Settings
        // icon). Phone: bottom nav with حسابي active (Settings lives
        // inside Account in the phone model, never a bottom tab).
        setContentView(AppNav.wrap(this, root, AppNav.TAB_ACCOUNT));
        final int idx = Math.max(0, Math.min(focusIdx, focusables.size() - 1));
        root.post(() -> { if (idx < focusables.size()) focusables.get(idx).requestFocus(); });
    }

    /** Phone settings row: icon + name/description + value, grouped list. */
    private View rowView(final Cell c, final int idx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(10), dp(4), dp(10));
        row.setMinimumHeight(dp(56));
        final ImageView icon = Theme.icon(this, c.icon, 24, c.color);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(24), dp(24));
        ilp.setMarginEnd(dp(14));
        row.addView(icon, ilp);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView name = Theme.text(this, s(c.name), 15, Theme.TEXT, true);
        texts.addView(name);
        TextView desc = Theme.text(this, s(c.desc), 13, Theme.MUTED, false);
        texts.addView(desc);
        row.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1f));
        final TextView value = Theme.text(this, cellValueText(c), 13, Theme.GOLD, true);
        value.setGravity(Gravity.END);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        vlp.setMarginStart(dp(12));
        row.addView(value, vlp);
        row.setContentDescription(s(c.name) + ": " + cellValueText(c));
        row.setFocusable(true); row.setClickable(true);
        focusables.add(row);
        row.setOnFocusChangeListener((v, has) -> {
            if (has) { focusIdx = idx; lastCellIdx = idx; }
            icon.setColorFilter(has ? Theme.GOLD : c.color);
            name.setTextColor(has ? Theme.GOLD : Theme.TEXT);
        });
        row.setOnClickListener(v -> {
            if (c.action != null) { c.action.run(); return; }
            cycleCell(c);
            value.setText(cellValueText(c));
            row.setContentDescription(s(c.name) + ": " + cellValueText(c));
        });
        return row;
    }

    private View cellView(final Cell c, final int idx) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(8), dp(8), dp(8), dp(8));
        cell.setBackground(null); // floating, no tile
        cell.setClipChildren(false);
        cell.setClipToPadding(false);

        FrameLayout iconWrap = new FrameLayout(this);
        iconWrap.setClipChildren(false);
        iconWrap.setClipToPadding(false);
        final ImageView icon = Theme.icon(this, c.icon, 38, c.color);
        iconWrap.addView(icon, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        final GoldenRingView ring = new GoldenRingView(this);
        iconWrap.addView(ring, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER));
        cell.addView(iconWrap, new LinearLayout.LayoutParams(dp(54), dp(54)));

        final TextView name = Theme.text(this, s(c.name), 15, Theme.TEXT, false);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nlp.topMargin = dp(4);
        cell.addView(name, nlp);

        final TextView value = Theme.text(this, cellValueText(c), 13, Theme.MUTED, true);
        value.setGravity(Gravity.CENTER);
        value.setSingleLine(true);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cell.addView(value, new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView group = Theme.text(this,
                s(c.group) + (c.tag == null ? "" : " · " + c.tag), 10, Theme.MUTED, false);
        group.setGravity(Gravity.CENTER);
        group.setSingleLine(true);
        cell.addView(group, new LinearLayout.LayoutParams(MATCH, WRAP));

        cell.setContentDescription(s(c.name) + ": " + cellValueText(c));
        cell.setFocusable(true);
        cell.setClickable(true);
        focusables.add(cell);
        cell.setOnFocusChangeListener((v, has) -> {
            if (has) {
                focusIdx = idx;
                lastCellIdx = idx;
                ring.setActive(true);
                icon.setColorFilter(Theme.GOLD);
                Theme.animateTextColor(name, Theme.GOLD);
                name.setTypeface(Theme.bold(this));
                Theme.animateTextColor(value, Theme.GOLD);
                if (detail != null) detail.setText(
                        s(c.name) + " — " + s(c.desc) + " · " + cellValueText(c));
            } else {
                ring.setActive(false);
                icon.setColorFilter(c.color);
                Theme.animateTextColor(name, Theme.TEXT);
                name.setTypeface(Theme.regular(this));
                Theme.animateTextColor(value, Theme.MUTED);
            }
        });
        cell.setOnClickListener(v -> {
            if (c.action != null) { c.action.run(); return; }
            cycleCell(c);
            value.setText(cellValueText(c));
            cell.setContentDescription(s(c.name) + ": " + cellValueText(c));
            if (detail != null) detail.setText(
                    s(c.name) + " — " + s(c.desc) + " · " + cellValueText(c));
        });
        return cell;
    }

    private void cycleCell(Cell c) {
        long t0 = System.nanoTime();
        int next = SettingsPolicy.cycle(cellValueIndex(c), 1, c.values.length);
        if ("applang".equals(c.key)) {
            StoreSettings.putSetting("applang", next);
            Guard.log(dev.layali.tv.guard.Level.INFO, "settings", "applang=" + next);
            SbSync.noteLocalChange();
            recreate();
            return;
        }
        if ("composeui".equals(c.key)) {
            StoreSettings.putSetting("composeui", next);
            Guard.log(dev.layali.tv.guard.Level.INFO, "settings", "composeui=" + next);
            render();
            return;
        }
        if ("displaymode".equals(c.key)) {
            UiAdaptive.setDisplayMode(this, next);
            Guard.log(dev.layali.tv.guard.Level.INFO, "settings", "display_mode=" + next);
            render();
            return;
        }
        if ("freecat".equals(c.key)) {
            CatalogSources.setFreeCatalog(getApplicationContext(), next == 1);
            Guard.log(dev.layali.tv.guard.Level.INFO, "settings", "freecat=" + next);
            return;
        }
        StoreSettings.putSetting(c.key, next);
        SbSync.noteLocalChange(); // settings sync field-by-field (v1.44)
        if ("buffer".equals(c.key)) Guard.watchdog().setLevel(next);
        if ("hidebad".equals(c.key) || "hideadult".equals(c.key)) CatalogPublish.republishFromDb();
        Guard.log(dev.layali.tv.guard.Level.INFO, "settings", c.key + "=" + next
                + " toggleMs=" + (System.nanoTime() - t0) / 1000000);
    }

    private void resetGroup(int group) {
        android.content.SharedPreferences sp = Store.sp();
        if (sp != null) {
            android.content.SharedPreferences.Editor e = sp.edit();
            for (Cell c : cells())
                if (c.group == group && c.key != null) e.remove("set_" + c.key);
            e.apply();
        }
        Toast.makeText(this, R.string.set_reset_done, Toast.LENGTH_LONG).show();
        render();
    }

    private void resetSettings() {
        android.content.SharedPreferences sp = Store.sp();
        if (sp != null) {
            android.content.SharedPreferences.Editor e = sp.edit();
            for (String k : new java.util.ArrayList<>(sp.getAll().keySet()))
                if (k.startsWith("set_")) e.remove(k);
            e.remove("ui_display_mode");
            e.apply();
        }
        Toast.makeText(this, R.string.set_reset_done, Toast.LENGTH_LONG).show();
        render();
    }

    private PackageInfo packageInfo() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0); }
        catch (Exception e) { return null; }
    }

    private static int versionCode(PackageInfo pi) {
        return android.os.Build.VERSION.SDK_INT >= 28
                ? (int) pi.getLongVersionCode() : pi.versionCode;
    }

    private String versionLabel() {
        PackageInfo pi = packageInfo();
        return "Layali " + (pi == null || pi.versionName == null ? "?" : pi.versionName);
    }

    private void clearCache() {
        new Thread(() -> {
            int n = ImageLoader.clearCache(this);
            File[] files = getFilesDir().listFiles();
            if (files != null) for (File f : files)
                if (f.isFile() && SettingsPolicy.isClearableCatalogueFile(f.getName()) && f.delete()) n++;
            XtreamCatalog.clearMemoryCaches();
            final int count = n;
            Guard.log(dev.layali.tv.guard.Level.INFO, "settings", "cache_cleared=" + count);
            runOnUiThread(() -> Toast.makeText(this,
                    getString(R.string.set_cache_cleared, count), Toast.LENGTH_LONG).show());
        }).start();
    }
}
