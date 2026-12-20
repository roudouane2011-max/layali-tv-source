package dev.layali.tv;

/** One EPG entry. Pure Java. */
public final class EpgProgramme {
    public final String channelId, title, desc, category;
    public final long startMs, endMs;

    public EpgProgramme(String channelId, long startMs, long endMs, String title, String desc, String category) {
        this.channelId = channelId == null ? "" : channelId;
        this.startMs = startMs;
        this.endMs = endMs;
        this.title = title == null ? "" : title;
        this.desc = desc == null ? "" : desc;
        this.category = category == null ? "" : category;
    }

    public boolean covers(long nowMs) { return startMs <= nowMs && nowMs < endMs; }
}
