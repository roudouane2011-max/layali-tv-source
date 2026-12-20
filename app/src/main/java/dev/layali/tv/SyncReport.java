package dev.layali.tv;

/**
 * Honest sync outcome counts (sync fix, 2026-12-14). Pure Java, unit-tested.
 *
 * A completed sync reports exactly what happened: how many remote sources were
 * applied locally, how many remote rows were skipped as invalid, how many
 * sources the cloud copy held, and how many this device now holds/uploads.
 * Zero applied is reported as zero — never dressed up as a sources update.
 * Encoded as "done:applied,invalid,remote,local" for the status line/toast.
 */
public final class SyncReport {
    public final int applied;
    public final int invalid;
    public final int remote;
    public final int local;

    public SyncReport(int applied, int invalid, int remote, int local) {
        this.applied = Math.max(0, applied);
        this.invalid = Math.max(0, invalid);
        this.remote = Math.max(0, remote);
        this.local = Math.max(0, local);
    }

    public String encode() {
        return "done:" + applied + "," + invalid + "," + remote + "," + local;
    }

    /** Parses an encoded report; null when the code is not a done-report. */
    public static SyncReport parse(String code) {
        if (code == null || !code.startsWith("done:")) return null;
        String[] p = code.substring("done:".length()).split(",");
        if (p.length != 4) return null;
        try {
            return new SyncReport(Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                    Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** True only when remote sources actually landed on this device. */
    public boolean sourcesLanded() { return applied > 0; }

    /** Count of rows rejected by validity, from per-row validity flags. */
    public static int countInvalid(boolean[] validFlags) {
        if (validFlags == null) return 0;
        int n = 0;
        for (boolean v : validFlags) if (!v) n++;
        return n;
    }
}
