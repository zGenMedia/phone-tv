package com.zgenmedia.tvhome;

import org.libtorrent4j.FileStorage;
import org.libtorrent4j.Priority;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.Sha1Hash;
import org.libtorrent4j.TorrentFlags;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plays a torrent source in the built-in player.
 *
 * The player only knows how to play an address. So this stands between: it joins the
 * torrent, and serves the one video file in it from an address on this device (loopback,
 * unreachable from outside). The player reads that address like any other, and seeking is
 * a request for a different part of the file, which is fetched ahead of everything else.
 *
 * One torrent at a time, and nothing is kept: what was downloaded is deleted when the
 * player closes. While a film plays, the parts already fetched are shared with other
 * peers, as the protocol expects.
 *
 * No Android classes here on purpose, so it can be run and tested on any machine.
 */
final class TorrentEngine {
    /** How long to wait for the torrent's file list before giving the source up. */
    private static final long METADATA_PATIENCE_MS = 90_000;
    /** How long a single piece may take before the read is abandoned (the player then moves on). */
    private static final long PIECE_PATIENCE_MS = 120_000;
    /** Pieces asked for ahead of the one being read, each a little less urgent than the last. */
    private static final int AHEAD = 8;
    private static final String[] VIDEO = {".mkv", ".mp4", ".m4v", ".avi", ".mov", ".webm", ".ts", ".m2ts", ".wmv", ".mpg", ".mpeg"};

    private static File home;                 // where the playing torrent's data lives
    private static SessionManager session;
    private static ServerSocket server;
    private static Boolean usable;            // whether the native library loads on this device
    /** Trackers and peers each known torrent came with, by info hash. */
    private static final Map<String, List<String>> sources = new ConcurrentHashMap<>();

    /** Held while joining or leaving a torrent, which can take a while; never taken on the main thread. */
    private static final Object swarm = new Object();
    private static Playing current;           // guarded by swarm

    /** The torrent being played, once its contents are known. */
    private static final class Playing {
        String hash;
        TorrentHandle handle;
        TorrentInfo info;
    }

    private TorrentEngine() {}

    /** Whether torrents can be played on this device at all (the engine is built for its processor). */
    static synchronized boolean usable() {
        if (usable == null) {
            try { org.libtorrent4j.LibTorrent.version(); usable = true; }
            catch (Throwable missing) { usable = false; } // UnsatisfiedLinkError on a processor it wasn't built for
        }
        return usable;
    }

    /** True for an address served from here; the player gives these longer to start. */
    /** Bytes a second handed to other people when the viewer hasn't agreed to share. */
    private static final int LEAST_UPLOAD = 4 * 1024;
    private static volatile boolean sharing;

    /** Whether pieces are given back freely while a torrent plays. Takes effect from the next torrent joined. */
    static void share(boolean freely) { sharing = freely; }

    static boolean serves(String url) {
        ServerSocket s = server;
        return s != null && url != null && url.startsWith("http://127.0.0.1:" + s.getLocalPort() + "/");
    }

    /**
     * The address a torrent's video will play from. Nothing is joined or downloaded until
     * the player actually asks for it, so a line-up of spare sources costs nothing.
     *
     * @param dir     a folder this app may fill and empty
     * @param fileIdx which file in the torrent, or -1 for "the video" (the largest one)
     * @param from    the add-on's "sources": trackers as "tracker:udp://…"; anything else is passed over
     * @param name    the file's name if known; only its ending matters, for the player to tell the format
     */
    static synchronized String address(File dir, String infoHash, int fileIdx, List<String> from, String name) throws IOException {
        if (home == null) { home = new File(dir, "torrent"); wipe(home); }
        if (server == null) {
            server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            final ServerSocket listening = server;
            Thread t = new Thread(() -> {
                while (!listening.isClosed()) {
                    try { final Socket s = listening.accept(); new Thread(() -> answer(s), "phonetv-torrent-read").start(); }
                    catch (IOException closed) { return; }
                }
            }, "phonetv-torrent-http");
            t.setDaemon(true);
            t.start();
        }
        String hash = infoHash.toLowerCase(Locale.ROOT);
        sources.put(hash, from == null ? new ArrayList<String>() : new ArrayList<>(from));
        String ending = ".mkv";
        if (name != null) for (String e : VIDEO) if (name.toLowerCase(Locale.ROOT).endsWith(e)) ending = e;
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + hash + "/" + fileIdx + "/video" + ending;
    }

    /** The player has closed: leave the swarm and delete what was fetched. Safe to call when nothing is playing. */
    static void release() {
        if (home == null) return;
        new Thread(() -> {
            synchronized (swarm) { drop(); }
        }, "phonetv-torrent-release").start();
    }

    // ------------------------------------------------------------ joining

    /** Joins the torrent if it isn't the one already playing, and waits until its file list is known. */
    private static Playing join(String hash) throws IOException {
        synchronized (swarm) { return joinLocked(hash); }
    }

    private static Playing joinLocked(String hash) throws IOException {
        if (current != null && current.hash.equals(hash) && current.handle.isValid()) return current;
        drop();
        if (session == null) {
            session = new SessionManager();
            session.start();
        }
        // Zero means "no limit" to the engine, so the least it can be told to give is a trickle.
        session.uploadRateLimit(sharing ? 0 : LEAST_UPLOAD);
        StringBuilder magnet = new StringBuilder("magnet:?xt=urn:btih:").append(hash);
        List<String> from = sources.get(hash);
        if (from != null) for (String s : from) {
            if (s.startsWith("tracker:")) magnet.append("&tr=").append(URLEncoder.encode(s.substring(8), "UTF-8"));
            else if (s.startsWith("peer:")) magnet.append("&x.pe=").append(s.substring(5)); // a peer named outright
        }
        File dir = new File(home, hash);
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("no room for the torrent");
        session.download(magnet.toString(), dir, TorrentFlags.SEQUENTIAL_DOWNLOAD);
        Sha1Hash key = Sha1Hash.parseHex(hash);
        long until = System.currentTimeMillis() + METADATA_PATIENCE_MS;
        TorrentHandle handle = null;
        while (System.currentTimeMillis() < until) {
            if (handle == null || !handle.isValid()) handle = session.find(key);
            if (handle != null && handle.isValid() && handle.status().hasMetadata() && handle.torrentFile() != null) break;
            pause(250);
        }
        if (handle == null || !handle.isValid() || !handle.status().hasMetadata() || handle.torrentFile() == null) {
            if (handle != null && handle.isValid()) session.remove(handle);
            throw new IOException("nobody is sharing this torrent");
        }
        Playing p = new Playing();
        p.hash = hash;
        p.handle = handle;
        p.info = handle.torrentFile();
        current = p;
        return p;
    }

    private static void drop() {
        if (current != null) {
            try { if (current.handle.isValid()) session.remove(current.handle); } catch (RuntimeException gone) { /* already left */ }
            current = null;
            pause(300); // the files are let go a moment after the torrent is
        }
        if (home != null) wipe(home);
    }

    /** The video among a torrent's files: the one asked for, or the largest that looks like video. */
    private static int pick(TorrentInfo info, int wanted) {
        FileStorage files = info.files();
        if (wanted >= 0 && wanted < files.numFiles()) return wanted;
        int best = -1, bestAny = 0;
        for (int i = 0; i < files.numFiles(); i++) {
            String name = files.fileName(i).toLowerCase(Locale.ROOT);
            boolean video = false;
            for (String e : VIDEO) video |= name.endsWith(e);
            if (video && (best < 0 || files.fileSize(i) > files.fileSize(best))) best = i;
            if (files.fileSize(i) > files.fileSize(bestAny)) bestAny = i;
        }
        return best >= 0 ? best : bestAny;
    }

    // ------------------------------------------------------------ serving

    /** One request from the player: "GET /hash/file/video.mkv", usually with a Range. */
    private static void answer(Socket socket) {
        try (Socket s = socket) {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "ISO-8859-1"));
            String first = in.readLine(), line, range = null;
            if (first == null) return;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.ROOT).startsWith("range:")) range = line.substring(6).trim();
            }
            OutputStream out = s.getOutputStream();
            String[] path = first.split(" ").length > 1 ? first.split(" ")[1].split("/") : new String[0];
            if (path.length < 3) { refuse(out, "404 Not Found"); return; }

            Playing p;
            int file;
            try {
                p = join(path[1]);
                file = pick(p.info, Integer.parseInt(path[2]));
            } catch (IOException | RuntimeException nobody) { refuse(out, "504 Gateway Timeout"); return; }

            FileStorage files = p.info.files();
            long size = files.fileSize(file), start = files.fileOffset(file);
            File onDisk = new File(home, p.hash + "/" + files.filePath(file));
            if (size > home.getUsableSpace() + onDisk.length()) { refuse(out, "507 Insufficient Storage"); return; }
            // Only this file is wanted; the rest of the torrent is left alone.
            Priority[] wanted = new Priority[files.numFiles()];
            for (int i = 0; i < wanted.length; i++) wanted[i] = i == file ? Priority.DEFAULT : Priority.IGNORE;
            p.handle.prioritizeFiles(wanted);

            long from = 0, to = size - 1;
            if (range != null && range.startsWith("bytes=")) {
                String[] r = range.substring(6).split("-", -1);
                if (!r[0].isEmpty()) from = Long.parseLong(r[0]);
                if (r.length > 1 && !r[1].isEmpty()) to = Math.min(size - 1, Long.parseLong(r[1]));
            }
            if (from > to || from >= size) { refuse(out, "416 Range Not Satisfiable"); return; }
            out.write(((range != null ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + to + "/" + size + "\r\n" : "HTTP/1.1 200 OK\r\n")
                    + "Content-Length: " + (to - from + 1) + "\r\nContent-Type: " + type(files.fileName(file))
                    + "\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));

            // A new request is the player starting or jumping: what was urgent a moment ago no longer is.
            p.handle.clearPieceDeadlines();
            int pieceLength = p.info.pieceLength(), asked = -1;
            byte[] buf = new byte[64 * 1024];
            RandomAccessFile reader = null;
            try {
                long at = from;
                while (at <= to) {
                    int piece = (int) ((start + at) / pieceLength);
                    if (piece != asked) {
                        // This piece now, the next few right behind it.
                        for (int k = 0; k < AHEAD && piece + k < p.info.numPieces(); k++) p.handle.setPieceDeadline(piece + k, 400 * k);
                        asked = piece;
                    }
                    long waited = 0;
                    while (!p.handle.havePiece(piece)) {
                        if (!p.handle.isValid() || (waited += 100) > PIECE_PATIENCE_MS) return; // hanging up tells the player to move on
                        pause(100);
                    }
                    if (reader == null) reader = open(onDisk);
                    long pieceEnd = (long) (piece + 1) * pieceLength - start; // first byte of the file that isn't in this piece
                    int n = (int) Math.min(buf.length, Math.min(to + 1, pieceEnd) - at);
                    reader.seek(at);
                    reader.readFully(buf, 0, n);
                    out.write(buf, 0, n);
                    at += n;
                }
                out.flush();
            } finally {
                if (reader != null) reader.close();
            }
        } catch (IOException | RuntimeException hungUp) {
            // The player closed the connection: it is seeking, or has stopped. Nothing to do.
        }
    }

    /** A finished piece is on disk a beat after it is reported; the file itself may be that new too. */
    private static RandomAccessFile open(File f) throws IOException {
        for (int tries = 0; tries < 50 && !f.exists(); tries++) pause(100);
        return new RandomAccessFile(f, "r");
    }

    private static void refuse(OutputStream out, String status) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));
        out.flush();
    }

    private static String type(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".mp4") || n.endsWith(".m4v") ? "video/mp4" : n.endsWith(".webm") ? "video/webm"
                : n.endsWith(".avi") ? "video/x-msvideo" : n.endsWith(".ts") || n.endsWith(".m2ts") ? "video/mp2t" : "video/x-matroska";
    }

    private static void wipe(File dir) {
        File[] inside = dir.listFiles();
        if (inside != null) for (File f : inside) {
            if (f.isDirectory()) wipe(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
