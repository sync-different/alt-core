package utils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import net.minidev.json.JSONObject;

/**
 * Security activity log (#3739/#3740): every security-relevant event, from :8081 (WebServer), :8086/:8087
 * (Netty) and UDP 1233 (BroadcastService), goes through {@link #event}. Events are appended as JSON lines
 * to {@code <logs>/<YYYYMMDD>_security.log} by one writer thread (request threads never touch the disk),
 * then copied into the H2 store by {@link SecurityStore} for the uiv5 Admin > Activity tab.
 *
 * The log file is the source of truth; the DB can be rebuilt from it. Severity and category come from
 * {@link #TYPES}, never from callers, so the rules live in one place (plan §2.1).
 * Plan: internal/PROJECT_TAB_ADMIN_ACTIVITY.md
 */
public final class SecurityLog {

    private SecurityLog() { }

    public static final String UNAUTH = "unauth";
    public static final String AUTH = "auth";
    public static final String ADMIN = "admin";

    // ---- event catalogue: type -> {category, severity, counts toward a probe burst} ----
    static final Map<String, String[]> TYPES = new LinkedHashMap<>();
    private static void t(String type, String cat, String sev, boolean refusal) {
        TYPES.put(type, new String[] { cat, sev, refusal ? "1" : "0" });
    }
    static {
        // unauthenticated requests refused
        t("get_refused", "unauth", "medium", true);
        t("post_refused", "unauth", "medium", true);
        t("upload_refused", "unauth", "medium", true);
        // logins
        t("user_login", "login", "low", false);
        t("admin_login", "login", "low", false);
        t("login_failed", "login", "medium", true);
        t("login_failed_admin", "login", "high", true);
        t("admin_bruteforce", "login", "critical", false);
        t("login_rate_limited", "login", "medium", true);
        // security refusals
        t("path_traversal", "refusal", "critical", true);
        t("publink_scope", "refusal", "critical", true);
        t("csrf_refused_admin", "refusal", "critical", true);
        t("csrf_refused", "refusal", "high", true);
        t("acl_denied", "refusal", "high", true);
        t("upload_refused_publink", "refusal", "high", true);
        t("dangerous_endpoint", "refusal", "high", true);
        t("admin_refused", "refusal", "medium", true);       // a non-admin called a state-changing admin endpoint
        t("probe_burst", "refusal", "high", false);
        t("upload_too_large", "refusal", "medium", false);   // not a burst signal: a real client retrying chunks
        t("upload_disk_full", "refusal", "medium", false);
        t("post_too_large", "refusal", "medium", false);
        // sessions
        t("login_lockout", "session", "high", false);
        t("logout", "session", "low", false);
        t("session_expired", "session", "low", false);
        // admin changes (all Medium, Q5)
        t("session_revoked", "admin_change", "medium", false);
        t("user_added", "admin_change", "medium", false);
        t("user_removed", "admin_change", "medium", false);
        t("user_password_changed", "admin_change", "medium", false);
        t("user_email_changed", "admin_change", "medium", false);
        t("admin_password_changed", "admin_change", "medium", false);
        t("acl_changed", "admin_change", "medium", false);
        t("share_changed", "admin_change", "medium", false);
        t("scan_folders_changed", "admin_change", "medium", false);
        t("file_types_changed", "admin_change", "medium", false);
        t("config_changed", "admin_change", "medium", false);
        t("setup_changed", "admin_change", "medium", false);
        t("server_shutdown", "admin_change", "medium", false);
        t("ip_blocked_by_admin", "admin_change", "medium", false);
        t("ip_unblocked_by_admin", "admin_change", "medium", false);
        t("autoblock_settings_changed", "admin_change", "medium", false);
        // LAN discovery (UDP 1233)
        t("lan_probe", "lan", "low", false);
        // auto-block (#3743)
        t("ip_blocked", "block", "high", false);
        t("block_skipped", "block", "medium", false);   // a burst from a protected IP (never-block rules)
        t("blocked_request", "block", "medium", false);
        t("ip_unblocked", "block", "low", false);
    }

    // A refused request whose path looks like these is raised to path_traversal / dangerous_endpoint.
    private static final Pattern TRAVERSAL = Pattern.compile("(?i)(\\.\\.|%2e%2e|%252e|%00|\\.%2e|%2e\\.)");
    private static final Pattern DANGEROUS = Pattern.compile(
            "(?i)(openfile\\.(fn|htm)|openfolder\\.|rpc\\.php|setup\\.htm|redir\\.php|getconfig\\.htm|setconfig\\.htm"
            + "|echoclient\\d*\\.(php|htm)|auth\\.htm|nodestats\\.htm|bulker\\.php|cass7\\.php|test4\\.php|fbpublish\\.fn)");
    // Query-string values that must never reach the log (session tokens, passwords).
    private static final Pattern SECRET_PARAM = Pattern.compile(
            "(?i)((?:^|[?&;])(?:uuid|targetuuid|\\w*pass\\w*|adminpw\\w*|pw|token|ftpayload|encdata|skey|key|secret)=)[^&\\s]*");
    private static final Pattern CTRL = Pattern.compile("[\\p{Cntrl}\\u2028\\u2029]");

    private static final BlockingQueue<String> QUEUE = new ArrayBlockingQueue<>(20000);
    private static final AtomicLong DROPPED = new AtomicLong();
    private static volatile String logDir = null;
    private static volatile Supplier<String> localIpSupplier = () -> "";

    // burst / brute-force / LAN throttling state, keyed by client IP
    private static final ConcurrentHashMap<String, ArrayDeque<Long>> REFUSALS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LAST_BURST = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ArrayDeque<Long>> ADMIN_FAILS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LAST_BRUTE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LAST_LAN = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> ADMIN_SEEN = new ConcurrentHashMap<>();
    private static final long ADMIN_SEEN_MS = 24L * 60 * 60 * 1000;   // matches the session idle window (#3074)

    /** Start the writer and the H2 store. Events logged before this are queued (bounded) and written then. */
    public static synchronized void init(String logsDir, String dbDir) {
        if (logDir != null) return;
        new File(logsDir).mkdirs();
        logDir = logsDir;
        Thread w = new Thread(SecurityLog::writerLoop, "security-log-writer");
        w.setDaemon(true);
        w.start();
        SecurityStore.start(dbDir, logsDir);
    }

    public static void setLocalIpSupplier(Supplier<String> s) { if (s != null) localIpSupplier = s; }

    public static long dropped() { return DROPPED.get(); }

    static String logDir() { return logDir; }

    /**
     * Record one event. Never throws, never blocks: if the queue is full the event is dropped and counted.
     * @param actor UNAUTH, AUTH or ADMIN (who made the request)
     * @param detail free text; query-string secrets are masked and control characters stripped here
     */
    public static void event(String type, String actor, String ip, int port, String user, String detail, int status) {
        try {
            if (type == null) return;
            detail = clean(detail, 512);
            if (type.equals("get_refused") || type.equals("post_refused") || type.equals("upload_refused")) {
                if (detail != null && TRAVERSAL.matcher(detail).find()) type = "path_traversal";
                else if (detail != null && DANGEROUS.matcher(detail).find()) type = "dangerous_endpoint";
            }
            String[] def = TYPES.get(type);
            if (def == null) return;
            ip = cleanIp(ip);
            actor = (ADMIN.equals(actor) || AUTH.equals(actor)) ? actor : UNAUTH;
            long now = System.currentTimeMillis();
            if (ADMIN.equals(actor) && !"-".equals(ip)) ADMIN_SEEN.put(ip, now);

            JSONObject o = new JSONObject();
            o.put("ts", now);
            o.put("sev", def[1]);
            o.put("actor", actor);
            o.put("cat", def[0]);
            o.put("type", type);
            o.put("ip", ip);
            o.put("port", port);
            o.put("user", clean(user, 64));
            o.put("detail", detail);
            o.put("status", status);
            if (!QUEUE.offer(o.toJSONString())) DROPPED.incrementAndGet();

            if ("1".equals(def[2])) noteRefusal(ip, actor, port, now);
            if (type.equals("login_failed_admin")) noteAdminFail(ip, port, user, now);
        } catch (Throwable e) {
            DROPPED.incrementAndGet();
        }
    }

    /** UDP 1233 probes are answered 5 times per probe; log at most one per source IP per minute. */
    public static void lanProbe(String ip, int port) {
        long now = System.currentTimeMillis();
        Long last = LAST_LAN.get(ip);
        if (last != null && now - last < 60_000) return;
        LAST_LAN.put(ip, now);
        event("lan_probe", UNAUTH, ip, port, null, "UDP discovery probe answered", 0);
    }

    // ---- client IP (#3127 rule, shared with :8086/:8087) ----

    /** The real client IP: CF-Connecting-IP only when the TCP peer is the tunnel (loopback/LocalIP). */
    public static String clientIp(String peerIp, String cfConnectingIp) {
        if (peerIp != null && isTunnelPeer(peerIp) && cfConnectingIp != null && !cfConnectingIp.trim().isEmpty()) {
            return cfConnectingIp.trim();
        }
        return peerIp;
    }

    static boolean isTunnelPeer(String ip) {
        if (isLoopback(ip)) return true;
        String local = localIpSupplier.get();
        return local != null && !local.isEmpty() && local.equals(ip);
    }

    static boolean isLoopback(String ip) {
        return ip != null && (ip.startsWith("127.") || ip.equals("::1") || ip.equals("0:0:0:0:0:0:0:1") || ip.equals("localhost"));
    }

    /** Never auto-block (plan §11, rule 1 and 2): loopback, LocalIP, unknown, or an IP an admin used in the last 24 h. */
    public static boolean neverBlock(String ip) {
        if (ip == null || ip.isEmpty() || "-".equals(ip) || isTunnelPeer(ip)) return true;
        Long seen = ADMIN_SEEN.get(ip);
        return seen != null && System.currentTimeMillis() - seen < ADMIN_SEEN_MS;
    }

    /** Called when a request is authenticated as an admin, so that IP is never auto-blocked. */
    public static void noteAdminIp(String ip) {
        if (ip != null && !ip.isEmpty()) ADMIN_SEEN.put(cleanIp(ip), System.currentTimeMillis());
    }

    // ---- burst detection ----

    private static void noteRefusal(String ip, String actor, int port, long now) {
        if ("-".equals(ip)) return;
        int threshold = SecurityStore.burstThreshold();
        long windowMs = SecurityStore.burstWindowSeconds() * 1000L;
        ArrayDeque<Long> dq = REFUSALS.computeIfAbsent(ip, k -> new ArrayDeque<>());
        int n;
        synchronized (dq) {
            dq.addLast(now);
            while (!dq.isEmpty() && now - dq.peekFirst() > windowMs) dq.pollFirst();
            n = dq.size();
        }
        if (n < threshold) return;
        Long last = LAST_BURST.get(ip);
        if (last != null && now - last < windowMs) return;
        LAST_BURST.put(ip, now);
        event("probe_burst", actor, ip, port, null,
                n + " refused requests in " + (windowMs / 1000) + " s", 0);
        SecurityStore.onProbeBurst(ip, port);
    }

    private static void noteAdminFail(String ip, int port, String user, long now) {
        if ("-".equals(ip)) return;
        final long win = 5L * 60 * 1000;
        ArrayDeque<Long> dq = ADMIN_FAILS.computeIfAbsent(ip, k -> new ArrayDeque<>());
        int n;
        synchronized (dq) {
            dq.addLast(now);
            while (!dq.isEmpty() && now - dq.peekFirst() > win) dq.pollFirst();
            n = dq.size();
        }
        if (n < 3) return;
        Long last = LAST_BRUTE.get(ip);
        if (last != null && now - last < win) return;
        LAST_BRUTE.put(ip, now);
        event("admin_bruteforce", UNAUTH, ip, port, user, n + " failed admin logins in 5 min", 0);
    }

    /** Drop per-IP state that is older than every window, so a scan from many IPs can't grow memory forever. */
    static void pruneState() {
        long now = System.currentTimeMillis();
        long win = Math.max(SecurityStore.burstWindowSeconds() * 1000L, 5L * 60 * 1000);
        REFUSALS.entrySet().removeIf(e -> { synchronized (e.getValue()) { Long l = e.getValue().peekLast(); return l == null || now - l > win; } });
        ADMIN_FAILS.entrySet().removeIf(e -> { synchronized (e.getValue()) { Long l = e.getValue().peekLast(); return l == null || now - l > win; } });
        LAST_BURST.entrySet().removeIf(e -> now - e.getValue() > win);
        LAST_BRUTE.entrySet().removeIf(e -> now - e.getValue() > win);
        LAST_LAN.entrySet().removeIf(e -> now - e.getValue() > 60_000);
        ADMIN_SEEN.entrySet().removeIf(e -> now - e.getValue() > ADMIN_SEEN_MS);
    }

    // ---- sanitising ----

    static String clean(String s, int max) {
        if (s == null) return null;
        s = SECRET_PARAM.matcher(s).replaceAll("$1***");
        s = CTRL.matcher(s).replaceAll(" ");
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    static String cleanIp(String ip) {
        if (ip == null) return "-";
        String t = ip.trim();
        if (t.startsWith("/")) t = t.substring(1);
        if (t.isEmpty() || t.length() > 45 || !t.matches("[0-9A-Fa-f:.]+")) return "-";
        return t;
    }

    // ---- writer ----

    private static void writerLoop() {
        List<String> batch = new ArrayList<>();
        SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd");
        while (true) {
            try {
                String first = QUEUE.poll(1, TimeUnit.SECONDS);
                if (first == null) continue;
                batch.clear();
                batch.add(first);
                QUEUE.drainTo(batch, 999);
                File f = new File(logDir, day.format(new Date()) + "_security.log");
                boolean fresh = !f.exists();
                try (OutputStream out = new FileOutputStream(f, true)) {
                    StringBuilder sb = new StringBuilder();
                    for (String line : batch) sb.append(line).append('\n');
                    out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                }
                if (fresh) restrict(f);
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable e) {
                System.err.println("[SecurityLog] write failed: " + e);
            }
        }
    }

    /** Owner-only permissions on POSIX (the log holds IPs and usernames). No-op on Windows. */
    static void restrict(File f) {
        try {
            Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString(f.isDirectory() ? "rwx------" : "rw-------"));
        } catch (Throwable ignored) { }
    }
}
