package utils;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

import net.minidev.json.JSONArray;
import net.minidev.json.JSONObject;
import net.minidev.json.JSONValue;

/**
 * H2 store behind the Admin > Activity tab (#3741), plus the auto-block list (#3743).
 *
 * - Ingest: every 5 s, new lines of {@code <logs>/<YYYYMMDD>_security.log} are copied in from a saved
 *   (file, byte offset). Identical events (ip, port, type, user, status, detail) within 60 s collapse into
 *   one row (cnt++).
 *   A lost or corrupt DB is rebuilt from the log files on disk.
 * - Retention: 90 days, for rows and for log files (deleted by exact dated name only).
 * - Auto-block: a probe burst blocks the IP for {@code autoblock.minutes} when {@code autoblock.enabled}
 *   (default off). The hot-path check is an in-memory map; the DB only persists it.
 *
 * All DB access goes through one connection under {@link #LOCK}; traffic is tiny.
 */
public final class SecurityStore {

    private SecurityStore() { }

    static final long RETENTION_MS = 90L * 24 * 60 * 60 * 1000;
    static final long COLLAPSE_MS = 60_000;
    static final Set<String> SEVS = new HashSet<>(Arrays.asList("critical", "high", "medium", "low"));
    static final Set<String> ACTORS = new HashSet<>(Arrays.asList("unauth", "auth", "admin"));

    private static final Object LOCK = new Object();
    private static Connection conn;
    private static String dbDir, logsDir;

    // settings (cached; defaults apply until the DB is open)
    private static volatile boolean autoblock = false;
    private static volatile int blockMinutes = 1440;
    private static volatile int burstThreshold = 20;
    private static volatile int burstWindowS = 60;

    // auto-block hot path
    private static final ConcurrentHashMap<String, Long> BLOCKED = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicLong> HITS = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String> EXPIRED = new ConcurrentLinkedQueue<>();
    private static final Set<String> NOTIFIED = ConcurrentHashMap.newKeySet();   // one blocked_request event per block

    // collapse window: ip|type|detail -> {row id, last ts}
    private static final Map<String, long[]> RECENT = new HashMap<>();
    private static long lastRetention = 0;

    public static int burstThreshold() { return burstThreshold; }
    public static int burstWindowSeconds() { return burstWindowS; }
    public static boolean autoblockEnabled() { return autoblock; }

    static void start(String db, String logs) {
        dbDir = db;
        logsDir = logs;
        Thread t = new Thread(SecurityStore::loop, "security-log-ingester");
        t.setDaemon(true);
        t.start();
    }

    // ---- connection / schema ----

    private static Connection db() throws Exception {
        if (conn != null && !conn.isClosed()) return conn;
        File dir = new File(dbDir);
        dir.mkdirs();
        SecurityLog.restrict(dir);
        String url = "jdbc:h2:file:" + new File(dir, "activity").getCanonicalPath();
        Class.forName("org.h2.Driver");
        try {
            conn = DriverManager.getConnection(url, "sa", "");
            schema(conn);
        } catch (Exception e) {
            // corrupt or unreadable: move it aside and rebuild from the log files (the source of truth)
            System.err.println("[SecurityStore] DB unusable, rebuilding from logs: " + e);
            try { if (conn != null) conn.close(); } catch (Exception ignored) { }
            File f = new File(dir, "activity.mv.db");
            if (f.exists()) f.renameTo(new File(dir, "activity.mv.db.corrupt-" + System.currentTimeMillis()));
            conn = DriverManager.getConnection(url, "sa", "");
            schema(conn);
        }
        File f = new File(dir, "activity.mv.db");
        if (f.exists()) SecurityLog.restrict(f);
        loadSettings();
        loadBlocks();
        return conn;
    }

    private static void schema(Connection c) throws Exception {
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS events(id BIGINT AUTO_INCREMENT PRIMARY KEY, ts BIGINT NOT NULL,"
                    + " ts_last BIGINT NOT NULL, sev VARCHAR(10), actor VARCHAR(8), cat VARCHAR(16), etype VARCHAR(40),"
                    + " ip VARCHAR(64), port INT, usr VARCHAR(80), detail VARCHAR(600), status INT, cnt INT DEFAULT 1)");
            st.execute("CREATE INDEX IF NOT EXISTS ev_ts ON events(ts)");
            st.execute("CREATE INDEX IF NOT EXISTS ev_sev ON events(sev, ts)");
            st.execute("CREATE INDEX IF NOT EXISTS ev_actor ON events(actor, ts)");
            st.execute("CREATE INDEX IF NOT EXISTS ev_ip ON events(ip, ts)");
            st.execute("CREATE TABLE IF NOT EXISTS blocked_ips(ip VARCHAR(64) PRIMARY KEY, since_ts BIGINT, expires BIGINT,"
                    + " reason VARCHAR(200), by_user VARCHAR(80), active BOOLEAN, hits BIGINT DEFAULT 0)");
            st.execute("CREATE TABLE IF NOT EXISTS settings(k VARCHAR(64) PRIMARY KEY, v VARCHAR(200))");
        }
    }

    private static String setting(String k, String dflt) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT v FROM settings WHERE k=?")) {
            ps.setString(1, k);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : dflt; }
        }
    }

    private static void putSetting(String k, String v) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("MERGE INTO settings(k, v) KEY(k) VALUES(?, ?)")) {
            ps.setString(1, k);
            ps.setString(2, v);
            ps.executeUpdate();
        }
    }

    private static void loadSettings() throws Exception {
        autoblock = Boolean.parseBoolean(setting("autoblock.enabled", "false"));
        blockMinutes = Integer.parseInt(setting("autoblock.minutes", "1440"));
        burstThreshold = Integer.parseInt(setting("burst.threshold", "20"));
        burstWindowS = Integer.parseInt(setting("burst.window_s", "60"));
    }

    private static void loadBlocks() throws Exception {
        long now = System.currentTimeMillis();
        try (PreparedStatement ps = conn.prepareStatement("SELECT ip, expires FROM blocked_ips WHERE active AND expires > ?")) {
            ps.setLong(1, now);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) BLOCKED.put(rs.getString(1), rs.getLong(2)); }
        }
    }

    // ---- ingester ----

    private static void loop() {
        while (true) {
            try {
                ingestOnce();
                synchronized (LOCK) {
                    db();
                    flushBlockState();
                    if (System.currentTimeMillis() - lastRetention > 24L * 60 * 60 * 1000) retention();
                }
                SecurityLog.pruneState();
            } catch (Throwable e) {
                System.err.println("[SecurityStore] " + e);
            }
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
        }
    }

    /** Copy new log lines into the DB. Called by the loop and before every query, so the tab is current. */
    public static void ingestOnce() throws Exception {
        synchronized (LOCK) {
            db();
            File[] files = new File(logsDir).listFiles((d, n) -> n.matches("\\d{8}_security\\.log"));
            if (files == null || files.length == 0) return;
            Arrays.sort(files);
            String curFile = setting("ingest.file", "");
            long curOff = Long.parseLong(setting("ingest.offset", "0"));
            boolean auto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                for (File f : files) {
                    if (f.getName().compareTo(curFile) < 0) continue;      // already fully ingested
                    long off = f.getName().equals(curFile) ? curOff : 0;
                    if (f.length() < off) off = 0;                          // file was replaced
                    if (f.length() == off) { curFile = f.getName(); curOff = off; continue; }
                    long used = ingestFile(f, off);
                    curFile = f.getName();
                    curOff = off + used;
                }
                putSetting("ingest.file", curFile);
                putSetting("ingest.offset", String.valueOf(curOff));
                conn.commit();
            } catch (Exception e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(auto);
            }
        }
    }

    /** @return bytes consumed (complete lines only) */
    private static long ingestFile(File f, long off) throws Exception {
        byte[] buf;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = Math.min(raf.length() - off, 8L * 1024 * 1024);   // at most 8 MB per pass
            buf = new byte[(int) len];
            raf.seek(off);
            raf.readFully(buf);
        }
        int end = buf.length;
        while (end > 0 && buf[end - 1] != '\n') end--;                   // keep a partial last line for next time
        if (end == 0) return 0;
        String chunk = new String(buf, 0, end, StandardCharsets.UTF_8);
        long cutoff = System.currentTimeMillis() - RETENTION_MS;
        try (PreparedStatement ins = conn.prepareStatement(
                "INSERT INTO events(ts, ts_last, sev, actor, cat, etype, ip, port, usr, detail, status, cnt)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,1)", Statement.RETURN_GENERATED_KEYS);
             PreparedStatement upd = conn.prepareStatement("UPDATE events SET cnt=cnt+1, ts_last=? WHERE id=?")) {
            for (String line : chunk.split("\n")) {
                if (line.trim().isEmpty()) continue;
                Object parsed;
                try { parsed = JSONValue.parse(line); } catch (Throwable e) { continue; }
                if (!(parsed instanceof JSONObject)) continue;
                JSONObject o = (JSONObject) parsed;
                long ts = num(o.get("ts"));
                if (ts < cutoff) continue;
                String type = str(o.get("type")), ip = str(o.get("ip")), detail = str(o.get("detail"));
                // identical = same client, port, event, user, status and detail (two users' logins must not merge)
                String key = ip + "|" + num(o.get("port")) + "|" + type + "|" + str(o.get("user")) + "|" + num(o.get("status")) + "|" + detail;
                long[] prev = RECENT.get(key);
                if (prev != null && ts - prev[1] <= COLLAPSE_MS) {
                    upd.setLong(1, ts);
                    upd.setLong(2, prev[0]);
                    upd.executeUpdate();
                    prev[1] = ts;
                    continue;
                }
                ins.setLong(1, ts);
                ins.setLong(2, ts);
                ins.setString(3, str(o.get("sev")));
                ins.setString(4, str(o.get("actor")));
                ins.setString(5, str(o.get("cat")));
                ins.setString(6, type);
                ins.setString(7, ip);
                ins.setInt(8, (int) num(o.get("port")));
                ins.setString(9, str(o.get("user")));
                ins.setString(10, detail);
                ins.setInt(11, (int) num(o.get("status")));
                ins.executeUpdate();
                try (ResultSet k = ins.getGeneratedKeys()) {
                    if (k.next()) RECENT.put(key, new long[] { k.getLong(1), ts });
                }
            }
        }
        long now = System.currentTimeMillis();
        RECENT.entrySet().removeIf(e -> now - e.getValue()[1] > COLLAPSE_MS);
        return end;
    }

    private static void retention() throws Exception {
        lastRetention = System.currentTimeMillis();
        long cutoff = lastRetention - RETENTION_MS;
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM events WHERE ts_last < ?")) {
            ps.setLong(1, cutoff);
            ps.executeUpdate();
        }
        String cutDay = new SimpleDateFormat("yyyyMMdd").format(new Date(cutoff));
        File[] files = new File(logsDir).listFiles((d, n) -> n.matches("\\d{8}_security\\.log"));
        if (files != null) {
            for (File f : files) {
                if (f.getName().substring(0, 8).compareTo(cutDay) < 0) {
                    File exact = new File(logsDir, f.getName());           // exact dated file name only
                    if (!exact.delete()) System.err.println("[SecurityStore] could not delete " + exact);
                }
            }
        }
    }

    // ---- query (Activity tab) ----

    /** Filtered page of events, newest first, plus a 24 h count per severity. */
    public static String queryJson(Map<String, String> q) {
        try {
            ingestOnce();
            synchronized (LOCK) {
                db();
                StringBuilder where = new StringBuilder(" WHERE 1=1");
                List<Object> args = new ArrayList<>();
                long since = parseLong(q.get("since"), 0), before = parseLong(q.get("before"), 0), beforeId = parseLong(q.get("beforeid"), 0);
                if (since > 0) { where.append(" AND ts_last >= ?"); args.add(since); }
                if (before > 0) { where.append(" AND ts <= ?"); args.add(before); }
                if (beforeId > 0) { where.append(" AND id < ?"); args.add(beforeId); }
                inList(where, args, "sev", q.get("sev"), SEVS);
                inList(where, args, "actor", q.get("actor"), ACTORS);
                inList(where, args, "etype", q.get("type"), SecurityLog.TYPES.keySet());
                Set<String> cats = new HashSet<>();
                for (String[] d : SecurityLog.TYPES.values()) cats.add(d[0]);
                inList(where, args, "cat", q.get("cat"), cats);
                intList(where, args, "port", q.get("port"));
                intList(where, args, "status", q.get("status"));
                String ip = q.get("ip");
                if (ip != null && !ip.trim().isEmpty()) {
                    ip = ip.trim();
                    if (ip.endsWith("*")) ip = ip.substring(0, ip.length() - 1);
                    if (ip.endsWith(".") || ip.endsWith(":") || q.get("ip").trim().endsWith("*")) {
                        where.append(" AND ip LIKE ? ESCAPE '\\'"); args.add(likeEsc(ip) + "%");
                    } else {
                        where.append(" AND ip = ?"); args.add(ip);
                    }
                }
                String text = q.get("q");
                if (text != null && !text.trim().isEmpty()) {
                    String l = "%" + likeEsc(text.trim().toLowerCase()) + "%";
                    where.append(" AND (LOWER(detail) LIKE ? ESCAPE '\\' OR LOWER(usr) LIKE ? ESCAPE '\\' OR ip LIKE ? ESCAPE '\\' OR etype LIKE ? ESCAPE '\\')");
                    args.add(l); args.add(l); args.add(l); args.add(l);
                }
                int limit = (int) Math.max(1, Math.min(500, parseLong(q.get("limit"), 200)));

                JSONObject out = new JSONObject();
                JSONArray events = new JSONArray();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, ts, ts_last, sev, actor, cat, etype, ip, port, usr, detail, status, cnt FROM events"
                                + where + " ORDER BY id DESC LIMIT " + limit)) {
                    bind(ps, args);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            JSONObject e = new JSONObject();
                            e.put("id", rs.getLong(1));
                            e.put("ts", rs.getLong(2));
                            e.put("tsLast", rs.getLong(3));
                            e.put("sev", rs.getString(4));
                            e.put("actor", rs.getString(5));
                            e.put("cat", rs.getString(6));
                            e.put("type", rs.getString(7));
                            e.put("ip", rs.getString(8));
                            e.put("port", rs.getInt(9));
                            e.put("user", rs.getString(10));
                            e.put("detail", rs.getString(11));
                            e.put("status", rs.getInt(12));
                            e.put("count", rs.getInt(13));
                            events.add(e);
                        }
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM events" + where)) {
                    bind(ps, args);
                    try (ResultSet rs = ps.executeQuery()) { out.put("total", rs.next() ? rs.getLong(1) : 0); }
                }
                JSONObject summary = new JSONObject();
                for (String s : SEVS) summary.put(s, 0L);
                try (PreparedStatement ps = conn.prepareStatement("SELECT sev, SUM(cnt) FROM events WHERE ts_last >= ? GROUP BY sev")) {
                    ps.setLong(1, System.currentTimeMillis() - 24L * 60 * 60 * 1000);
                    try (ResultSet rs = ps.executeQuery()) { while (rs.next()) summary.put(rs.getString(1), rs.getLong(2)); }
                }
                out.put("events", events);
                out.put("summary24h", summary);
                out.put("dropped", SecurityLog.dropped());
                JSONObject types = new JSONObject();
                for (Map.Entry<String, String[]> t : SecurityLog.TYPES.entrySet()) {
                    JSONObject d = new JSONObject();
                    d.put("cat", t.getValue()[0]);
                    d.put("sev", t.getValue()[1]);
                    types.put(t.getKey(), d);
                }
                out.put("types", types);
                // ports and HTTP statuses that occur in the selected time range, for the tab's filters
                out.put("ports", distinctInts("port", since));
                out.put("statuses", distinctInts("status", since));
                return out.toJSONString();
            }
        } catch (Throwable e) {
            System.err.println("[SecurityStore] query failed: " + e);
            return "{\"error\":\"query failed\"}";
        }
    }

    /** {@code col IN (n1, n2, ...)} for a comma list of integers; anything that isn't an integer is ignored. */
    private static void intList(StringBuilder where, List<Object> args, String col, String csv) {
        if (csv == null || csv.trim().isEmpty()) return;
        List<Long> vals = new ArrayList<>();
        for (String v : csv.split(",")) {
            try { vals.add(Long.parseLong(v.trim())); } catch (NumberFormatException ignored) { }
        }
        if (vals.isEmpty()) { where.append(" AND 1=0"); return; }
        where.append(" AND ").append(col).append(" IN (");
        for (int i = 0; i < vals.size(); i++) { where.append(i == 0 ? "?" : ",?"); args.add(vals.get(i)); }
        where.append(")");
    }

    /** Distinct values of an integer column (port / status) since a time, ascending. Called under LOCK. */
    private static JSONArray distinctInts(String col, long since) throws Exception {
        JSONArray a = new JSONArray();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT DISTINCT " + col + " FROM events WHERE ts_last >= ? ORDER BY " + col)) {
            ps.setLong(1, since);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) a.add(rs.getInt(1)); }
        }
        return a;
    }

    private static void inList(StringBuilder where, List<Object> args, String col, String csv, Set<String> allowed) {
        if (csv == null || csv.trim().isEmpty()) return;
        List<String> vals = new ArrayList<>();
        for (String v : csv.split(",")) { v = v.trim().toLowerCase(); if (allowed.contains(v)) vals.add(v); }
        if (vals.isEmpty()) { where.append(" AND 1=0"); return; }
        where.append(" AND ").append(col).append(" IN (");
        for (int i = 0; i < vals.size(); i++) { where.append(i == 0 ? "?" : ",?"); args.add(vals.get(i)); }
        where.append(")");
    }

    private static void bind(PreparedStatement ps, List<Object> args) throws Exception {
        for (int i = 0; i < args.size(); i++) {
            Object a = args.get(i);
            if (a instanceof Long) ps.setLong(i + 1, (Long) a); else ps.setString(i + 1, String.valueOf(a));
        }
    }

    // ---- settings + auto-block (#3743) ----

    public static String settingsJson() {
        try {
            synchronized (LOCK) {
                db();
                flushBlockState();
                JSONObject out = new JSONObject();
                out.put("autoblock", autoblock);
                out.put("blockMinutes", blockMinutes);
                out.put("burstThreshold", burstThreshold);
                out.put("burstWindowSeconds", burstWindowS);
                out.put("dropped", SecurityLog.dropped());
                JSONArray blocked = new JSONArray();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT ip, since_ts, expires, reason, by_user, hits FROM blocked_ips WHERE active AND expires > ? ORDER BY since_ts DESC")) {
                    ps.setLong(1, System.currentTimeMillis());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            JSONObject b = new JSONObject();
                            b.put("ip", rs.getString(1));
                            b.put("since", rs.getLong(2));
                            b.put("expires", rs.getLong(3));
                            b.put("reason", rs.getString(4));
                            b.put("by", rs.getString(5));
                            AtomicLong pending = HITS.get(rs.getString(1));
                            b.put("hits", rs.getLong(6) + (pending == null ? 0 : pending.get()));
                            blocked.add(b);
                        }
                    }
                }
                out.put("blocked", blocked);
                return out.toJSONString();
            }
        } catch (Throwable e) {
            System.err.println("[SecurityStore] settings failed: " + e);
            return "{\"error\":\"settings failed\"}";
        }
    }

    /** @return null on success, else an error message. Null arguments leave a setting unchanged. */
    public static String saveSettings(Boolean enabled, Integer minutes, Integer threshold, Integer windowS) {
        if (minutes != null && (minutes < 1 || minutes > 43200)) return "blockMinutes must be 1..43200";
        if (threshold != null && (threshold < 5 || threshold > 10000)) return "burstThreshold must be 5..10000";
        if (windowS != null && (windowS < 10 || windowS > 3600)) return "burstWindowSeconds must be 10..3600";
        try {
            synchronized (LOCK) {
                db();
                if (enabled != null) putSetting("autoblock.enabled", String.valueOf(enabled));
                if (minutes != null) putSetting("autoblock.minutes", String.valueOf(minutes));
                if (threshold != null) putSetting("burst.threshold", String.valueOf(threshold));
                if (windowS != null) putSetting("burst.window_s", String.valueOf(windowS));
                loadSettings();
            }
            return null;
        } catch (Throwable e) {
            return "save failed";
        }
    }

    /** Hot path, called for every request on every port: is this client blocked? Counts the hit. */
    public static boolean isBlocked(String ip) {
        if (ip == null || BLOCKED.isEmpty()) return false;
        Long until = BLOCKED.get(ip);
        if (until == null) return false;
        if (until <= System.currentTimeMillis()) {
            if (BLOCKED.remove(ip, until)) EXPIRED.add(ip);
            return false;
        }
        HITS.computeIfAbsent(ip, k -> new AtomicLong()).incrementAndGet();
        if (NOTIFIED.add(ip)) SecurityLog.event("blocked_request", SecurityLog.UNAUTH, ip, 0, null, "request from a blocked IP refused (403)", 403);
        return true;
    }

    static void onProbeBurst(String ip, int port) {
        if (!autoblock) return;
        if (SecurityLog.neverBlock(ip)) {
            SecurityLog.event("block_skipped", SecurityLog.UNAUTH, ip, port, null, "probe burst NOT blocked: protected IP (loopback, this server, or a recent admin)", 0);
            return;
        }
        block(ip, blockMinutes, "probe burst", "auto");
    }

    /** @return null on success, else an error message. by = "auto" or the admin's username. */
    public static String block(String ip, int minutes, String reason, String by) {
        String clean = SecurityLog.cleanIp(ip);
        if ("-".equals(clean)) return "invalid IP";
        if (SecurityLog.neverBlock(clean)) return "refused: loopback, this server, or an IP with a recent admin session";
        long now = System.currentTimeMillis(), until = now + minutes * 60_000L;
        try {
            synchronized (LOCK) {
                db();
                try (PreparedStatement ps = conn.prepareStatement(
                        "MERGE INTO blocked_ips(ip, since_ts, expires, reason, by_user, active, hits) KEY(ip) VALUES(?,?,?,?,?,TRUE,0)")) {
                    ps.setString(1, clean);
                    ps.setLong(2, now);
                    ps.setLong(3, until);
                    ps.setString(4, SecurityLog.clean(reason, 190));
                    ps.setString(5, SecurityLog.clean(by, 80));
                    ps.executeUpdate();
                }
            }
        } catch (Throwable e) {
            return "block failed";
        }
        BLOCKED.put(clean, until);
        HITS.remove(clean);
        NOTIFIED.remove(clean);
        if ("auto".equals(by)) {
            SecurityLog.event("ip_blocked", SecurityLog.UNAUTH, clean, 0, null, "blocked for " + minutes + " min: " + reason, 0);
        }
        return null;
    }

    /** @return true if a block was lifted. */
    public static boolean unblock(String ip) {
        String clean = SecurityLog.cleanIp(ip);
        boolean had = BLOCKED.remove(clean) != null;
        try {
            synchronized (LOCK) {
                db();
                flushBlockState();
                try (PreparedStatement ps = conn.prepareStatement("UPDATE blocked_ips SET active=FALSE WHERE ip=? AND active")) {
                    ps.setString(1, clean);
                    had |= ps.executeUpdate() > 0;
                }
            }
        } catch (Throwable e) {
            System.err.println("[SecurityStore] unblock failed: " + e);
        }
        HITS.remove(clean);
        NOTIFIED.remove(clean);
        return had;
    }

    /** Persist pending hit counts and expiries (called under LOCK). */
    private static void flushBlockState() throws Exception {
        for (Iterator<Map.Entry<String, AtomicLong>> it = HITS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, AtomicLong> e = it.next();
            long n = e.getValue().getAndSet(0);
            if (n == 0) continue;
            try (PreparedStatement ps = conn.prepareStatement("UPDATE blocked_ips SET hits=hits+? WHERE ip=?")) {
                ps.setLong(1, n);
                ps.setString(2, e.getKey());
                ps.executeUpdate();
            }
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> e : BLOCKED.entrySet()) {
            if (e.getValue() <= now && BLOCKED.remove(e.getKey(), e.getValue())) EXPIRED.add(e.getKey());
        }
        String ip;
        while ((ip = EXPIRED.poll()) != null) {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE blocked_ips SET active=FALSE WHERE ip=? AND active AND expires <= ?")) {
                ps.setString(1, ip);
                ps.setLong(2, now);
                if (ps.executeUpdate() > 0) {
                    HITS.remove(ip);
                    NOTIFIED.remove(ip);
                    SecurityLog.event("ip_unblocked", SecurityLog.UNAUTH, ip, 0, null, "block expired", 0);
                }
            }
        }
    }

    // ---- helpers ----

    private static String likeEsc(String s) { return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"); }
    private static long parseLong(String s, long d) { try { return s == null ? d : Long.parseLong(s.trim()); } catch (Exception e) { return d; } }
    private static long num(Object o) { return o instanceof Number ? ((Number) o).longValue() : 0; }
    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
}
