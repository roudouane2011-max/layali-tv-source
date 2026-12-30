package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Profile picker (Netflix-style): avatars row, switch / edit / add. Favourites are per profile. */
public class ProfilesActivity extends LayaliActivity {
    /** Default profile names display in the UI language; user names untouched. */
    public static String displayName(android.content.Context c, String name) {
        if (name == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Profile (\\d+)").matcher(name.trim());
        if (m.matches()) return c.getString(R.string.profile_default_n, Integer.parseInt(m.group(1)));
        if (name.trim().equals("Profile")) return c.getString(R.string.profile_default);
        return name;
    }
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int[] COLORS = {DesignTokens.COLOR_FFD8C7F2, DesignTokens.COLOR_FF2563EB, DesignTokens.COLOR_FFEFC362, DesignTokens.COLOR_FFDB2777, DesignTokens.COLOR_FFEA580C, DesignTokens.COLOR_FFF3EAFF};

    private LinearLayout avatarRow, formBox;
    private TextView selectedName, switchBtn;
    private EditText nameField;
    private TextView colorSwatch, deleteBtn;
    private int selectedId, formColor, editMode; // 0 none, 1 edit, 2 add
    private TextView kidsToggle;
    private EditText pinField;
    private TextView lockGroupsBtn;
    private java.util.Set<String> formLockedGroups = new java.util.HashSet<>();
    private boolean formKids;
    private boolean entryMode;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        selectedId = StoreProfiles.currentProfileId();
        entryMode = getIntent().getBooleanExtra("entry", false);
        setContentView(build());
        refresh();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        ScrollView sv = new ScrollView(this);
        Theme.applyBackground(sv);
        sv.setFillViewport(true);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(16), dp(28), dp(16), dp(28));
        sv.addView(wrap, new ViewGroup.LayoutParams(MATCH, WRAP));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(28), dp(30), dp(28), dp(30));
        GradientDrawable bg = Theme.outline(this, Theme.SURFACE, Theme.BRAND, 28, 1.5f);
        card.setBackground(bg);
        card.setElevation(dp(14));
        int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(640));
        wrap.addView(card, new FrameLayout.LayoutParams(maxW, WRAP, Gravity.CENTER_HORIZONTAL));

        TextView title = Theme.text(this, getString(R.string.profiles_title), 26, Theme.TEXT, true);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        avatarRow = new LinearLayout(this);
        avatarRow.setOrientation(LinearLayout.HORIZONTAL);
        avatarRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams arl = new LinearLayout.LayoutParams(MATCH, WRAP);
        arl.topMargin = dp(28);
        card.addView(avatarRow, arl);

        selectedName = Theme.text(this, "", 22, Theme.TEXT, true);
        selectedName.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams snl = new LinearLayout.LayoutParams(MATCH, WRAP);
        snl.topMargin = dp(16);
        card.addView(selectedName, snl);

        switchBtn = Theme.brandPill(this, getString(R.string.profiles_switch), true);
        switchBtn.setTextSize(16);
        switchBtn.setPadding(dp(20), dp(13), dp(20), dp(13));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.setMargins(dp(28), dp(26), dp(28), 0);
        card.addView(switchBtn, blp);
        switchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doSwitch(); }
        });

        TextView editBtn = Theme.brandPill(this, getString(R.string.profiles_edit), false);
        editBtn.setTextSize(15);
        editBtn.setPadding(dp(20), dp(11), dp(20), dp(11));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
        elp.setMargins(dp(28), dp(12), dp(28), 0);
        card.addView(editBtn, elp);
        editBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openForm(1); }
        });

        TextView addBtn = Theme.brandPill(this, getString(R.string.profiles_add), false);
        addBtn.setTextSize(14);
        addBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(WRAP, WRAP);
        alp.topMargin = dp(22);
        card.addView(addBtn, alp);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openForm(2); }
        });

        formBox = buildForm();
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(dp(360), WRAP);
        flp.topMargin = dp(18);
        card.addView(formBox, flp);

        TextView back = Theme.pill(this, getString(R.string.player_back), false);
        LinearLayout.LayoutParams bklp = new LinearLayout.LayoutParams(WRAP, WRAP);
        bklp.topMargin = dp(24);
        card.addView(back, bklp);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        return sv;
    }

    private LinearLayout buildForm() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable bg = Theme.rounded(this, Theme.SURFACE_HI, 20);
        box.setBackground(bg);
        box.setVisibility(View.GONE);

        nameField = Theme.field(this, getString(R.string.profiles_name_hint), Theme.INPUT_TEXT);
        box.addView(nameField);

        LinearLayout colorRow = new LinearLayout(this);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crl = new LinearLayout.LayoutParams(MATCH, WRAP);
        crl.topMargin = dp(14);
        colorSwatch = avatarView("", 40, 0, false);
        colorRow.addView(colorSwatch);
        TextView colorLabel = Theme.text(this, getString(R.string.profiles_color), 13, Theme.MUTED, false);
        LinearLayout.LayoutParams cll = new LinearLayout.LayoutParams(0, WRAP, 1f);
        cll.setMarginStart(dp(12));
        colorRow.addView(colorLabel, cll);
        // Remote-reachable: a focusable row (was click-only, unreachable by D-pad).
        GradientDrawable colorBg = Theme.rounded(this, Theme.SURFACE_HI, 14);
        colorRow.setBackground(colorBg);
        colorRow.setPadding(dp(10), dp(8), dp(10), dp(8));
        colorRow.setFocusable(true);
        Theme.focusFx(colorRow, colorBg);
        colorRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                formColor = (formColor + 1) % COLORS.length;
                applySwatch();
            }
        });
        box.addView(colorRow, crl);

        kidsToggle = Theme.pill(this, "", false);
        kidsToggle.setTextSize(13);
        LinearLayout.LayoutParams ktlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        ktlp.topMargin = dp(12);
        box.addView(kidsToggle, ktlp);
        kidsToggle.setOnClickListener(v -> {
            formKids = !formKids;
            refreshKidsToggle();
        });

        pinField = Theme.field(this, getString(R.string.profile_pin_hint), Theme.INPUT_PASSWORD);
        LinearLayout.LayoutParams pflp = new LinearLayout.LayoutParams(MATCH, WRAP);
        pflp.topMargin = dp(10);
        box.addView(pinField, pflp);

        // Per-profile PIN lock for categories (channels are locked inside the player).
        lockGroupsBtn = Theme.pill(this, "", false);
        lockGroupsBtn.setTextSize(13);
        LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lglp.topMargin = dp(10);
        box.addView(lockGroupsBtn, lglp);
        lockGroupsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openGroupLocks(); }
        });

        TextView save = Theme.pill(this, getString(R.string.profiles_save), true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = dp(16);
        box.addView(save, slp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doSaveForm(); }
        });

        deleteBtn = Theme.pill(this, getString(R.string.profiles_delete), false);
        deleteBtn.setTextColor(Theme.DANGER);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        dlp.topMargin = dp(10);
        box.addView(deleteBtn, dlp);
        deleteBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doDelete(); }
        });

        TextView cancel = Theme.pill(this, getString(R.string.profiles_cancel), false);
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp2.topMargin = dp(10);
        box.addView(cancel, clp2);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editMode = 0; formBox.setVisibility(View.GONE); }
        });
        return box;
    }

    private TextView avatarView(String initials, int sizeDp, int colorIdx, boolean selected) {
        TextView t = new TextView(this);
        t.setText(initials);
        t.setTextSize(selected ? 30 : 20);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Theme.bold(this));
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(COLORS[Math.abs(colorIdx) % COLORS.length]);
        if (selected) g.setStroke(dp(3), Theme.BRAND_SOFT);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return t;
    }

    private void refreshKidsToggle() {
        if (kidsToggle != null) {
            kidsToggle.setText(getString(R.string.profile_kids) + ": "
                    + getString(formKids ? R.string.val_on : R.string.val_off));
            Theme.setPillActive(kidsToggle, formKids);
        }
        refreshLockGroupsLabel();
    }

    /** Label for the locked-categories pill: count of locked categories. */
    private void refreshLockGroupsLabel() {
        if (lockGroupsBtn == null) return;
        lockGroupsBtn.setText(getString(R.string.lock_groups) + ": " + formLockedGroups.size());
        Theme.setPillActive(lockGroupsBtn, !formLockedGroups.isEmpty());
    }

    /** Multi-choice dialog of live categories; the picked ones are locked for this profile. */
    private void openGroupLocks() {
        CatalogSources.ensureLoaded(this);
        final List<String> groups = new java.util.ArrayList<>();
        for (Channel c : Catalog.get().all()) {
            if (c == null || c.kind() != Channel.KIND_LIVE || c.group.isEmpty()) continue;
            if (!groups.contains(c.group)) groups.add(c.group);
            if (groups.size() >= 120) break;
        }
        if (groups.isEmpty()) {
            Toast.makeText(this, R.string.lock_groups_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean[] checked = new boolean[groups.size()];
        for (int i = 0; i < groups.size(); i++) checked[i] = formLockedGroups.contains(groups.get(i));
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.lock_groups)
                .setMultiChoiceItems(groups.toArray(new String[0]), checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.profiles_save, (d, w) -> {
                    java.util.Set<String> picked = new java.util.HashSet<>();
                    for (int i = 0; i < groups.size(); i++) if (checked[i]) picked.add(groups.get(i));
                    formLockedGroups = picked;
                    refreshLockGroupsLabel();
                })
                .setNegativeButton(R.string.profiles_cancel, null)
                .show();
    }

    private void applySwatch() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(COLORS[Math.abs(formColor) % COLORS.length]);
        colorSwatch.setBackground(g);
        String name = nameField.getText().toString().trim();
        colorSwatch.setText(Channel.initialsOf(name.isEmpty() ? "?" : name));
    }

    private void openForm(int mode) {
        editMode = mode;
        List<StoreProfiles.ProfileInfo> list = StoreProfiles.profiles();
        StoreProfiles.ProfileInfo sel = findProfile(list, selectedId);
        if (mode == 1) {
            nameField.setText(sel == null ? "" : sel.name);
            formColor = sel == null ? 0 : sel.color;
        } else {
            nameField.setText("");
            formColor = list.size() % COLORS.length;
        }
        formKids = mode == 1 && sel != null && sel.kids;
        formLockedGroups = mode == 1 && sel != null
                ? StorePins.lockedGroups(sel.id) : new java.util.HashSet<>();
        if (pinField != null) pinField.setText("");
        refreshKidsToggle();
        deleteBtn.setVisibility(mode == 1 && list.size() > 1 ? View.VISIBLE : View.GONE);
        applySwatch();
        formBox.setVisibility(View.VISIBLE);
        nameField.requestFocus();
    }

    private StoreProfiles.ProfileInfo findProfile(List<StoreProfiles.ProfileInfo> list, int id) {
        for (StoreProfiles.ProfileInfo p : list) if (p.id == id) return p;
        return list.isEmpty() ? null : list.get(0);
    }

    private void doSaveForm() {
        String name = nameField.getText().toString().trim();
        if (name.isEmpty()) name = getString(R.string.profile_default);
        if (editMode == 1) {
            StoreProfiles.renameProfile(selectedId, name);
            StoreProfiles.setProfileColor(selectedId, formColor);
        } else {
            selectedId = StoreProfiles.addProfile(name, formColor);
        }
        StorePins.setProfileKids(selectedId, formKids);
        String pin = pinField == null ? "" : pinField.getText().toString().trim();
        // Any profile may keep a PIN (kids profile or channel/category lock).
        if (!pin.isEmpty()) StorePins.setProfilePin(selectedId, pin);
        StorePins.setLockedGroups(selectedId, formLockedGroups);
        editMode = 0;
        formBox.setVisibility(View.GONE);
        refresh();
    }

    private void doDelete() {
        StoreProfiles.deleteProfile(selectedId);
        SbSync.noteLocalChange(); // tombstone propagates (v1.44)
        List<StoreProfiles.ProfileInfo> list = StoreProfiles.profiles();
        selectedId = list.isEmpty() ? 0 : list.get(0).id;
        editMode = 0;
        formBox.setVisibility(View.GONE);
        refresh();
    }

    private void doSwitch() {
        if (selectedId == StoreProfiles.currentProfileId()) {
            if (entryMode) {
                startActivity(new android.content.Intent(this, HomeActivity.class));
                finish();
            }
            return;
        }
        if (StorePins.profileHasPin(selectedId)) {
            showPinDialog(selectedId, () -> performSwitch());
            return;
        }
        performSwitch();
    }

    private void performSwitch() {
        StoreProfiles.setCurrentProfile(selectedId);
        Toast.makeText(this, StoreProfiles.currentProfileName(), Toast.LENGTH_SHORT).show();
        refresh();
        if (entryMode) {
            startActivity(new android.content.Intent(this, HomeActivity.class));
            finish();
        }
    }

    private void showPinDialog(final int profileId, final Runnable onOk) {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(20), dp(22), dp(22));
        panel.setBackground(Theme.outline(this, Theme.SURFACE, DesignTokens.COLOR_40FFFFFF, 26, 1));
        TextView t = Theme.text(this, getString(R.string.profile_pin_title), 19, Theme.TEXT, true);
        panel.addView(t);
        final EditText pin = Theme.field(this, getString(R.string.profile_pin_hint), Theme.INPUT_PASSWORD);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp.topMargin = dp(14);
        panel.addView(pin, plp);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = Theme.pill(this, getString(R.string.profiles_cancel), false);
        btns.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView ok = Theme.pill(this, getString(R.string.profiles_save), true);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        olp.setMarginStart(dp(12));
        btns.addView(ok, olp);
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp2.topMargin = dp(16);
        panel.addView(btns, blp2);
        cancel.setOnClickListener(v -> d.dismiss());
        ok.setOnClickListener(v -> {
            long lockMs = StorePins.pinLockedMs(profileId);
            if (lockMs > 0) {
                Toast.makeText(ProfilesActivity.this, getString(R.string.pin_locked,
                        PinPolicy.secondsToWait(lockMs)), Toast.LENGTH_SHORT).show();
                pin.setText("");
                return;
            }
            if (StorePins.verifyPin(profileId, pin.getText().toString())) {
                d.dismiss();
                onOk.run();
            } else {
                Toast.makeText(ProfilesActivity.this, R.string.profile_pin_wrong, Toast.LENGTH_SHORT).show();
                pin.setText("");
            }
        });
        d.setContentView(panel);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(DesignTokens.COLOR_9912071F));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.88f), WRAP);
            w.setGravity(Gravity.CENTER);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.6f);
        }
        d.show();
        pin.requestFocus();
    }

    private void refresh() {
        List<StoreProfiles.ProfileInfo> list = StoreProfiles.profiles();
        if (findProfile(list, selectedId) == null || findIn(list, selectedId) == null) {
            selectedId = StoreProfiles.currentProfileId();
        }
        avatarRow.removeAllViews();
        boolean first = true;
        View selectedHalo = null;
        for (final StoreProfiles.ProfileInfo p : list) {
            boolean sel = p.id == selectedId;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            // Neon halo ring: enlarged for the selected profile, dimmed for the rest.
            FrameLayout halo = new FrameLayout(this);
            GradientDrawable hg = new GradientDrawable();
            hg.setShape(GradientDrawable.OVAL);
            if (sel) {
                hg.setColor(DesignTokens.GLASS_FOCUS_CARD);
                hg.setStroke(dp(2), Theme.BRAND_SOFT);
            } else {
                hg.setColor(DesignTokens.COLOR_14FFFFFF);
                hg.setStroke(dp(1), DesignTokens.COLOR_33FFFFFF);
            }
            halo.setBackground(hg);
            halo.setFocusable(true);
            Theme.focusFx(halo, hg);
            halo.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectedId = p.id; editMode = 0; formBox.setVisibility(View.GONE); refresh(); }
            });
            TextView av = avatarView(Channel.initialsOf(p.name), sel ? 104 : 62, p.color, sel);
            av.setAlpha(sel ? 1f : 0.82f);
            int haloSize = sel ? 132 : 80;
            halo.addView(av, new FrameLayout.LayoutParams(dp(sel ? 104 : 62), dp(sel ? 104 : 62), Gravity.CENTER));
            item.addView(halo, new LinearLayout.LayoutParams(dp(haloSize), dp(haloSize)));
            TextView nm = Theme.text(this, displayName(this, p.name)
                    + (p.kids ? " \u00B7 " + getString(R.string.profile_kids) : "")
                    + (p.id == StoreProfiles.currentProfileId() ? "  \u2605" : ""), 12, sel ? Theme.TEXT : Theme.MUTED, sel);
            nm.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            nlp.topMargin = dp(8);
            item.addView(nm, nlp);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(WRAP, WRAP);
            ilp.setMarginStart(dp(sel ? 14 : 10));
            ilp.setMarginEnd(dp(sel ? 14 : 10));
            ilp.gravity = Gravity.BOTTOM;
            avatarRow.addView(item, ilp);
            if (sel) selectedHalo = halo;
            if (first) { first = false; }
        }
        if (selectedHalo != null && getCurrentFocus() == null) {
            final View target = selectedHalo;
            avatarRow.post(new Runnable() {
                @Override public void run() { if (getCurrentFocus() == null) target.requestFocus(); }
            });
        }
        StoreProfiles.ProfileInfo sel = findProfile(list, selectedId);
        selectedName.setText(sel == null ? "" : sel.name);
        boolean same = selectedId == StoreProfiles.currentProfileId();
        // At launch the picker must never be a dead end: "Continue" always enters the
        // app, while inside Settings "Switch Profile" only applies to a different one.
        switchBtn.setText(entryMode ? R.string.profiles_continue : R.string.profiles_switch);
        switchBtn.setEnabled(entryMode || !same);
        switchBtn.setAlpha(entryMode || !same ? 1f : 0.45f);
    }

    @Override public void onBackPressed() {
        if (entryMode) {
            // Back from the launch picker opens the app instead of quitting it.
            startActivity(new android.content.Intent(this, HomeActivity.class));
            finish();
            return;
        }
        super.onBackPressed();
    }

    private StoreProfiles.ProfileInfo findIn(List<StoreProfiles.ProfileInfo> list, int id) {
        for (StoreProfiles.ProfileInfo p : list) if (p.id == id) return p;
        return null;
    }
}
