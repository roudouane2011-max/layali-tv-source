package dev.layali.tv;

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

/** Extracted static helpers from HomeActivity.java. */
public final class HomeHelpers {
    private HomeHelpers() {}
    public static boolean isInside(View ancestor, View v) {
        while (v != null) {
            if (v == ancestor) return true;
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }

    public static void addUnique(List<Channel> out, Channel c) {
        for (Channel x : out) if (x.key().equals(c.key())) return;
        out.add(c);
    }

    /** The horizontal card strip ("posterRow") inside a row box, or null. */
    public static LinearLayout posterRowIn(View v) {
        if (v instanceof LinearLayout && "posterRow".equals(v.getTag()))
            return (LinearLayout) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                LinearLayout r = posterRowIn(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    public static int focusedRowCardIdx(View focused) {
        View parent = focused == null || !(focused.getParent() instanceof View)
                ? null : (View) focused.getParent();
        if (parent instanceof LinearLayout
                && "posterRow".equals(parent.getTag()))
            return ((LinearLayout) parent).indexOfChild(focused);
        return -1;
    }

    /** Group match honouring ';'-joined provider categories. */
    public static boolean groupMatches(String group, String wanted) {
        if (group == null || wanted == null) return false;
        if (group.equals(wanted)) return true;
        for (String part : group.split(";"))
            if (part.trim().equals(wanted)) return true;
        return false;
    }

    /** Basic featured candidacy: movie/series, clean title, not a live
     *  brand. The backdrop gate is applied after enrichment on TV. */
    public static boolean candidateOk(Channel c) {
        int k = c.kind();
        if (k != Channel.KIND_MOVIE && k != Channel.KIND_SERIES) return false;
        if (Channel.looksLive(c.name, c.group)) return false;
        return TmdbPolicy.cleanTitle(c.name).trim().length() >= 2;
    }

    public static HorizontalScrollView rowScrollInAncestor(View v) {
        android.view.ViewParent parent = v == null ? null : v.getParent();
        while (parent instanceof View) {
            if (parent instanceof HorizontalScrollView)
                return (HorizontalScrollView) parent;
            parent = parent.getParent();
        }
        return null;
    }

    /** "4K"/"FHD"/"HD"/"SD" token from a channel name, "" when none is advertised. */
    public static String qualityBadge(String name) {
        return Theme.qualityBadge(name);
    }

    public static HorizontalScrollView rowScrollIn(View v) {
        if (v instanceof HorizontalScrollView) return (HorizontalScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                HorizontalScrollView r = rowScrollIn(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    public static int countSources() {
        try { return StoreSources.loadSources().size(); } catch (Exception e) { return -1; }
    }

    public static View firstFocusableIn(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        // Clickable leaf only: a HorizontalScrollView is focusable by
        // default and swallowed the Down-to-first-row landing (v1.59 proof).
        if (v.isFocusable() && v.isClickable()
                && !(v instanceof ViewGroup)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstFocusableIn(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }
}
