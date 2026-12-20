package dev.layali.tv.guard;

/** Decides WHY a playback stall happened from what was measured around it. Pure Java. */
public final class Diagnosis {
    public enum Cause { NETWORK, SERVER, DECODER, AUDIO, MEMORY, UI, UNKNOWN }

    public static final class Input {
        public long bufferedBeforeMs;     // buffered media just before the stall
        public long bandwidthBps;         // player bandwidth estimate (0 = unknown)
        public long videoBitrateBps;      // stream bitrate (0 = unknown)
        public int droppedFrames;         // dropped frames in the last 10 s
        public int audioUnderruns;        // audio underruns in the last 10 s
        public int loadErrors;            // load errors in the last 10 s
        public int uiBlocks;              // main-thread blocks in the last 10 s
        public boolean lowMemory;
    }

    private Diagnosis() {}

    public static Cause classify(Input i) {
        if (i.loadErrors > 0) return Cause.SERVER;
        if (i.lowMemory) return Cause.MEMORY;
        if (i.uiBlocks > 0) return Cause.UI;
        if (i.bandwidthBps > 0 && i.videoBitrateBps > 0 && i.bandwidthBps < i.videoBitrateBps * 1.3) {
            return Cause.NETWORK;
        }
        if (i.bufferedBeforeMs < 1500) return Cause.NETWORK;   // buffer ran dry and nothing else explains it
        if (i.droppedFrames >= 15) return Cause.DECODER;
        if (i.audioUnderruns > 0) return Cause.AUDIO;
        return Cause.UNKNOWN;
    }
}
