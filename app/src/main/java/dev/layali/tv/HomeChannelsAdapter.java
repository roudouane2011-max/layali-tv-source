package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;

/** Channel grid adapter extracted from HomeActivity. */
final class HomeChannelsAdapter extends RecyclerView.Adapter<HomeActivity.VH> {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final HomeActivity a;
    HomeChannelsAdapter(HomeActivity a) { this.a = a; }
        // Position 0 is the full-span header (hero/continue/rails/chips): one scroller.
        @Override public int getItemCount() { return a.shown.size() + 1; }

        @Override public int getItemViewType(int position) { return position == 0 ? 1 : 0; }

        @Override public HomeActivity.VH onCreateViewHolder(ViewGroup parent, int type) {
            if (type == 1) {
                RecyclerView.LayoutParams hlp2 = new RecyclerView.LayoutParams(MATCH, WRAP);
                a.headerBox.setLayoutParams(hlp2);
                return new HomeActivity.VH(a.headerBox, null, null, null);
            }
            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClipChildren(false);
            card.setPadding(a.dp(9), a.dp(9), a.dp(9), 0);
            Theme.noClip(card);

            FrameLayout plate = new FrameLayout(a);
            plate.setClipChildren(false);
            plate.setClipToPadding(false);
            ChannelArt art = new ChannelArt(a, 14, 160, 92);
            art.setLogoContain(true); // bounded FIT_CENTER, never cropped
            plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
            card.addView(plate, new LinearLayout.LayoutParams(MATCH, a.dp(92)));
            TextView name = Theme.text(a, "", 14, Theme.TEXT, true);
            if (UiAdaptive.capabilities(a).tv)
                name.setShadowLayer(a.dp(5), 0, a.dp(1), DesignTokens.COLOR_CC12071F);
            a.installCardFocus(card, () -> a.setRowsOverHero(true));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setIncludeFontPadding(false);
            // Channel name visible below the bounded logo.
            LinearLayout.LayoutParams nlp =
                    new LinearLayout.LayoutParams(MATCH, a.dp(22));
            nlp.setMargins(a.dp(3), 0, a.dp(3), 0);
            card.addView(name, nlp);
            TextView sub = Theme.text(a, "", 11, Theme.MUTED, false);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
            slp.setMargins(a.dp(3), a.dp(2), a.dp(3), 0);

            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(MATCH, WRAP);
            lp.setMargins(a.dp(6), a.dp(6), a.dp(6), a.dp(6));
            card.setLayoutParams(lp);
            return new HomeActivity.VH(card, name, sub, art);
        }

        @Override public void onBindViewHolder(final HomeActivity.VH holder, int pos) {
            if (pos == 0) return; // header views are live-updated via their own fields
            final Channel c = a.shown.get(pos - 1);
            holder.name.setText((StoreFavourites.isFav(c) ? "\u2605 " : "")
                    + TmdbPolicy.cleanTitle(c.name));
            int hs = CatalogHealth.healthStateFor(c.url);
            String qb = HomeHelpers.qualityBadge(c.name);
            boolean disc = a.disconnectedLabels.contains(c.sourceName);
            String groupLabel = CategoryLabels.display(a, c.group);
            holder.sub.setText((groupLabel.isEmpty() ? "\u2014" : groupLabel)
                    + (qb.isEmpty() ? "" : " \u00B7 " + qb)
                    + (disc ? " \u00B7 " + a.getString(R.string.channel_unavailable)
                            : (hs >= 2 ? " \u00B7 " + a.getString(R.string.channel_offline) : "")));
            holder.sub.setTextColor(disc ? Theme.MUTED_ALERT : Theme.MUTED);
            A11y.describe(holder.itemView, A11yLabel.card(
                    holder.name.getText().toString(),
                    holder.sub.getText().toString()));
            holder.art.bind(c);
            holder.art.setDimmed(false); // icons full opacity, always
            holder.itemView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = holder.getBindingAdapterPosition();
                    if (p < 1 || p == RecyclerView.NO_POSITION) return;
                    Catalog.get().setPlaylist(new ArrayList<>(a.shown));
                    a.openPlayer(p - 1);
                }
            });
            holder.itemView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    boolean now = StoreFavourites.toggleFav(c);
                    int p = holder.getBindingAdapterPosition();
                    if (now) {
                        Toast.makeText(a, R.string.fav_on,
                                Toast.LENGTH_SHORT).show();
                    } else if (a.favUndoBar != null) {
                        final FavUndo undo = new FavUndo(c.key(), p,
                                System.currentTimeMillis());
                        a.favUndoBar.show(() -> {
                            StoreFavourites.toggleFav(c);
                            int at = undo.restoreIndex(a.shown.size());
                            if (at >= 0) {
                                notifyItemChanged(at);
                                if (a.grid != null) a.grid.scrollToPosition(at);
                            }
                            a.rebuildDiscovery();
                        });
                    }
                    if (p != RecyclerView.NO_POSITION) notifyItemChanged(p);
                    return true;
                }
            });
        }
    }
