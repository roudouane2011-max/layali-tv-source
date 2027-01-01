package dev.layali.tv;

import android.content.Context;

import org.libtorrent4j.FileStorage;
import org.libtorrent4j.Priority;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * Torrent playback engine — DIRECT flavour only (owner decision
 * 2027-01-01: torrent in the direct version only, Play stays clean;
 * the play source set carries a stub with the same signature and no
 * torrent code or native library).
 *
 * A Stremio addon stream carrying only an infoHash (e.g. MediaFusion
 * without a Debrid account) is downloaded sequentially with
 * libtorrent and served to the internal player over a 127.0.0.1 HTTP
 * server with Range support, waiting for pieces as the player reads.
 * Only the requested file downloads; everything else is IGNORE.
 * Cache lives in the app cache dir and is capped by pruning old
 * torrent folders on each resolve.
 */
public final class TorrentEngine {
    private TorrentEngine() {}

    private static Context appCtx;
    private static SessionManager session;
    private static ServerSocket server;
    private static volatile File serveFile;
    private static volatile TorrentHandle serveHandle;
    private static volatile FileStorage serveFs;
    private static volatile int serveFileIdx;

    public static void init(Context ctx) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
    }

    public static boolean available() { return true; }

    /** Blocking resolve (call off the UI thread): magnet -> metadata ->
     *  sequential download of one file -> local HTTP URL for the player. */
    public static synchronized String resolve(String infoHash, int fileIdx,
            List<String> trackers) throws Exception {
        if (appCtx == null) throw new IOException("torrent-only");
        if (infoHash == null || infoHash.isEmpty()) throw new IOException("torrent-only");
        File dir = new File(appCtx.getCacheDir(), "torrent");
        if (!dir.exists()) dir.mkdirs();
        prune(dir);
        if (session == null) {
            session = new SessionManager();
            session.start();
        }
        StringBuilder magnet = new StringBuilder("magnet:?xt=urn:btih:")
                .append(infoHash);
        if (trackers != null) {
            for (String tr : trackers) {
                if (tr == null || tr.isEmpty()) continue;
                magnet.append("&tr=").append(URLEncoder.encode(tr, "UTF-8"));
            }
        }
        byte[] meta = session.fetchMagnet(magnet.toString(), 60, dir);
        if (meta == null) throw new IOException("torrent-no-metadata");
        TorrentInfo ti = new TorrentInfo(meta);
        FileStorage fs = ti.files();
        int idx = fileIdx;
        if (idx < 0 || idx >= fs.numFiles()) idx = largestVideo(fs);
        if (idx < 0) throw new IOException("torrent-no-video");
        Priority[] prio = Priority.array(Priority.IGNORE, fs.numFiles());
        prio[idx] = Priority.TOP_PRIORITY;
        session.download(ti, dir);
        TorrentHandle th = null;
        for (int i = 0; i < 50 && th == null; i++) {
            th = session.find(ti.infoHash());
            if (th == null) Thread.sleep(200);
        }
        if (th == null) throw new IOException("torrent-no-handle");
        th.prioritizeFiles(prio);
        th.resume();
        int firstPiece = fs.pieceIndexAtFile(idx);
        int lastPiece = fs.lastPieceIndexAtFile(idx);
        try { th.setSequentialRange(firstPiece, lastPiece); } catch (Throwable ignored) {}
        // Wait for the head (and tail, where MP4 moov often lives) so the
        // player can open the container; the HTTP server waits for the
        // rest piece by piece while playing.
        long deadline = System.currentTimeMillis() + 90_000;
        while (System.currentTimeMillis() < deadline) {
            if (th.havePiece(firstPiece)
                    && (lastPiece <= firstPiece || th.havePiece(lastPiece))) break;
            Thread.sleep(500);
        }
        File f = new File(dir, fs.filePath(idx));
        serveFile = f;
        serveHandle = th;
        serveFs = fs;
        serveFileIdx = idx;
        ensureServer();
        Guard.log(Level.INFO, "torrent", "serving file idx " + idx
                + " of " + fs.numFiles() + " (size " + fs.fileSize(idx) + ")");
        return "http://127.0.0.1:" + server.getLocalPort() + "/stream";
    }

    private static int largestVideo(FileStorage fs) {
        int best = -1;
        long bestSize = -1;
        for (int i = 0; i < fs.numFiles(); i++) {
            String n = fs.fileName(i).toLowerCase(java.util.Locale.ROOT);
            if (!(n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi")
                    || n.endsWith(".webm") || n.endsWith(".mov") || n.endsWith(".ts")))
                continue;
            if (fs.fileSize(i) > bestSize) { bestSize = fs.fileSize(i); best = i; }
        }
        return best;
    }

    /** Keep at most ~2 GB of torrent cache: delete oldest folders first. */
    private static void prune(File dir) {
        try {
            File[] kids = dir.listFiles();
            if (kids == null) return;
            java.util.Arrays.sort(kids, (a, b) ->
                    Long.compare(a.lastModified(), b.lastModified()));
            long total = 0;
            for (File k : kids) total += sizeOf(k);
            for (File k : kids) {
                if (total <= 2_000_000_000L) break;
                long s = sizeOf(k);
                deleteRec(k);
                total -= s;
            }
        } catch (Throwable ignored) { Guard.ignored("torrent", ignored); }
    }

    private static long sizeOf(File f) {
        if (f.isFile()) return f.length();
        long t = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) t += sizeOf(k);
        return t;
    }

    private static void deleteRec(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRec(k);
        f.delete();
    }

    private static void ensureServer() throws IOException {
        if (server != null && !server.isClosed()) return;
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    new Thread(() -> serve(s)).start();
                } catch (IOException e) {
                    return;
                }
            }
        }, "torrent-http");
        t.setDaemon(true);
        t.start();
    }

    private static void serve(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(120_000);
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    sock.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            long start = 0;
            long end = -1;
            while (line != null && !line.isEmpty()) {
                if (line.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) {
                    String v = line.substring(6).trim();
                    if (v.startsWith("bytes=")) {
                        String[] parts = v.substring(6).split("-", 2);
                        try {
                            if (!parts[0].isEmpty()) start = Long.parseLong(parts[0]);
                            if (parts.length > 1 && !parts[1].isEmpty())
                                end = Long.parseLong(parts[1]);
                        } catch (NumberFormatException ignored) {}
                    }
                }
                line = r.readLine();
            }
            File f = serveFile;
            FileStorage fs = serveFs;
            TorrentHandle th = serveHandle;
            if (f == null || fs == null) return;
            long size = fs.fileSize(serveFileIdx);
            if (end < 0 || end >= size) end = size - 1;
            if (start > end) start = end;
            OutputStream out = sock.getOutputStream();
            String head = "HTTP/1.1 206 Partial Content\r\n"
                    + "Content-Type: video/mp4\r\n"
                    + "Accept-Ranges: bytes\r\n"
                    + "Content-Range: bytes " + start + "-" + end + "/" + size + "\r\n"
                    + "Content-Length: " + (end - start + 1) + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.UTF_8));
            long pos = start;
            byte[] buf = new byte[65536];
            while (pos <= end) {
                // Wait for the piece holding pos before reading it.
                if (th != null) {
                    int piece = fs.pieceIndexAtFile(serveFileIdx)
                            + (int) (pos / Math.max(1, fs.pieceLength()));
                    long waitDeadline = System.currentTimeMillis() + 120_000;
                    while (!th.havePiece(piece)
                            && System.currentTimeMillis() < waitDeadline) {
                        Thread.sleep(250);
                    }
                    if (!th.havePiece(piece)) return;
                }
                int want = (int) Math.min(buf.length, end - pos + 1);
                int n;
                try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                    if (raf.length() <= pos) { Thread.sleep(250); continue; }
                    raf.seek(pos);
                    n = raf.read(buf, 0, (int) Math.min(want, raf.length() - pos));
                }
                if (n <= 0) { Thread.sleep(250); continue; }
                out.write(buf, 0, n);
                out.flush();
                pos += n;
            }
        } catch (Throwable ignored) {
            // Player closed the connection (seek/switch): normal.
        }
    }
}
