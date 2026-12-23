package dev.layali.tv;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;

/** Live channels adapter extracted from PlayerActivity. */
final class PlayerChannelsAdapter extends RecyclerView.Adapter<PlayerChannelsAdapter.Holder> {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final PlayerActivity a;
    PlayerChannelsAdapter(PlayerActivity a) { this.a = a; }

    final class Holder extends RecyclerView.ViewHolder {
        final TextView row;
        Holder(TextView v) { super(v); row = v; }
    }


        @Override public PlayerChannelsAdapter.Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            TextView row = Theme.pill(a, "", false);
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setSingleLine(false);
            row.setMaxLines(2);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = a.dp(6);
            lp.bottomMargin = a.dp(6);
            row.setLayoutParams(lp);
            return new PlayerChannelsAdapter.Holder(row);
        }

        @Override public void onBindViewHolder(final PlayerChannelsAdapter.Holder holder, int position) {
            if (a.list == null || position < 0 || position >= a.channelShown.size()) return;
            final int idx = a.channelShown.get(position);
            if (idx < 0 || idx >= a.list.size()) return;
            Channel c = a.list.get(idx);
            String name = c.name == null || c.name.trim().isEmpty() ? "?" : c.name.trim();
            StringBuilder text = new StringBuilder();
            text.append(ZapPolicy.number(idx)).append("  ").append(name);
            if (StoreFavourites.isFav(c)) text.append("  \u2605");
            java.util.List<EpgProgramme> epg = CatalogEpg.epgFor(c);
            if (epg != null && !epg.isEmpty()) {
                long now = System.currentTimeMillis();
                EpgProgramme cur = CatalogEpg.currentProgramme(epg, now);
                EpgProgramme nxt = CatalogEpg.nextProgramme(epg, now);
                if (cur != null) {
                    text.append("\n").append(a.getString(R.string.epg_now)).append(": ").append(cur.title);
                    if (nxt != null) text.append("  \u00B7  ").append(a.getString(R.string.epg_next)).append(": ").append(nxt.title);
                } else if (nxt != null) {
                    text.append("\n").append(a.getString(R.string.epg_next)).append(": ").append(nxt.title);
                }
            }
            holder.row.setText(text.toString());
            Theme.setPillActive(holder.row, idx == a.pos);
            holder.row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { a.pickChannel(idx); }
            });
        }

        @Override public int getItemCount() {
            return a.channelShown.size();
        }
}
