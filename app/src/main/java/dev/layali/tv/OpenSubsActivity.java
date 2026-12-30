package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Subtitle sources page: OpenSubtitles (own free account + API key) and SubDL
 * (key only). Connected providers show a card (status + masked key preview +
 * Edit/Disconnect) with credential fields hidden; fields appear only when
 * disconnected, failed, or explicitly editing. Opening the page re-verifies
 * stored logins in the background, and saving proves new credentials with a
 * real login BEFORE storing them, so a typo never breaks a working login.
 */
public class OpenSubsActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int GREEN = DesignTokens.COLOR_FF86EFAC;

    private EditText fKey, fUser, fPass, fSubdl;
    private TextView statusText, subdlStatus, osPreview, subdlPreview;
    private View statusDot;
    private LinearLayout osFieldsBox, subdlFieldsBox;
    private TextView osSaveBtn, osCancelBtn, osEditBtn, osDisconnectBtn;
    private TextView subdlSaveBtn, subdlCancelBtn, subdlEditBtn, subdlDisconnectBtn;
    private boolean testing, subdlTesting, osEditing, subdlEditing;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
        fillFields();
        refreshStatus(true);
        refreshSubdlStatus(true);
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private LinearLayout.LayoutParams rowLp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(top);
        return p;
    }

    private TextView pill(String label, boolean primary, View.OnClickListener click) {
        TextView t = Theme.pill(this, label, primary);
        t.setOnClickListener(click);
        return t;
    }

    private View build() {
        ScrollView sv = new ScrollView(this);
        Theme.applyBackground(sv);
        sv.setFillViewport(true);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(16), dp(24), dp(16), dp(24));
        sv.addView(wrap, new ViewGroup.LayoutParams(MATCH, WRAP));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        card.setBackground(Theme.rounded(this, Theme.SURFACE, 24));
        int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(600));
        wrap.addView(card, new FrameLayout.LayoutParams(maxW, WRAP, Gravity.CENTER_HORIZONTAL));

        // Header: subtitle icon tile + title + live connection status.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tile = new LinearLayout(this);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(Theme.rounded(this, Theme.SURFACE_HI, 14));
        tile.addView(Theme.icon(this, R.drawable.ic_nav_subs, 26, Theme.BRAND_SOFT));
        head.addView(tile, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout headTexts = new LinearLayout(this);
        headTexts.setOrientation(LinearLayout.VERTICAL);
        headTexts.addView(Theme.text(this, getString(R.string.os_title), 18, Theme.TEXT, true));
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(Theme.MUTED);
        statusDot.setBackground(dotBg);
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        statusText = Theme.text(this, "", 13, Theme.MUTED, false);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(WRAP, WRAP, 1f);
        stlp.setMarginStart(dp(8));
        statusRow.addView(statusText, stlp);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        srlp.topMargin = dp(5);
        headTexts.addView(statusRow, srlp);
        osPreview = Theme.text(this, "", 11, Theme.MUTED, false);
        LinearLayout.LayoutParams oplp = new LinearLayout.LayoutParams(MATCH, WRAP);
        oplp.topMargin = dp(2);
        headTexts.addView(osPreview, oplp);
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        htlp.setMarginStart(dp(14));
        head.addView(headTexts, htlp);
        card.addView(head, rowLp(2));

        TextView note = Theme.text(this, getString(R.string.os_note), 12, Theme.MUTED, false);
        card.addView(note, rowLp(14));

        // Credential fields (edit/initial mode only; hidden behind the connected card).
        // The API key is masked like a password — never shown in plain text.
        osFieldsBox = new LinearLayout(this);
        osFieldsBox.setOrientation(LinearLayout.VERTICAL);
        fKey = Theme.field(this, getString(R.string.os_key_hint), Theme.INPUT_PASSWORD);
        osFieldsBox.addView(fKey, rowLp(0));
        fUser = Theme.field(this, getString(R.string.os_user_hint), Theme.INPUT_TEXT);
        osFieldsBox.addView(fUser, rowLp(10));
        fPass = Theme.field(this, getString(R.string.os_pass_hint), Theme.INPUT_PASSWORD);
        osFieldsBox.addView(fPass, rowLp(10));
        card.addView(osFieldsBox, rowLp(14));

        osSaveBtn = pill(getString(R.string.os_save_connect), true, v -> saveAndTest());
        card.addView(osSaveBtn, rowLp(16));
        osCancelBtn = pill(getString(R.string.subs_cancel), false, v -> cancelOsEdit());
        card.addView(osCancelBtn, rowLp(10));
        osEditBtn = pill(getString(R.string.subs_edit), false, v -> {
            osEditing = true;
            applyOsMode();
        });
        card.addView(osEditBtn, rowLp(16));
        osDisconnectBtn = pill(getString(R.string.os_disconnect), false, v -> confirmDisconnectOs());
        osDisconnectBtn.setTextColor(Theme.DANGER);
        card.addView(osDisconnectBtn, rowLp(10));

        card.addView(pill(getString(R.string.os_get_key), false, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.opensubtitles.org")));
            } catch (Exception e) {
                Toast.makeText(OpenSubsActivity.this, R.string.os_open_failed, Toast.LENGTH_SHORT).show();
            }
        }), rowLp(10));

        // Second source: SubDL (key only, independent of the OpenSubtitles account).
        card.addView(Theme.text(this, getString(R.string.subdl_title), 16, Theme.TEXT, true), rowLp(22));
        card.addView(Theme.text(this, getString(R.string.subdl_note), 12, Theme.MUTED, false), rowLp(4));
        subdlFieldsBox = new LinearLayout(this);
        subdlFieldsBox.setOrientation(LinearLayout.VERTICAL);
        fSubdl = Theme.field(this, getString(R.string.subdl_key_hint), Theme.INPUT_PASSWORD);
        subdlFieldsBox.addView(fSubdl, rowLp(0));
        card.addView(subdlFieldsBox, rowLp(10));
        subdlStatus = Theme.text(this, "", 13, Theme.MUTED, false);
        card.addView(subdlStatus, rowLp(8));
        subdlPreview = Theme.text(this, "", 11, Theme.MUTED, false);
        card.addView(subdlPreview, rowLp(2));
        subdlSaveBtn = pill(getString(R.string.os_save_connect), true, v -> saveSubdl());
        card.addView(subdlSaveBtn, rowLp(10));
        subdlCancelBtn = pill(getString(R.string.subs_cancel), false, v -> cancelSubdlEdit());
        card.addView(subdlCancelBtn, rowLp(10));
        subdlEditBtn = pill(getString(R.string.subs_edit), false, v -> {
            subdlEditing = true;
            applySubdlMode();
        });
        card.addView(subdlEditBtn, rowLp(10));
        subdlDisconnectBtn = pill(getString(R.string.os_disconnect), false, v -> confirmDisconnectSubdl());
        subdlDisconnectBtn.setTextColor(Theme.DANGER);
        card.addView(subdlDisconnectBtn, rowLp(10));

        card.addView(pill(getString(R.string.player_back), false, v -> finish()), rowLp(18));
        return sv;
    }

    /** Pre-fill every field from what is stored on this device (password stays masked). */
    private void fillFields() {
        String k = StoreSession.accountPref("os_api_key");
        if (k != null && !k.isEmpty()) fKey.setText(k);
        String u = StoreSession.accountPref("os_user");
        if (u != null && !u.isEmpty()) fUser.setText(u);
        String p = StoreSession.accountPref("os_pass");
        if (p != null && !p.isEmpty()) fPass.setText(p);
        String sk = StoreSession.accountPref("subdl_key");
        if (sk != null && !sk.isEmpty()) fSubdl.setText(sk);
    }

    private void setDot(int color) {
        if (statusDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) statusDot.getBackground()).setColor(color);
        }
    }

    private static String maskedKey(String k) {
        if (k == null || k.length() <= 8) return "••••";
        return k.substring(0, 4) + "••••" + k.substring(k.length() - 4);
    }

    private boolean osHasToken() {
        String t = StoreSession.accountPref("os_token");
        return t != null && !t.isEmpty();
    }

    private boolean subdlOk() {
        return "1".equals(StoreSession.accountPref("subdl_ok"));
    }

    /**
     * Connected-card mode: while a verified login token exists (and the user is not
     * editing), the credential fields and Save button are hidden entirely — only the
     * identity header, a masked key preview, Edit and Disconnect remain. Nobody can
     * accidentally (or casually) overwrite working credentials from this screen.
     */
    private void applyOsMode() {
        boolean card = !osEditing && osHasToken();
        osFieldsBox.setVisibility(card ? View.GONE : View.VISIBLE);
        osSaveBtn.setVisibility(card ? View.GONE : View.VISIBLE);
        osEditBtn.setVisibility(card ? View.VISIBLE : View.GONE);
        osCancelBtn.setVisibility(!card && osEditing && osHasToken() ? View.VISIBLE : View.GONE);
        osDisconnectBtn.setVisibility(OpenSubsClient.configured() ? View.VISIBLE : View.GONE);
        if (card) {
            osPreview.setText(getString(R.string.subs_key_preview,
                    maskedKey(StoreSession.accountPref("os_api_key"))));
            osPreview.setVisibility(View.VISIBLE);
        } else {
            osPreview.setVisibility(View.GONE);
        }
    }

    /** SubDL mirror of {@link #applyOsMode}, keyed on the persisted verified flag. */
    private void applySubdlMode() {
        boolean card = !subdlEditing && SubDlClient.configured() && subdlOk();
        subdlFieldsBox.setVisibility(card ? View.GONE : View.VISIBLE);
        subdlSaveBtn.setVisibility(card ? View.GONE : View.VISIBLE);
        subdlEditBtn.setVisibility(card ? View.VISIBLE : View.GONE);
        subdlCancelBtn.setVisibility(!card && subdlEditing && subdlOk() ? View.VISIBLE : View.GONE);
        subdlDisconnectBtn.setVisibility(SubDlClient.configured() ? View.VISIBLE : View.GONE);
        if (card) {
            subdlPreview.setText(getString(R.string.subs_key_preview,
                    maskedKey(StoreSession.accountPref("subdl_key"))));
            subdlPreview.setVisibility(View.VISIBLE);
        } else {
            subdlPreview.setVisibility(View.GONE);
        }
    }

    private void confirmDisconnectOs() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.subs_confirm_title)
                .setMessage(R.string.subs_confirm_msg)
                .setPositiveButton(R.string.os_disconnect, (d, w) -> doDisconnectOs())
                .setNegativeButton(R.string.subs_cancel, null)
                .show();
    }

    private void confirmDisconnectSubdl() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.subs_confirm_title)
                .setMessage(R.string.subs_confirm_msg)
                .setPositiveButton(R.string.os_disconnect, (d, w) -> doDisconnectSubdl())
                .setNegativeButton(R.string.subs_cancel, null)
                .show();
    }

    private void cancelOsEdit() {
        fillFields(); // discard unsaved edits, restore the stored values
        osEditing = false;
        refreshStatus(false);
    }

    private void cancelSubdlEdit() {
        fillFields();
        subdlEditing = false;
        refreshSubdlStatus(false);
    }

    /**
     * Show the current state immediately; with {@code autoTest} the stored login
     * is re-verified in the background so opening the page ends on Connected/Failed.
     */
    private void refreshStatus(boolean autoTest) {
        if (!OpenSubsClient.configured()) {
            osEditing = false;
            statusText.setText(R.string.os_not_connected);
            statusText.setTextColor(Theme.MUTED);
            setDot(Theme.MUTED);
            applyOsMode();
            return;
        }
        String user = StoreSession.accountPref("os_user");
        String token = StoreSession.accountPref("os_token");
        if (token != null && !token.isEmpty()) {
            statusText.setText(getString(R.string.os_connected, user == null ? "" : user));
            statusText.setTextColor(GREEN);
            setDot(GREEN);
        } else {
            statusText.setText(R.string.os_not_tested);
            statusText.setTextColor(Theme.MUTED);
            setDot(Theme.MUTED);
        }
        applyOsMode();
        if (autoTest && !testing) runTest();
    }

    private void runTest() {
        testing = true;
        statusText.setText(R.string.test_testing);
        statusText.setTextColor(Theme.MUTED);
        setDot(Theme.MUTED);
        new Thread(() -> {
            final String err = OpenSubsClient.testConnection();
            final String user = StoreSession.accountPref("os_user");
            runOnUiThread(() -> {
                testing = false;
                if (isFinishing()) return;
                if (err == null) {
                    statusText.setText(getString(R.string.os_connected, user == null ? "" : user));
                    statusText.setTextColor(GREEN);
                    setDot(GREEN);
                    osEditing = false;
                } else {
                    statusText.setText(getString(R.string.os_failed, err));
                    statusText.setTextColor(Theme.DANGER);
                    setDot(Theme.DANGER);
                    osEditing = true; // failed check: show fields so credentials can be fixed
                }
                applyOsMode();
            });
        }).start();
    }

    /**
     * Safe save: the candidate credentials are proven with a real login FIRST;
     * they are stored only on success, so a typo can never break a working login.
     */
    private void saveAndTest() {
        if (testing) return;
        final String k = fKey.getText().toString().trim();
        final String u = fUser.getText().toString().trim();
        String p = fPass.getText().toString();
        if (p.isEmpty()) {
            String sp = StoreSession.accountPref("os_pass");
            p = sp == null ? "" : sp; // blank field = keep the stored password
        }
        final String fp = p;
        if (k.isEmpty() || u.isEmpty() || fp.isEmpty()) {
            statusText.setText(R.string.os_not_connected);
            statusText.setTextColor(Theme.MUTED);
            setDot(Theme.MUTED);
            return;
        }
        testing = true;
        statusText.setText(R.string.test_testing);
        statusText.setTextColor(Theme.MUTED);
        setDot(Theme.MUTED);
        new Thread(() -> {
            final String err = OpenSubsClient.testConnection(k, u, fp);
            runOnUiThread(() -> {
                testing = false;
                if (isFinishing()) return;
                if (err == null) {
                    // Proven: only now persist (token already stored by the test).
                    StoreSession.putAccountPref("os_api_key", k);
                    StoreSession.putAccountPref("os_user", u);
                    StoreSession.putAccountPref("os_pass", fp);
                    osEditing = false;
                    Toast.makeText(OpenSubsActivity.this, R.string.acct_saved, Toast.LENGTH_SHORT).show();
                    refreshStatus(false);
                } else {
                    statusText.setText(getString(R.string.os_failed, err));
                    statusText.setTextColor(Theme.DANGER);
                    setDot(Theme.DANGER);
                    osEditing = true;
                    applyOsMode();
                }
            });
        }).start();
    }

    /** SubDL status line: auto-verifies the stored key on page open, like OpenSubtitles above. */
    private void refreshSubdlStatus(boolean autoTest) {
        if (!SubDlClient.configured()) {
            subdlEditing = false;
            subdlStatus.setText(R.string.os_not_connected);
            subdlStatus.setTextColor(Theme.MUTED);
            applySubdlMode();
            return;
        }
        if (subdlOk()) {
            subdlStatus.setText(R.string.subdl_connected);
            subdlStatus.setTextColor(GREEN);
        } else {
            subdlStatus.setText(R.string.os_not_tested);
            subdlStatus.setTextColor(Theme.MUTED);
        }
        applySubdlMode();
        if (autoTest && !subdlTesting) runSubdlTest();
    }

    private void runSubdlTest() {
        subdlTesting = true;
        subdlStatus.setText(R.string.test_testing);
        subdlStatus.setTextColor(Theme.MUTED);
        new Thread(() -> {
            final String err = SubDlClient.testConnection();
            runOnUiThread(() -> {
                subdlTesting = false;
                if (isFinishing()) return;
                if (err == null) {
                    StoreSession.putAccountPref("subdl_ok", "1");
                    subdlStatus.setText(R.string.subdl_connected);
                    subdlStatus.setTextColor(GREEN);
                    subdlEditing = false;
                } else {
                    StoreSession.putAccountPref("subdl_ok", "");
                    subdlStatus.setText(getString(R.string.subdl_failed, err));
                    subdlStatus.setTextColor(Theme.DANGER);
                    subdlEditing = true; // failed check: show the field so the key can be fixed
                }
                applySubdlMode();
            });
        }).start();
    }

    /** Safe save: prove the candidate key with /me FIRST; store it only on success. */
    private void saveSubdl() {
        if (subdlTesting) return;
        final String cand = fSubdl.getText().toString().trim();
        if (cand.isEmpty()) { // saving an empty field is an explicit clear
            doDisconnectSubdl();
            return;
        }
        subdlTesting = true;
        subdlStatus.setText(R.string.test_testing);
        subdlStatus.setTextColor(Theme.MUTED);
        new Thread(() -> {
            final String err = SubDlClient.testConnection(cand);
            runOnUiThread(() -> {
                subdlTesting = false;
                if (isFinishing()) return;
                if (err == null) {
                    StoreSession.putAccountPref("subdl_key", cand);
                    StoreSession.putAccountPref("subdl_ok", "1");
                    subdlEditing = false;
                    Toast.makeText(OpenSubsActivity.this, R.string.acct_saved, Toast.LENGTH_SHORT).show();
                    refreshSubdlStatus(false);
                } else {
                    subdlStatus.setText(getString(R.string.subdl_failed, err));
                    subdlStatus.setTextColor(Theme.DANGER);
                    subdlEditing = true;
                    applySubdlMode();
                }
            });
        }).start();
    }

    private void doDisconnectOs() {
        StoreSession.putAccountPref("os_api_key", "");
        StoreSession.putAccountPref("os_user", "");
        StoreSession.putAccountPref("os_pass", "");
        StoreSession.putAccountPref("os_token", "");
        fKey.setText("");
        fUser.setText("");
        fPass.setText("");
        osEditing = false;
        Toast.makeText(this, R.string.status_disconnected, Toast.LENGTH_SHORT).show();
        refreshStatus(false);
    }

    private void doDisconnectSubdl() {
        StoreSession.putAccountPref("subdl_key", "");
        StoreSession.putAccountPref("subdl_ok", "");
        fSubdl.setText("");
        subdlEditing = false;
        Toast.makeText(this, R.string.status_disconnected, Toast.LENGTH_SHORT).show();
        refreshSubdlStatus(false);
    }
}
