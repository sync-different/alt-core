/**
 * TEST wizard
 * @author Alejandro Goyen
 * Copyright 2013 Alterante LLC
 *
 * CONFIDENTIAL AND PROPRIETARY - Property of Alterante LLC
 */

package javaapplication1;

//import mailer.Mailer;

//import java.awt.Desktop;
import netty.HttpStaticFileServer;
import netty.HttpUploadServer;
import processor.FileDatabaseEntry;
import utils.PasswordHash;
import utils.UserCollection;
import utils.User;
import utils.ShareToken;
import utils.ShareTypes;
import utils.ShareController;
import utils.Stopwatch;

import java.io.*;
import java.security.MessageDigest;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.Path;
import java.util.*;
//import java.net.SocketTimeoutException;
import java.text.SimpleDateFormat;
//import java.text.DateFormat;
import java.text.DecimalFormat;
import java.util.logging.Level;
import java.util.logging.Logger;
import static javaapplication1.HttpConstants.HTTP_BAD_METHOD;
import static javaapplication1.HttpConstants.HTTP_NOT_FOUND;
import static javaapplication1.WebServer.LocalIP;
import static javaapplication1.WebServer.bBase64Pic;
import static javaapplication1.WebServer.bCloudHosted;
import static javaapplication1.WebServer.bIsPrevious;

import static javaapplication1.WebServer.bWindowsServer;
import static javaapplication1.WebServer.blackList;
import static javaapplication1.WebServer.dbmode;
import static javaapplication1.WebServer.log;
//import static javaapplication1.WebServer.p;

import org.boris.winrun4j.AbstractService;
import org.boris.winrun4j.EventLog;
import org.boris.winrun4j.ServiceException;

import javax.mail.Message;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
//import javax.mail.Address;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMultipart;

import javax.mail.BodyPart;
import javax.mail.Multipart;

//import javax.activation.*;
import jakarta.activation.*;

import javax.mail.MessagingException;
import javax.mail.PasswordAuthentication;

//import java.io.UnsupportedEncodingException;
//import static javaapplication1.WebServer.props;
import static javaapplication1.WebServer.root;
import static javaapplication1.WebServer.sAllowOtherUsers;
import static javaapplication1.WebServer.sAllowPeer;
import static javaapplication1.WebServer.sMailAllowMail;
import static javaapplication1.WebServer.sMailFrom;
import static javaapplication1.WebServer.sMailHost;
import static javaapplication1.WebServer.sMailPort;
import static javaapplication1.WebServer.sMailPortPOP;
import static javaapplication1.WebServer.scanTreeMode;
import static javaapplication1.WebServer.scanTreeVariant;

import utils.Appendage;
//import static javaapplication1.WebServer.wf;
import utils.CacheMetadataWeb;
import utils.FolderMetaData;
import utils.FolderUtils;
import utils.HTTPRequestPoster;
import static utils.LocalFuncs.DB_PATH;
import utils.NetUtils;
import utils.ScannerRecursive;

import utils.WebFuncs;
//import javax.mail.Flags;
//import javax.mail.Flags.Flag;

import utils.sURLPack;

import utils.MailerFuncs;
import utils.Node;
import utils.SortableValueMap;

import javaapplication1.StatHat;
import net.minidev.json.JSONObject;
import net.minidev.json.JSONValue;
//import org.apache.commons.httpclient.HttpClient;
//import org.apache.commons.httpclient.methods.GetMethod;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.core5.util.Timeout;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;

import utils.DateUtil;
import utils.FacebookUtil;
import utils.LocalFuncs;
import utils.UserMessage;
import utils.UserMessageCollection;

import org.apache.hc.core5.http.ClassicHttpRequest;
import com.alterante.utils.extractor.BinaryExtractorUtil;

public class WebServer extends AbstractService {

    static UUID gaUUID = null;

    public static String keyspace = "Keyspace1b";
    static boolean shutdown = false;

    // Config reload runs in a background thread every CONFIG_RELOAD_INTERVAL_MS.
    // Previously loadProps() was called inline in the accept loop — that starved
    // accept() under concurrent load. The reloader gives up to CONFIG_RELOAD_INTERVAL_MS
    // of staleness in exchange for non-blocking request acceptance.
    static final long CONFIG_RELOAD_INTERVAL_MS = 30_000;
    static Thread configReloader = null;

    static void startConfigReloader() {
        if (configReloader != null && configReloader.isAlive()) return;
        configReloader = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!shutdown) {
                    try {
                        Thread.sleep(CONFIG_RELOAD_INTERVAL_MS);
                        loadProps();
                        loadPropsMailer();
                    } catch (InterruptedException e) {
                        break;
                    } catch (Throwable t) {
                        log("configReloader exception: " + t.getMessage(), 1);
                    }
                }
            }
        }, "config-reloader");
        configReloader.setDaemon(true);
        configReloader.start();
    }
    static boolean bAgreeEULA = false;

    public static WebFuncs wf = null;

    static java.util.Hashtable<String,UserSession> uuidmap = new java.util.Hashtable<String,UserSession>();

    // integritycheck.fn: async job registry (jobId -> in-progress/finished IntegrityChecker.Result).
    // See internal/PROJECT_INTEGRITY_UI.md. Jobs run on a background thread; uiv5 polls status/result.
    static java.util.concurrent.ConcurrentHashMap<String, utils.IntegrityChecker.Result> integrityJobs
            = new java.util.concurrent.ConcurrentHashMap<String, utils.IntegrityChecker.Result>();

    static HashMap<String,String> probes = new HashMap<String, String>();

    // Login rate limiting: tracks failed attempts per IP
    static final int MAX_LOGIN_ATTEMPTS = 5;
    static final long LOGIN_LOCKOUT_MS = 5 * 60 * 1000; // 5 minutes
    private static final Hashtable<String, long[]> loginAttempts = new Hashtable<>();

    static boolean isLoginRateLimited(String clientIP) {
        long[] attempts = loginAttempts.get(clientIP);
        if (attempts == null) return false;
        int count = 0;
        long now = System.currentTimeMillis();
        for (long t : attempts) {
            if (t > 0 && (now - t) < LOGIN_LOCKOUT_MS) count++;
        }
        return count >= MAX_LOGIN_ATTEMPTS;
    }

    static void recordFailedLogin(String clientIP) {
        long[] attempts = loginAttempts.get(clientIP);
        if (attempts == null) {
            attempts = new long[MAX_LOGIN_ATTEMPTS];
            loginAttempts.put(clientIP, attempts);
        }
        // Shift and add new timestamp at end
        System.arraycopy(attempts, 1, attempts, 0, attempts.length - 1);
        attempts[attempts.length - 1] = System.currentTimeMillis();
    }

    static void clearFailedLogins(String clientIP) {
        loginAttempts.remove(clientIP);
    }

    // HTML escaping for safe embedding in HTML attributes and content
    static String escapeHtml(String input) {
        if (input == null) return "";
        return input.replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace("\"", "&quot;")
                    .replace("'", "&#39;");
    }

    // SECURITY (#3717): escape a string for use inside a single-quoted JavaScript string literal that
    // itself sits in an HTML attribute (e.g. onclick="getmodal('<here>', ...)"). Unicode-escapes every
    // char that could break out of the JS string OR the HTML attribute, so the value stays inert even
    // after the browser HTML-decodes the attribute. Letters/digits pass through unchanged.
    static String escapeJs(String input) {
        if (input == null) return "";
        StringBuilder b = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == ':' || c == '/' || c == ' ') {
                b.append(c);
            } else {
                b.append(String.format("\\u%04x", (int) c));
            }
        }
        return b.toString();
    }

    // SECURITY (#3734): CSRF defence via Fetch Metadata. These endpoints change state on a plain GET,
    // and the session cookie is SameSite=Lax (sent on top-level cross-site navigation), so a link
    // opened by a logged-in admin could act as them. A request the browser marks as cross-site runs
    // as anonymous, so every existing auth gate refuses it. uiv5 is same-origin; native clients
    // (alt-mobile-ti, curl, scripts) send no Fetch-Metadata and are unaffected.
    static final java.util.Set<String> CSRF_PROTECTED = new java.util.HashSet<>(java.util.Arrays.asList(
        "adduser.fn", "deluser.fn", "setuserpassword.fn", "setuseremail.fn", "setadminpassword.fn",
        "setfolderperm.fn", "setfolder-json.fn", "doshare.fn", "doshare_webapp.fn", "removeshare.fn",
        "invitation.fn", "invitation_webapp.fn", "sendfile.php", "testemail.fn", "shutdown.fn",
        "startscan.fn", "initscan.fn", "reloadconfig.fn", "integritycheck.fn", "chat_clear.fn",
        "chat_push.fn", "applytags.fn", "getscannewsack.fn", "gen_public.fn", "logout.fn",
        "serverupdateproperty.fn", "setfiletypes-json.fn", "setup.htm", "setconfig.htm", "bulker.php",
        "addmulticluster.fn", "removemulticluster.fn", "saveloginmulticluster.fn",
        "savepropertymulticluster.fn", "fbpublish.fn", "openfile.fn",
        "setsecuritysettings-json.fn", "blockip.fn", "unblockip.fn"));   // #3742

    // Record the request headers the CSRF check needs: [0]=Sec-Fetch-Site [1]=Origin [2]=Referer
    // [3]=Host [4]=X-Forwarded-Host. One call per header line keeps handleClient() small.
    static void noteCsrfHeader(String[] h, String line) {
        if (line == null) return;
        int c = line.indexOf(':');
        if (c <= 0) return;
        String k = line.substring(0, c).trim().toLowerCase();
        String v = line.substring(c + 1).trim();
        if (k.equals("sec-fetch-site")) h[0] = v.toLowerCase();
        else if (k.equals("origin")) h[1] = v;
        else if (k.equals("referer")) h[2] = v;
        else if (k.equals("host")) h[3] = v;
        else if (k.equals("x-forwarded-host")) h[4] = v;
        else if (k.equals("content-length") && h.length > 5) h[5] = v;   // #3077
    }

    // SECURITY (#3077): the 8081 POST path only takes small form posts (rpc.php autocomplete, legacy forms),
    // but it keeps reading an oversized body until the socket times out. Refuse a declared body above
    // maxpostkb (www-server.properties, default 1024 KB) with 413 before reading it.
    private static volatile long maxPostLoadedAt = 0;
    private static volatile long maxPostBytes = 1024L * 1024;
    // Writes the 413 and closes the socket. Out of line to keep handleClient() under the JVM 64KB limit.
    static void rejectPost413(PrintStream ps, java.net.Socket sock, String target, String len) {
        pw("POST rejected --too large (#3077): " + target + " len=" + len);
        ps.print("HTTP/1.1 413 Payload Too Large\r\nContent-length: 0\r\n\r\n");
        ps.flush();
        ps.close();
        try { sock.close(); } catch (IOException e) { /* closing */ }
    }

    static boolean postTooLarge(String[] h) {
        long now = System.currentTimeMillis();
        if (now - maxPostLoadedAt > 30000) {
            maxPostLoadedAt = now;
            long v = 1024;
            try (InputStream in = new FileInputStream(appendage + "config/www-server.properties")) {
                Properties p = new Properties(); p.load(in);
                v = Long.parseLong(p.getProperty("maxpostkb", "1024").trim());
            } catch (Exception e) { /* default */ }
            maxPostBytes = Math.max(1, v) * 1024;
        }
        if (h == null || h.length < 6 || h[5] == null) return false;
        try { return Long.parseLong(h[5].trim()) > maxPostBytes; } catch (NumberFormatException e) { return false; }
    }

    // "https://a.b:8081/x" or "a.b:8081" -> "a.b" (lowercased; IPv6 literals kept in brackets).
    static String csrfHostOf(String v) {
        if (v == null) return null;
        String s = v.trim();
        int i = s.indexOf("://");
        if (i >= 0) s = s.substring(i + 3);
        int j = s.indexOf('/');
        if (j >= 0) s = s.substring(0, j);
        if (s.startsWith("[")) { int e = s.indexOf(']'); return (e > 0 ? s.substring(0, e + 1) : s).toLowerCase(); }
        int p = s.lastIndexOf(':');
        if (p >= 0) s = s.substring(0, p);
        return s.toLowerCase();
    }

    static boolean isCrossSiteRequest(String[] h) {
        String sfs = h[0];
        if (sfs != null) {
            // "same-site" is refused too: tunnels share *.hivebot.cc, so another customer's subdomain is same-site.
            return !(sfs.equals("same-origin") || sfs.equals("none"));
        }
        String host = csrfHostOf(h[3]), fwd = csrfHostOf(h[4]);
        String src = (h[1] != null) ? h[1] : h[2];   // Origin, else Referer
        if (src == null || src.isEmpty()) return false;   // no browser signal: native client / script
        if (src.equals("null")) return true;               // opaque origin (sandboxed frame, data: URL)
        String sh = csrfHostOf(src);
        return !(sh != null && (sh.equals(host) || sh.equals(fwd)));
    }

    // #3730: the endpoint a request targets = last path segment of the request target, before '?'.
    // Dispatch compares handler names against this with equals(), instead of fname.contains(), so a
    // name that only appears in the query string (or as a substring of another name) no longer
    // selects a handler. That was the root cause of #3715 and #3720.
    static String endpointOf(String target) {
        if (target == null) return "";
        int q = target.indexOf('?');
        String p = (q >= 0) ? target.substring(0, q) : target;
        int s = Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\'));
        return (s >= 0) ? p.substring(s + 1) : p;
    }

    // SECURITY (#3727, relates #3265): legacy static pages that must NEVER be served via the generic
    // file-serving fallthrough. The handler dispatch is case-sensitive but the filesystem is not, so a
    // case variant (e.g. /cass/GetConfig.htm) would otherwise dodge the (gated) handler and serve the
    // raw page, leaking config + the shipped password literal and exposing the discontinued uiv3 UI.
    // Matched by lowercased basename. None of these is reached legitimately through static serving.
    static final java.util.Set<String> LEGACY_STATIC_DENY = new java.util.HashSet<>(java.util.Arrays.asList(
        "getconfig.htm", "setconfig.htm", "auth.htm", "echoclient5.htm", "welcome.htm", "welcome_header.htm",
        "nodestats.htm", "shares.htm", "setup.htm", "navbar2_bs.htm", "navbar2_bs_static.htm", "sidebar2_bs.htm",
        "cass7.php", "echoclient4.php", "echoclient5.php", "echoclient6.php", "echoclient7.php", "test4.php",
        "viewimg2.htm", "sendimg2.htm", "sendfile.htm", "openfile.htm", "openfolder.htm"));

    boolean remote = true;

    static UserMessageCollection chats = UserMessageCollection.getInstance();

    /* Security helper methods */

    /**
     * Sanitizes a filename to prevent path traversal attacks.
     * Extract a JSON string-valued field by name from a hand-built JSON blob
     * without pulling in a parser. Tolerant of whitespace; returns "" if
     * not found or malformed. Used by gettranscribestatus.fn and
     * gettranslate_json.fn to surface LocalAI error details.
     */
    protected static String extractJsonStringField(String json, String fieldName) {
        if (json == null || fieldName == null) return "";
        String key = "\"" + fieldName + "\"";
        int keyIdx = json.indexOf(key);
        if (keyIdx < 0) return "";
        int colonIdx = json.indexOf(':', keyIdx + key.length());
        if (colonIdx < 0) return "";
        int quoteOpen = json.indexOf('"', colonIdx + 1);
        if (quoteOpen < 0) return "";
        // Find the closing quote, respecting backslash escapes.
        int i = quoteOpen + 1;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                sb.append(c).append(json.charAt(i + 1));
                i += 2;
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
                i++;
            }
        }
        return "";
    }

    /**
     * Extract a JSON numeric field as a string. Returns "" if not found.
     */
    protected static String extractJsonNumberField(String json, String fieldName) {
        if (json == null || fieldName == null) return "";
        String key = "\"" + fieldName + "\"";
        int keyIdx = json.indexOf(key);
        if (keyIdx < 0) return "";
        int colonIdx = json.indexOf(':', keyIdx + key.length());
        if (colonIdx < 0) return "";
        int i = colonIdx + 1;
        // Skip whitespace.
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i);
            if (Character.isDigit(c) || c == '-' || c == '.' || c == 'e' || c == 'E' || c == '+') {
                sb.append(c);
                i++;
            } else {
                break;
            }
        }
        return sb.toString();
    }

    /**
     * Parse the most recent occurrence of a "HH:MM:SS.mm" timestamp following
     * the given marker in an ffmpeg log. Used by gettranscribestatus.fn to
     * compute encoding progress: "Duration: " gives total, "time=" (last one)
     * gives current. Returns -1 if no match.
     */
    protected static double parseFfmpegTime(String log, String marker) {
        if (log == null || marker == null) return -1;
        // Find the LAST occurrence so we get current progress, not the first frame.
        int idx = log.lastIndexOf(marker);
        if (idx < 0) return -1;
        int start = idx + marker.length();
        // Skip whitespace.
        while (start < log.length() && Character.isWhitespace(log.charAt(start))) start++;
        // Read HH:MM:SS or HH:MM:SS.mm until comma, space, or end.
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < log.length(); i++) {
            char c = log.charAt(i);
            if (Character.isDigit(c) || c == ':' || c == '.') {
                sb.append(c);
            } else {
                break;
            }
        }
        String ts = sb.toString();
        if (ts.isEmpty()) return -1;
        String[] parts = ts.split(":");
        try {
            if (parts.length == 3) {
                return Double.parseDouble(parts[0]) * 3600
                     + Double.parseDouble(parts[1]) * 60
                     + Double.parseDouble(parts[2]);
            }
        } catch (NumberFormatException ex) {
            return -1;
        }
        return -1;
    }

    /**
     * Removes path separators, parent directory references, and null bytes.
     * @param filename The original filename from the upload
     * @return A safe filename containing only the base name
     */
    protected static String sanitizeFilename(String filename) {
        if (filename == null || filename.isEmpty()) {
            return "unnamed_upload";
        }

        // First, trim and remove null bytes and path separators
        String safeName = filename.trim()
                                  .replace("\0", "")
                                  .replace("..", "")
                                  .replace("/", "")
                                  .replace("\\", "");

        // Try to extract just the filename using Path (handles edge cases)
        if (!safeName.isEmpty()) {
            try {
                Path path = Paths.get(safeName);
                Path fileNamePath = path.getFileName();
                if (fileNamePath != null) {
                    safeName = fileNamePath.toString();
                }
            } catch (Exception e) {
                // If Paths.get fails, continue with the sanitized string
            }
        }

        // Ensure we have a valid filename
        if (safeName.isEmpty() || safeName.equals(".")) {
            return "unnamed_upload";
        }
        return safeName;
    }

    /**
     * Validates that the destination file path is within the allowed directory.
     * @param allowedDir The base allowed directory
     * @param destFile The destination file to validate
     * @return true if the path is safe, false if path traversal was detected
     */
    protected static boolean isPathSafe(File allowedDir, File destFile) {
        try {
            String canonicalAllowedDir = allowedDir.getCanonicalPath();
            String canonicalDest = destFile.getCanonicalPath();
            return canonicalDest.startsWith(canonicalAllowedDir + File.separator)
                   || canonicalDest.equals(canonicalAllowedDir);
        } catch (IOException e) {
            System.err.println("SECURITY: Path validation failed - " + e.getMessage());
            return false;
        }
    }

    /**
     * Validates that a decoded file path is within allowed directories:
     * the web root or any configured scan folder.
     * Prevents path traversal via Base64-encoded requests.
     *
     * SECURITY: true only when the session is authenticated AND the user is an admin.
     * Peer IP is never consulted — behind the Cloudflare tunnel every caller is loopback,
     * so IP-based "local caller" trust means "the whole internet" (#3126/#3128/#3129).
     */
    /**
     * SECURITY (#3068/#3126): constant-time check of the per-install internal-call secret.
     * Used by endpoints that the server calls on itself over loopback (setnode.php, fileexist.fn)
     * and that must NOT be reachable by an external client. Replaces the old peer-IP "local call"
     * trust, which behind the tunnel trusted the whole internet.
     */
    boolean isValidInternalSecret(String provided) {
        try {
            if (provided == null || provided.isEmpty()) return false;
            String expected = NetUtils.getNodeSecret(appendage);
            if (expected == null || expected.isEmpty()) return false;   // fail closed
            byte[] a = provided.getBytes("UTF-8");
            byte[] b = expected.getBytes("UTF-8");
            return java.security.MessageDigest.isEqual(a, b);
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * SECURITY (#3111): serve-time folder authorization, open-by-DEFAULT with ACL restrictions.
     * Returns true if `user` may READ `decodedFolder`. Semantics (must match getfolderperm.fn):
     *   - admin: always true.
     *   - if a governing ACL exists (local .acl.hivebot, else the nearest ancestor with a depth="*"
     *     inheritable entry, up to a scan root): the user needs an entry whose permission contains 'r'.
     *   - if NO ACL governs the folder at all: true (unprotected folders stay open — do NOT deny on
     *     the display logic's "none", which conflates "excluded" with "no ACL").
     * Fail CLOSED on error only when an ACL was found but could not be parsed.
     */
    // SECURITY (#3721): true when the session user is DENIED the folder that holds this md5's file.
    // Shared by the md5-keyed endpoints (gettranslate_json.fn, gettranscribestatus.fn) so they enforce
    // the same folder ACL as getfile.fn (#3111). Open by default: unknown path or admin => not denied.
    // Extracted to keep handleClient() under the JVM 64KB method limit.
    boolean md5FolderDenied(String md5, String sAuthUUID, boolean bUserAuthenticated) {
        try {
            if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) return false;
            String p = null;
            try { p = wf.getlocalfilepath_existing(md5); } catch (Exception ex) {}
            if (p == null || p.isEmpty()) { try { p = wf.getlocalfilepath(md5); } catch (Exception ex) {} }
            if (p == null || p.isEmpty()) return false;
            String folder = new File(p).getParent();
            UserSession us = uuidmap.get(sAuthUUID);
            String user = (us != null) ? us.getUsername() : null;
            return folder != null && !userCanReadFolder(folder, user, false);
        } catch (Throwable e) {
            return false;
        }
    }

    // SECURITY (#3728): may this session read `path` through the legacy non-/cass base64
    // direct-serve branch (/<base64(path)>.<ext>)? Needs a full session (a public-link token is a
    // per-file capability, #3142, and that branch runs before the public-link scope check), the path
    // inside the allowed dirs, and the folder ACL (#3111) allowing the user; admins bypass the ACL.
    // Before this, any session could read an ACL-denied file here, and viewimg2.htm handed out the URL.
    boolean b64ServeAllowed(String path, String sAuthUUID, boolean bUserAuthenticated) {
        try {
            if (!bUserAuthenticated || sAuthUUID == null || sAuthUUID.isEmpty()) return false;
            UserSession us = uuidmap.get(sAuthUUID);
            if (us == null || us.isPublicLink()) return false;
            if (!isPathWithinAllowedDirs(path)) return false;
            if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) return true;
            String folder = new File(path).getParent();
            return folder != null && userCanReadFolder(folder, us.getUsername(), false);
        } catch (Throwable e) {
            return false;
        }
    }

    // Endpoints a public-link token may use: it is a per-file serving capability, not a session (#3142).
    static final java.util.Set<String> PUBLIC_LINK_SCOPE = new java.util.HashSet<>(java.util.Arrays.asList(
        "getfile.fn", "getfilepart.fn", "getts.fn", "getvideo.m3u8", "getfileinfo.fn"));

    // How this request's session must be demoted before dispatch. Out of line to keep handleClient()
    // under the JVM 64KB method limit.
    //   1 = cross-site request to a state-changing endpoint (#3734): run as anonymous, drop the uuid
    //   2 = public-link token used outside the file-serving endpoints (#3142/#3715): run as anonymous
    //   0 = no change
    // The scope is matched on epName, the path's endpoint, never on the query string (#3715).
    int sessionDemotion(String epName, String fname, String[] csrfH, String sAuthUUID, boolean authenticated) {
        if (CSRF_PROTECTED.contains(epName) && isCrossSiteRequest(csrfH)) {
            pw("[csrf] cross-site request to " + epName + " refused (#3734)");
            return 1;
        }
        if (authenticated && sAuthUUID != null) {
            UserSession usPub = uuidmap.get(sAuthUUID);
            if (usPub != null && usPub.isPublicLink() && !PUBLIC_LINK_SCOPE.contains(epName)) {
                pw("[publiclink] token used off file-serving scope on " + fname + " — denied (#3142/#3715)");
                return 2;
            }
        }
        return 0;
    }

    boolean userCanReadFolder(String decodedFolder, String user, boolean isAdmin) {
        return folderAclAllows(decodedFolder, user, isAdmin, 'r');
    }

    // Folder ACL evaluation (#3111), shared by reads ('r') and, since the 8087 upload fix, writes
    // ('w'). Same rules for both: open when no .acl.hivebot governs the folder (local file, or the
    // nearest depth="*" ancestor up to a scan root); admins bypass; a governing ACL that doesn't list
    // the user denies; fail closed if an ACL can't be read. Static so the Netty upload handler can use it.
    public static boolean folderAclAllows(String decodedFolder, String user, boolean isAdmin, char need) {
        if (isAdmin) return true;
        try {
            java.util.Set<String> scanRoots = loadScanRootsForAcl();
            Properties gov = null;                 // the governing ACL properties, or null = none
            File local = new File(decodedFolder + File.separator + ".acl.hivebot");
            if (local.exists()) {
                gov = new Properties();
                InputStream in = new BufferedInputStream(new FileInputStream(local));
                gov.load(in); in.close();
            } else {
                File cur = new File(decodedFolder).getParentFile();
                while (cur != null) {
                    String pp = cur.getAbsolutePath();
                    File pacl = new File(pp + File.separator + ".acl.hivebot");
                    if (pacl.exists()) {
                        Properties pp2 = new Properties();
                        InputStream in = new BufferedInputStream(new FileInputStream(pacl));
                        pp2.load(in); in.close();
                        Properties inh = new Properties();
                        for (String u : pp2.stringPropertyNames()) {
                            String v = pp2.getProperty(u, "");
                            String[] parts = v.split(",");
                            String depth = parts.length > 1 ? parts[1].trim() : ".";
                            if ("*".equals(depth)) inh.setProperty(u, v);
                        }
                        if (!inh.isEmpty()) { gov = inh; break; }
                    }
                    if (scanRoots.contains(pp)) break;
                    cur = cur.getParentFile();
                }
            }
            if (gov == null || gov.isEmpty()) return true;   // no ACL governs -> open
            String v = gov.getProperty(user);
            if (v == null) return false;                     // ACL governs and user not listed -> deny
            String perm = v.split(",")[0].trim();
            return perm.indexOf(need) >= 0;                  // 'r' -> r or rw; 'w' -> rw
        } catch (Throwable e) {
            pw("[acl] folder ACL error for " + decodedFolder + " (need " + need + "): " + e);
            return false;                                    // fail closed when an ACL load fails
        }
    }

    // Scan roots (decoded) from www-rtbackup.properties -> scandir file, for ACL ancestor walk.
    static java.util.Set<String> loadScanRootsForAcl() {
        java.util.Set<String> roots = new java.util.HashSet<String>();
        try {
            File cfg = new File(appendage + "../scrubber/config/www-rtbackup.properties");
            if (cfg.exists()) {
                Properties p = new Properties();
                InputStream is = new BufferedInputStream(new FileInputStream(cfg));
                p.load(is); is.close();
                String scanDirPath = p.getProperty("scandir");
                if (scanDirPath != null) {
                    File sf = new File(appendage + scanDirPath);
                    if (sf.exists()) {
                        Properties sp = new Properties();
                        InputStream s2 = new BufferedInputStream(new FileInputStream(sf));
                        sp.load(s2); s2.close();
                        for (String dir : sp.getProperty("scandir", "").split(";"))
                            if (!dir.isEmpty()) roots.add(java.net.URLDecoder.decode(dir.trim(), "UTF-8"));
                    }
                }
            }
        } catch (Throwable e) { /* best effort */ }
        return roots;
    }

    /**
     * SECURITY (#3127): the real client IP for rate limiting. Behind the same-host Cloudflare tunnel
     * the TCP peer is always loopback, so keying the login limiter on the peer makes ONE global bucket
     * — any anon client can lock out everyone. Trust CF-Connecting-IP ONLY when the peer is the tunnel
     * (loopback/LocalIP); never trust it from an arbitrary peer (it is client-settable otherwise).
     */
    String rateLimitKey(String peerIp, String reqText) {
        try {
            boolean peerIsTunnel = peerIp != null && (peerIp.equals("127.0.0.1")
                    || peerIp.equals("0:0:0:0:0:0:0:1") || peerIp.equals(LocalIP));
            if (peerIsTunnel && reqText != null) {
                for (String line : reqText.split("\r\n")) {
                    String l = line.trim();
                    if (l.toLowerCase().startsWith("cf-connecting-ip:")) {
                        String ip = l.substring(l.indexOf(':') + 1).trim();
                        if (!ip.isEmpty()) return ip;
                    }
                }
            }
        } catch (Throwable e) { /* fall back to peer */ }
        return peerIp;
    }

    boolean isRequestAdmin(String sAuthUUID, boolean bUserAuthenticated) {
        try {
            if (!bUserAuthenticated || sAuthUUID == null || sAuthUUID.isEmpty()) return false;
            UserSession us = uuidmap.get(sAuthUUID);
            if (us == null) return false;
            User user = UserCollection.getInstance().getUsersByName(us.getUsername());
            return user != null && user.getRole() != null && user.getRole().equals("admin");
        } catch (Throwable e) {
            return false;
        }
    }

    // SECURITY (#3074): the session for sUUID if it is still valid (absolute 30 days, idle 24h), else
    // null; an expired session is evicted. Static so the Netty servers (:8086 audio, :8087 upload) apply
    // the same expiry as :8081 instead of trusting any uuidmap entry (#3733).
    public static UserSession sessionIfValid(String sUUID) {
        if (sUUID == null || sUUID.isEmpty()) return null;
        UserSession t = uuidmap.get(sUUID);
        if (t == null) {
            return null;
        }
        final long ABS_MS = 30L * 24 * 60 * 60 * 1000;   // 30 days
        final long IDLE_MS = 24L * 60 * 60 * 1000;        // 24 hours
        long now = System.currentTimeMillis();
        if (now - t.getLoginTime() > ABS_MS || now - t.getLastSeen() > IDLE_MS) {
            uuidmap.remove(sUUID);
            pw("[session] expired uuid (age " + ((now - t.getLoginTime())/60000) + "m, idle "
               + ((now - t.getLastSeen())/60000) + "m) — evicted (#3074)");
            utils.SecurityLog.event("session_expired", utils.SecurityLog.AUTH, "-", port, t.getUsername(),
                    "session expired (age " + ((now - t.getLoginTime())/60000) + " min, idle " + ((now - t.getLastSeen())/60000) + " min)", 0);
            return null;
        }
        t.setLastSeen(now);   // sliding idle window
        return t;
    }

    // #3733: static twin of isRequestAdmin, for the Netty servers.
    public static boolean isAdminUser(String username) {
        try {
            User user = (username != null) ? UserCollection.getInstance().getUsersByName(username) : null;
            return user != null && "admin".equals(user.getRole());
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * @param decodedPath The decoded filesystem path to validate
     * @return true if the path is within an allowed directory
     */
    protected boolean isPathWithinAllowedDirs(String decodedPath) {
        try {
            String canonicalPath = new File(decodedPath).getCanonicalPath();

            // Check against web root
            if (root != null) {
                String canonicalRoot = root.getCanonicalPath();
                if (canonicalPath.startsWith(canonicalRoot + File.separator) || canonicalPath.equals(canonicalRoot)) {
                    return true;
                }
            }

            // Check against configured scan folders
            File scanConfigFile = new File(appendage + "../scrubber/config/www-rtbackup.properties");
            if (scanConfigFile.exists()) {
                Properties scanProps = new Properties();
                InputStream scanStream = new BufferedInputStream(new FileInputStream(scanConfigFile));
                scanProps.load(scanStream);
                scanStream.close();
                String scanDirPath = scanProps.getProperty("scandir");
                if (scanDirPath != null) {
                    File scanFile = new File(appendage + scanDirPath);
                    if (scanFile.exists()) {
                        Properties scanDirProps = new Properties();
                        InputStream scanDirStream = new BufferedInputStream(new FileInputStream(scanFile));
                        scanDirProps.load(scanDirStream);
                        scanDirStream.close();
                        String scanDirs = scanDirProps.getProperty("scandir", "");
                        for (String dir : scanDirs.split(";")) {
                            if (!dir.isEmpty()) {
                                String decodedDir = java.net.URLDecoder.decode(dir.trim(), "UTF-8");
                                String canonicalScanRoot = new File(decodedDir).getCanonicalPath();
                                if (canonicalPath.startsWith(canonicalScanRoot + File.separator) || canonicalPath.equals(canonicalScanRoot)) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("SECURITY: Path validation error - " + e.getMessage());
        }
        return false;
    }

    /* static class data/methods */

    public int serviceRequest(int request) throws ServiceException {
        switch (request) {
            case SERVICE_CONTROL_STOP:
            case SERVICE_CONTROL_SHUTDOWN:
                shutdown = true;
                System.exit(0);
                break;
        }
        return 0;
    }
    public int serviceMain(String[] args) throws ServiceException {
        int count = 0;
        while (!shutdown) {
            try {
                //String[] a = new String[0];
                //a[0] = "8080";
                EventLog.report("WinRun4J - Client",
                        EventLog.INFORMATION, "CASS_STARTED");
                main(args);
            } catch (InterruptedException e) {
            } catch (Exception e) {

            }
        }
        EventLog.report("WinRun4J - Client",
                EventLog.INFORMATION, "CASS_SHUTDOWN");
        return 0;
    }

    //BEGIN ANSI

    /* print to stdout */
    protected static void p(String s) {

        if (bConsole) {
            Date ts_start = Calendar.getInstance().getTime();
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
            String sDate = sdf.format(ts_start);

            long threadID = Thread.currentThread().getId();
            System.out.println(sDate + " [DEBUG] [RT.WebServer-" + threadID + "] " + s);
        }
    }

    public static final String ANSI_RED = "\u001B[31m";
    public static final String ANSI_GREEN = "\u001B[32m";
    public static final String ANSI_YELLOW = "\u001B[33m";
    public static final String ANSI_RESET = "\u001B[0m";

    // Lazy-opened static append PrintStream for pw/pe diagnostic file output.
    // WebServer already has a `log(s, level)` (line 514) that writes to logpath
    // — but logpath isn't set until after startup config load, so pw/pe calls
    // during very early bootstrap would be lost. This writeDiagLog uses a
    // best-effort lazy date-rotated file like the cass-server classes do.
    // See B12 in TODO_BUGS.md.
    private static java.io.PrintStream diagLog = null;
    private static String diagLogDay = "";

    private static void writeDiagLog(String level, String s) {
        try {
            java.util.Date now = java.util.Calendar.getInstance().getTime();
            java.text.SimpleDateFormat daySdf = new java.text.SimpleDateFormat("yyyyMMdd");
            String today = daySdf.format(now);
            synchronized (WebServer.class) {
                if (diagLog == null || !today.equals(diagLogDay)) {
                    if (diagLog != null) {
                        try { diagLog.close(); } catch (Exception ex) {}
                    }
                    String sFilename = appendageRW + "logs/" + today + "_rtserver.log";
                    diagLog = new java.io.PrintStream(new java.io.BufferedOutputStream(
                            new java.io.FileOutputStream(sFilename, true)));
                    diagLogDay = today;
                }
                java.text.SimpleDateFormat tsSdf = new java.text.SimpleDateFormat("yyyy/MM/dd HH:mm:ss");
                long threadID = Thread.currentThread().getId();
                diagLog.println(tsSdf.format(now) + " [" + level + "] [RT.WebServer-" + threadID + "] " + s);
                diagLog.flush();
            }
        } catch (Exception ex) {
            // Swallow — logging must not break the caller.
        }
    }

    protected static void pw(String s) {
        Date ts_start = Calendar.getInstance().getTime();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
        String sDate = sdf.format(ts_start);

        if (bConsole) {
            long threadID = Thread.currentThread().getId();
            System.out.println(ANSI_YELLOW + sDate + " [WARNING] [RT.WebServer-" + threadID + "] " + s + ANSI_RESET);
        }
        writeDiagLog("WARNING", s);
    }

    protected static void pi(String s) {
        Date ts_start = Calendar.getInstance().getTime();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
        String sDate = sdf.format(ts_start);

        if (bConsole) {
            long threadID = Thread.currentThread().getId();
            System.out.println(ANSI_GREEN + sDate + " [INFO ] [RT.WebServer-" + threadID + "] " + s + ANSI_RESET);
        }
        // INFO — skip file write to avoid log spam.
        // writeDiagLog("INFO", s);
    }

    protected static void pe(String s) {
        Date ts_start = Calendar.getInstance().getTime();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
        String sDate = sdf.format(ts_start);

        if (bConsole) {
            long threadID = Thread.currentThread().getId();
            System.out.println(ANSI_RED + sDate + " [ERROR] [RT.WebServer-" + threadID + "] " + s + ANSI_RESET);
        }
        writeDiagLog("ERROR", s);
    }


    /* print to the log file */
    protected static void log(String s, int _loglevel) {

        if (_loglevel <= mLogLevel) {
            Date ts_start = Calendar.getInstance().getTime();
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
            String sDate = sdf.format(ts_start);

            synchronized (log) {
                log.println(sDate + " " + _loglevel + " " + s);
                log.flush();
            }
            pi(sDate + " " + _loglevel + " " + s);
        }
    }

    //END ANSI

    //log
    static PrintStream log = null;
    static String logpath = "";

    /* our server's configuration information is stored
     * in these properties
     */
    //protected static Properties props = new Properties();

    /* Where worker threads stand idle */
    static Vector threads = new Vector();

    /* the web server's virtual root */
    static File root;
    static String root_path;
    static File incoming;

    /* timeout on client connections */
    static int timeout = 0;

    /* max # worker threads.
     * Raised from 5 (legacy NCSA-httpd default) to 32 so bursts of concurrent
     * downloads aren't serialized 5-at-a-time. Workers mostly do I/O; the JVM
     * has no trouble with 32+ I/O-bound threads.
     * Override via `workers=<n>` in www-server.properties.
     */
    static int workers = 32;

    /* port */
    static int port = 0;

    static int nettyport = 0;
    static int nettyport_post = 0;

    static String password = "";   // #3265: no longer loaded from config (the retired shared password, #3155)

    static int timeshut = 60;
    static boolean bExitAfterTimeshut = false;

    static boolean bCloudHosted = false;
    static boolean bAWSHosted = false;
    static boolean bLogUserPw = false;

    static String sMailFromPassword = "";
    static String sMailFrom = "";
    static String sMailHost = "";
    static String sMailPort = "";
    static String LocalIP = "";
    static HashMap<String,String> blackList=new HashMap<String, String>();


    static String sMailHostPOP = "";
    static String sMailPortPOP = "";

    static String sMailAllowMail = "";
    static String sMailSendMail = "";
    static String sMailScanMail = "";
    static String sMailNotify = "";


    boolean bRedirectBulker = false;
    String sRedirectBulkerURL = "";


    String sMode = "";

    String sScanDirectory11 = "";
    String sScanDirectory12 = "";
    String sScanDirectory13 = "";

    String sScanDirectory21 = "";
    String sScanDirectory22 = "";
    String sScanDirectory23 = "";

    String sScanDirectory31 = "";
    String sScanDirectory32 = "";
    String sScanDirectory33 = "";

    String sScanDirectory41 = "";
    String sScanDirectory42 = "";
    String sScanDirectory43 = "";

    String sScanMode = "";
    String sScanMode2 = "";
    String sScanMode3 = "";
    String sScanMode4 = "";

    String sBackupDirectory = "";
    String sBackupDirectory2 = "";
    String sBackupDirectory3 = "";
    String sBackupDirectory4 = "";

    String sBackupMode1 = "";
    String sBackupMode2 = "";
    String sBackupMode3 = "";
    String sBackupMode4 = "";

    String sSyncDirectory1 = "";
    String sSyncDirectory2 = "";
    String sSyncDirectory3 = "";
    String sSyncDirectory4 = "";

    String sSyncMode1 = "";
    String sSyncMode2 = "";
    String sSyncMode3 = "";
    String sSyncMode4 = "";


    //String sSyncMode = "";
    //String sSyncDirectory = "";

    String serveros="win";

    String qAccounts="";
    String sendAccounts="";
    String mailGroups="";

    String sRepFactor = "3";  //Replication Factor

    static int mLogLevel = 1; //default loglevel=1

    static boolean bButtonModelNew=true;

    static boolean bAllowPeer = false;  //allow connections from peers
    static boolean bWindowsServer = false;
    // Default off. When true, every p()/pw()/pi() call does a synchronized
    // System.out.println — under concurrent load this serializes workers on
    // the stdout monitor and can add ~200ms/request × concurrency. Enable
    // via `console=true` in www-server.properties only when debugging.
    static boolean bConsole = false;

    static boolean bIsPrevious = false; //user clicked on previous button (setup wizard)
    static boolean bIsExpressSetup = false;
    static String sAllowPeer = ""; //setup wizard - are peers allowed
    static String sAllowOtherUsers = "";
    static String sAllowRemote = "";
    //0-OFF,1-Scan local only,2-Scan on click folder, 3-Scan complete
    static int scanTreeMode=0;
    static int scanTreeVariant=1;
    static int scanTreeVelocity=20;

    String sSignature = ""; //Server Signature
    String adminuser = "";
    String adminpw1 = "";
    String useraccounts = "";
    String syncrules1 = "";
    String syncrules2 = "";
    String syncrules3 = "";
    String syncrules4 = "";


    String sFileNameFolder = "";

    static String dbmode = "cass"; //assume cassandra db by default

    static boolean bWritePerfLog = false;
    static boolean bBase64Pic = true; //default use base64

    static String sMD5Blacklist = ""; //MD5 of blacklist file
    static String sBlackListOld = ""; //Old blacklist file (before changes)


    static String sProperty = "";
    static String sPropertyValue = "";

    static String sAuxBoxUser="";
    static String sAuxBoxPassword="";
    static String sAuxCluster="";


    String useremail = "";

    String retries = "3";

    static Boolean bAnalyticsGA = false;
    static Boolean bAnalyticsSH = false;
    static String sAnalyticsKeyGA = "";
    static String sAnalyticsKeySH = "";

    static Boolean bCloudAmazon = false;
    static Boolean bDriveAmazonURL = false;

    String msg_date = "";
    String msg_body = "";
    String msg_type = "";
    String msg_user = "";

    static String THUMBNAIL_OUTPUT_DIR="";
    static String DB_PATH="";

    static String appendage = "";
    static String appendageRW = "";


    /* load www-server.properties from java.home */
    // SECURITY (#3265): remove the retired 'password=' key once. Line-based, so every other line and
    // comment is kept byte for byte (ISO-8859-1, like any .properties file); temp file + atomic move.
    static void stripLegacyPasswordKey(File f) {
        if (f == null || !f.isFile()) return;
        try {
            java.nio.charset.Charset cs = java.nio.charset.StandardCharsets.ISO_8859_1;
            java.util.List<String> kept = new java.util.ArrayList<>();
            boolean removed = false;
            for (String l : java.nio.file.Files.readAllLines(f.toPath(), cs)) {
                String t = l.trim();
                if (t.startsWith("password=") || t.startsWith("password ") || t.startsWith("password:")) { removed = true; continue; }
                kept.add(l);
            }
            if (!removed) return;
            java.nio.file.Path tmp = f.toPath().resolveSibling(f.getName() + ".tmp");
            java.nio.file.Files.write(tmp, kept, cs);
            java.nio.file.Files.move(tmp, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            pw("[#3265] removed the retired 'password=' key from " + f.getPath());
        } catch (Exception e) {
            pw("[#3265] could not remove the legacy password key from " + f + ": " + e);
        }
    }

    // SECURITY (#3265): existing installs keep the legacy uiv3 pages they were installed with
    // (update_web.sh only refreshes uiv5/dist), and those still carry the retired shared password in
    // dead pw= params, pw hidden inputs and getconfig.htm's password field. Clear ANY value in those
    // fields, in these 8 pages only, so the literal never has to appear in code (s4 greps the JAR).
    static final String[] LEGACY_PW_PAGES = { "echoClient5.htm", "auth.htm", "getconfig.htm", "welcome.htm",
        "welcome_header.htm", "navbar2_bs.htm", "navbar2_bs_static.htm", "sidebar2_bs.htm" };
    static void stripLegacyPasswordPages(File webRoot) {
        if (webRoot == null) return;
        java.nio.charset.Charset cs = java.nio.charset.StandardCharsets.ISO_8859_1;
        for (String n : LEGACY_PW_PAGES) {
            File f = new File(webRoot, "cass" + File.separator + n);
            if (!f.isFile()) continue;
            try {
                String before = new String(java.nio.file.Files.readAllBytes(f.toPath()), cs);
                String after = before
                    .replaceAll("(?i)(name=\"pw\"\\s+value=\")[^\"]*(\")", "$1$2")
                    .replaceAll("(?i)(name=password\\s+value=)[^\\s>]+", "$1\"\"")
                    .replaceAll("(?i)([?&]pw=)[^&\"'\\s<>]+", "$1");
                if (after.equals(before)) continue;
                java.nio.file.Path tmp = f.toPath().resolveSibling(n + ".tmp");
                java.nio.file.Files.write(tmp, after.getBytes(cs));
                java.nio.file.Files.move(tmp, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                pw("[#3265] cleared legacy pw values in " + f.getPath());
            } catch (Exception e) {
                pw("[#3265] could not clean " + f + ": " + e);
            }
        }
    }

    static void loadProps() throws IOException {

        Properties props = new Properties();

        //p(System.getProperty("java.home"));
        String sPath = appendage + "config/" + "www-server.properties";
        p("looking for config: " + sPath);
        File f = new File
                (appendage + "config/" + "www-server.properties");
        if (f.exists()) {
            InputStream is =new BufferedInputStream(new
                    FileInputStream(f));
            props.load(is);
            is.close();
            String r = props.getProperty("root");
            if (r != null) {
                root = new File(appendage + r);
                if (!root.exists()) {
                    pe(root + " doesn't exist as server root");
                    throw new Error(root + " doesn't exist as server root");
                }
            }

            r = props.getProperty("incoming");
            if (r != null) {
                incoming = new File(appendage + r);
                if (!incoming.exists()) {
                    pe(incoming + " doesn't exist as server root");
                    throw new Error(incoming + " doesn't exist as error folder");
                }
            }


            r = props.getProperty("timeout");
            if (r != null) {
                timeout = Integer.parseInt(r);
            }

            r = props.getProperty("buttonmodel");
            if (r != null) {
                bButtonModelNew = Integer.parseInt(r)==2;
            }
            r = props.getProperty("workers");
            if (r != null) {
                workers = Integer.parseInt(r);
            }

            r = props.getProperty("scantreevelocity");
            if (r != null) {
                scanTreeVelocity = Integer.parseInt(r);
            }
            r = props.getProperty("port");
            if (r != null) {
                port = Integer.parseInt(r);
            }

            r = props.getProperty("nettyport");
            if (r != null) {
                nettyport = Integer.parseInt(r);
            }

            r = props.getProperty("nettyport_post");
            if (r != null) {
                nettyport_post = Integer.parseInt(r);
            }

            // SECURITY (#3265): the retired shared password (#3155) is no longer loaded, and is removed
            // from an installed config that still carries it (updates never rewrite the appendage config).
            if (props.containsKey("password")) stripLegacyPasswordKey(f);
            stripLegacyPasswordKey(new File(appendage + "../rtserver/config/www-server.properties"));   // 2nd installed copy
            stripLegacyPasswordPages(root);

            r = props.getProperty("timeshut");
            if (r != null) {
                timeshut = Integer.parseInt(r);
                bExitAfterTimeshut = true;
            }

            r = props.getProperty("cloudhosted");
            if (r != null) {
                bCloudHosted = Boolean.parseBoolean(r);
            }

            r = props.getProperty("awshosted");
            if (r != null) {
                bAWSHosted = Boolean.parseBoolean(r);
            }

            r = props.getProperty("logpw");
            if (r != null) {
                bLogUserPw = Boolean.parseBoolean(r);
            }

            r = props.getProperty("writeperflog");
            if (r != null) {
                bWritePerfLog = Boolean.parseBoolean(r);
            }

            r = props.getProperty("dobase64");
            if (r != null) {
                bBase64Pic = Boolean.parseBoolean(r);
            }

            r = props.getProperty("log");
            if (r != null) {
                if (appendageRW.length() > 0) {
                    logpath = appendageRW + "/" + r;
                } else {
                    logpath = r;
                }
                // Only open the log stream on first load. Reopening on every
                // reload creates a new PrintStream/BufferedOutputStream/FileOutputStream
                // per call — under concurrent accept load this was the dominant
                // cost that starved the accept loop.
                if (log == null || log == System.out) {
                    File logFile = new File(logpath);
                    try {
                        log = new PrintStream(new BufferedOutputStream(
                                new FileOutputStream(logpath, true)));
                        log("opened log file: " + logpath, 1);
                    } catch (IOException e) {
                        pw("[WebServer] WARNING: Log file could not be opened: " + logFile.getAbsolutePath());
                    }
                }
            }

            r = props.getProperty("allowpeer");
            if (r != null) {
                bAllowPeer = Boolean.parseBoolean(r);
            }

            r = props.getProperty("winserver");
            if (r != null) {
                bWindowsServer = Boolean.parseBoolean(r);
            }

            r = props.getProperty("scantreemode");
            if (r != null && scanTreeMode==0) {
                scanTreeMode = Integer.parseInt(r);
            }

            r = props.getProperty("scantreevariant");
            if (r != null) {
                if(bWindowsServer){
                    scanTreeVariant = Integer.parseInt(r);
                }
            }
            if(!bWindowsServer){
                scanTreeVariant = 0;
            }

            r = props.getProperty("dbmode");
            if (r != null) {
                dbmode = r;
            }

            r = props.getProperty("console");
            if (r != null) {
                bConsole = Boolean.parseBoolean(r);
            }

            r = props.getProperty("loglevel");
            if (r != null) {
                mLogLevel = Integer.parseInt(r);
            }

        } else {
            pw("WARNING: file not found " + f.getAbsolutePath());
        }

        /* if no properties were specified, choose defaults */
        if (root == null) {
            root = new File(System.getProperty("user.dir"));
        }
        //if (timeout <= 1000) {
        //    timeout = 5000;
        //}
        //if (workers < 25) {
        //    workers = 5;
        //}
        if (log == null) {
            p("logging to stdout");
            log = System.out;
        }
    }

    public void loadPropsProcessor() throws IOException {

        String sPath = appendage + "../scrubber/config/" + "www-processor.properties";
        p("looking for config: " + sPath);


        File f = new File
                (
                        appendage +
                                ".."+
                                File.separator+
                                "scrubber"+
                                File.separator+
                                "config"+
                                File.separator+
                                "www-processor.properties");

        Properties props=new Properties();

        if (f.exists()) {
            InputStream is =new BufferedInputStream(new
                    FileInputStream(f));
            props.load(is);
            is.close();
            String r = props.getProperty("thumbnaildir");
            if (r != null) {
                THUMBNAIL_OUTPUT_DIR = r;
            }
            p("Thumbnail dir = " + THUMBNAIL_OUTPUT_DIR);

            r = props.getProperty("dbpath");
            if (r != null) {
                DB_PATH = r;
            }
            p("DB_PATH = " + DB_PATH);

        } else {
            pw("[loadPropsProcessor()] WARNING config/www.processor-properties does not exist");
        }
    }

    static void loadPropsMailer() throws IOException {

        Properties props = new Properties();

        String r = "";
        //p(System.getProperty("java.home"));

        String sPath = "";
        if (bCloudHosted) {
            sPath = "config/www-mailer.properties";
        } else {
            //sPath = "../../../mailer/config/www-mailer.properties";
            sPath = appendage + "config/www-mailer.properties";
        }

        try {
            File f = new File(sPath);
            //p("config path: " + sPath);
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new
                        FileInputStream(f));
                props.load(is);
                is.close();

                r = props.getProperty("smtphost");
                if (r != null) {
                    sMailHost = r;
                }
                r = props.getProperty("smtpport");
                if (r != null) {
                    sMailPort = r;
                }
                r = props.getProperty("pop3host");
                if (r != null) {
                    sMailHostPOP = r;
                }
                r = props.getProperty("pop3port");
                if (r != null) {
                    sMailPortPOP = r;
                }
                r = props.getProperty("allowmail");
                if (r != null) {
                    sMailAllowMail = r;
                }
                r = props.getProperty("sendmail");
                if (r != null) {
                    sMailSendMail = r;
                }
                r = props.getProperty("scanmail");
                if (r != null) {
                    sMailScanMail = r;
                }
                r = props.getProperty("notifymail");
                if (r != null) {
                    sMailNotify = r;
                }
                r = props.getProperty("pop3user");
                if (r != null) {
                    sMailFrom = r;
                }
                r = props.getProperty("pop3pw");
                if (r != null) {
                    sMailFromPassword = r;
                }
            } else {
                pw("WARNING: Mailer config file does not exist: " + f.getAbsolutePath() );
            }

        } catch (IOException e) {
            pw("WARNING: mailer config file not found.");
        } catch (Exception e) {
            pw("WARNING: mailer config file not found.");
        }


    }

    static void loadPropsCloud() throws IOException {
        String r = "";
        String sPath = appendage + "config/www-cloud.properties";
        Properties props = new Properties();

        try {
            boolean sExists = new File(sPath).exists();
            //p("config path: " + sPath);
            if (sExists) {
                File f = new File(sPath);
                InputStream is =new BufferedInputStream(new
                        FileInputStream(f));
                props.load(is);
                is.close();

                r = props.getProperty("drive_amazon");
                if (r != null) {
                    bCloudAmazon = Boolean.parseBoolean(r);
                }
            } else {
                pw("WARNING: Cloud config file does not exist: " + sPath);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    static void loadPropsAnalytics() throws IOException {

        Properties props = new Properties();

        String r = "";
        //p(System.getProperty("java.home"));

        String sPath = "";
        if (bCloudHosted) {
            sPath = "config/www-analytics.properties";
        } else {
            //sPath = "../../../mailer/config/www-mailer.properties";
            sPath = appendage + "config/www-analytics.properties";
        }

        try {
            boolean sExists = new File(sPath).exists();
            //p("config path: " + sPath);
            if (sExists) {
                File f = new File(sPath);
                InputStream is =new BufferedInputStream(new
                        FileInputStream(f));
                props.load(is);
                is.close();

                r = props.getProperty("events_ga");
                if (r != null) {
                    bAnalyticsGA = Boolean.parseBoolean(r);
                }

                r = props.getProperty("events_sh");
                if (r != null) {
                    bAnalyticsSH = Boolean.parseBoolean(r);
                }

                r = props.getProperty("key_ga");
                if (r != null) {
                    sAnalyticsKeyGA = r;
                }

                r = props.getProperty("key_sh");
                if (r != null) {
                    sAnalyticsKeySH = r;
                }

            } else {
                pw("WARNING: Analytics config file does not exist: " + sPath);
            }

        } catch (IOException e) {
            pw("WARNING: mailer config file not found.");
        } catch (Exception e) {
            pw("WARNING: mailer config file not found.");
        }
    }

    static void printProps() {
        log("root="+root, 1);
        log("incoming="+incoming, 1);
        log("timeout="+timeout, 1);
        log("buttonmodel="+bButtonModelNew, 1);
        log("workers="+workers, 1);
        log("port="+port, 1);
        log("nettyport="+nettyport, 1);
        log("nettyport_post="+nettyport_post, 1);
        log("password=" + (password != null && !password.isEmpty() ? "<set>" : "<unset>"), 1);  // SECURITY (#3140): don't log the secret
        log("timeshut="+timeshut, 1);
        log("exitaftertimeshut="+bExitAfterTimeshut,1);
        log("cloudhosted="+bCloudHosted,1);
        log("awshosted="+bAWSHosted,1);
        log("log="+logpath,1);

        log("writeperflog="+bWritePerfLog,1);
        log("dobase64="+bBase64Pic,1);
        log("allowpeer="+bAllowPeer,1);
        log("winserver="+bWindowsServer,1);
        log("console="+bConsole,1);

        log("scantreemode="+scanTreeMode,1);
        log("scantreevariant="+scanTreeVariant,1);
        log("dbmode="+dbmode,1);
        //mailer

        log("smtphost="+sMailHost,1);
        log("smtpport="+sMailPort,1);
        log("pop3host="+sMailHostPOP,1);
        log("pop3port="+sMailPortPOP,1);
        log("pop3user="+sMailFrom,1);
        log("pop3pw="+sMailFromPassword,1);

        log("allowmail="+sMailAllowMail,1);
        log("sendwmail="+sMailSendMail,1);
        log("scanmail="+sMailScanMail,1);

        log("events_ga="+bAnalyticsGA,1);
        log("events_sh="+bAnalyticsSH,1);
        log("key_ga="+sAnalyticsKeyGA,1);
        log("key_sh="+sAnalyticsKeySH,1);

    }

    static int UpdateConfigProp(String _name, String _value, String _config) {

        Properties props = new Properties();

        try {
            File f = new File(_config);

            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();
                String r = props.getProperty(_name);
                if (r != null ) {
                    //p("Old value = " + r);
                    if (!r.equals(_value)) {
                        props.setProperty(_name, _value);
                        //p("New value = " + props.getProperty(_name));
                        if (_name.length() > 0) {
                            OutputStream os = new BufferedOutputStream(new FileOutputStream(f));
                            props.store(os, "comments");
                            os.close();
                        } else {
                            p("Skipping blank value.");
                        }
                    } else {
                        //p("same as current value. skipping config write.");
                    }
                } else {
                    p("Setting doesn't exist in file. Adding it...");
                    if (_name.length() > 0) {
                        props.setProperty(_name, _value);
                        p("New value = " + props.getProperty(_name));
                        OutputStream os = new BufferedOutputStream(new FileOutputStream(f));
                        props.store(os, "comments");
                        os.close();
                    } else {
                        p("Skipping blank value.");
                    }
                }
            } else {
                p("File not found. exiting...");
            }
            return 0;

        } catch (Exception e) {
            e.printStackTrace();
            return -1;
        }

    }

    public static void main(String[] a) throws Exception {

        boolean result = false;
        pi("-------------------------------------------------------------------------");
        pi(" █████╗ ██╗  ████████╗███████╗██████╗  █████╗ ███╗   ██╗████████╗███████╗");
        pi("██╔══██╗██║  ╚══██╔══╝██╔════╝██╔══██╗██╔══██╗████╗  ██║╚══██╔══╝██╔════╝");
        pi("███████║██║     ██║   █████╗  ██████╔╝███████║██╔██╗ ██║   ██║   █████╗  ");
        pi("██╔══██║██║     ██║   ██╔══╝  ██╔══██╗██╔══██║██║╚██╗██║   ██║   ██╔══╝  ");
        pi("██║  ██║███████╗██║   ███████╗██║  ██║██║  ██║██║ ╚████║   ██║   ███████╗");
        pi("╚═╝  ╚═╝╚══════╝╚═╝   ╚══════╝╚═╝  ╚═╝╚═╝  ╚═╝╚═╝  ╚═══╝   ╚═╝   ╚══════╝");
        pi("-------------------------------------------------------------------------");

        pi("Working Directory[1] = " + System.getProperty("user.dir"));

        Path currentRelativePath = Paths.get(".");
        String sPath = currentRelativePath.toAbsolutePath().toString();
        pi("Current absolute[1]  = " + sPath);

        //File directory = new File("../app/projects/rtserver").getAbsoluteFile();
        File directory = new File("/Applications/Alterante.app/Contents/AlteranteJava.app/Contents/MacOS").getAbsoluteFile();
        if (directory.exists())
        {
            p("[init] Found app directory. Setting working dir to it");
            result = (System.setProperty("user.dir", directory.getAbsolutePath()) != null);
            p("set user.dir  = " + result);

            appendage = "/Applications/Alterante.app/Contents/AlteranteJava.app/Contents/app/projects/rtserver/";
            p("appendage  = " + appendage);

        } else {
            p("[init] Not Found app directory.");
        }

        Appendage app = new Appendage();
        appendage = app.getAppendage();
        appendageRW = app.getAppendageRW();

        p("Working Directory[2] = " + System.getProperty("user.dir"));

        p("-----------------------------------------");


        System.setProperty("java.net.preferIPv4Stack" , "true");
        loadProps();
        loadPropsMailer();
        loadPropsAnalytics();
        loadPropsCloud();
        // One-time file-type config fixes for existing installs (.mmv typo -> .wmv). PROJECT_TAB_ADMIN_FILETYPES M5.
        utils.FileTypesConfig.migrateLegacyKeys();
        printProps();

        if(nettyport == 0){//set nettyport 8084 by default
            nettyport = 8084;
            UpdateConfigProp("nettyport", String.valueOf(nettyport), "config/www-server.properties");
        }
        (new Thread(new HttpStaticFileServer(nettyport, uuidmap))).start();

        if(nettyport_post == 0){//set nettyport 8085 by default
            nettyport_post = 8085;
        }
        (new Thread(new HttpUploadServer(nettyport_post, uuidmap))).start();

        //int port = 8080;
        p("*********** a = " + a[0].length());
        if (a[0] != null && a[0].length() > 0) {
            port = Integer.parseInt(a[0]);
        }

        File pubkey = new File(appendage + "../rtserver/" + RSACrypto.PUBIC_KEY_FILE);
        File privkey = new File(appendage + "../rtserver/" + RSACrypto.PRIVATE_KEY_FILE);

        if(!pubkey.exists()||!privkey.exists()){
            RSACrypto rc = new RSACrypto();
            rc.generateKeys();
        }

        printProps();

        int nTries = 0;
        InetAddress clientIP = null;
        while (clientIP == null && nTries < 10) {
            try {
                nTries++;
                p("Try getLocalhost #" + nTries);
                clientIP = NetUtils.getLocalAddressNonLoopback2();
            } catch (Exception e) {
                e.printStackTrace();
                Thread.sleep(6000);
            }
        }
        if (clientIP != null) {
            LocalIP = clientIP.getHostAddress();
        } else {
            log("WARNING: getLocalHost() failed. Going to Loopback mode.", 0);
            try {
                clientIP = InetAddress.getLocalHost();
                LocalIP = clientIP.getHostAddress();
            } catch (Exception e) {
                log("WARNING: getLocalHost failed in LOOPback. Exiting...", 0);
                System.exit(-1);
            }
        }
        log("Server IP = " + LocalIP, 0);

        // Fix #2 (2026-06-11): keep LocalIP fresh across network/IP changes WITHOUT a restart.
        // LocalIP is set once above at startup; on a Wi-Fi/network change it went stale, so the
        // getfile.fn resolver (which is passed LocalIP) kept probing the dead old IP — a 500ms
        // isNodeAvailable timeout — and returned the 33-byte md5 fallback until the app was
        // restarted. This daemon re-detects the local IP every 10s, mirroring ClientService's
        // selection (incl. the broadcastip=loopback override), and updates the static so all
        // consumers track the current address. See internal/INVESTIGATION_260611.md.
        Thread localIpRefresher = new Thread(new Runnable() {
            public void run() {
                while (true) {
                    try {
                        Thread.sleep(10000);
                        InetAddress freshAddr = NetUtils.getLocalAddressNonLoopback2();
                        if (freshAddr == null) continue;
                        String fresh = freshAddr.getHostAddress();
                        String bcast = NetUtils.getBroadcastIP();
                        if (bcast != null && (bcast.equalsIgnoreCase("loopback") || bcast.equals("127.0.0.1"))) {
                            fresh = "127.0.0.1";
                        }
                        if (fresh != null && fresh.length() > 0 && !fresh.equals(LocalIP)) {
                            log("LocalIP refreshed (network change): " + LocalIP + " -> " + fresh, 0);
                            LocalIP = fresh;
                        }
                    } catch (Exception e) {
                        // transient (interface flap mid-switch); retry next cycle
                    }
                }
            }
        }, "localip-refresher");
        localIpRefresher.setDaemon(true);
        localIpRefresher.start();

        //LocalFuncs c8 = new LocalFuncs();
        //c8.loadNumberOfCopies(LocalIP);

        wf = new utils.WebFuncs(LocalIP);

        Runtime.getRuntime().addShutdownHook(new Thread() {
            public void run() {
                log("*** SHUTDOWN DETECTED ***", 0);
                // Guarantee termination: several non-daemon threads (Netty
                // event loops, RT worker pool, Scanner, Processor) can block
                // clean JVM exit even after shutdown hooks complete. If we're
                // still alive 5s after this hook fires, force-halt. Daemon so
                // it doesn't block shutdown on its own.
                Thread killer = new Thread(() -> {
                    try {
                        Thread.sleep(5000);
                        log("*** SHUTDOWN TIMED OUT — FORCING HALT ***", 0);
                        Runtime.getRuntime().halt(0);
                    } catch (InterruptedException ignored) {
                    }
                }, "shutdown-killer");
                killer.setDaemon(true);
                killer.start();
                wf.closeDB();
            }
        });


        /* start worker threads */
        for (int i = 0; i < workers; ++i) {
            Worker w = new Worker();
            Thread t = new Thread(w, "worker #"+1);
            t.setPriority(Thread.MAX_PRIORITY);
            t.start();
            threads.addElement(w);

        }

        // Start a background reloader so config changes are picked up without
        // blocking the accept loop on every connection. loadProps/Mailer were
        // previously called inline here — under concurrent load they starved
        // accept() because loadProps re-opens the log stream and stats several
        // files on each call (10 simultaneous requests → 9/10 timed out at 30s).
        startConfigReloader();

        // #3740/#3741: security activity log (logs/<date>_security.log -> H2 in ../rtserver/security), for
        // uiv5 Admin > Activity. LocalIP is read live: the tunnel peer is loopback or LocalIP (#3127).
        utils.SecurityLog.setLocalIpSupplier(() -> LocalIP);
        utils.SecurityLog.init(appendageRW + "logs", appendageRW + "../rtserver/security");

        ServerSocket ss = new ServerSocket(port);
        while (!shutdown) {
            Socket s = ss.accept();

            boolean bAllow = false;
            if (bAllowPeer) {
                //allow calls from anywhere
                bAllow = true;
            } else {
                //test if server IP == client IP
                String sCaller = s.getInetAddress().getHostAddress();
                p("**************------- > scaller = " + sCaller);
                if (sCaller.equals(LocalIP)) {
                    bAllow = true;
                } else {
                    if (sCaller.equals("127.0.0.1") || sCaller.equals("0:0:0:0:0:0:0:1%0") || sCaller.equals("0:0:0:0:0:0:0:1")) {
                        bAllow = true;
                    } else {
                        log("****Blocked scaller = " + sCaller, 1);
                        s.close();
                    }
                }
            }

            if (bAllow) {
                Worker w = null;
                synchronized (threads) {
                    if (threads.isEmpty()) {
                        Worker ws = new Worker();
                        ws.setSocket(s);
                        (new Thread(ws, "additional worker")).start();
                    } else {
                        w = (Worker) threads.elementAt(0);
                        threads.removeElementAt(0);
                        w.setSocket(s);
                    }
                }
            }
        } //while
    } //main
} //class webserver







class Worker extends WebServer implements HttpConstants, Runnable {
    final static int BUF_SIZE = 1 * 1024 * 1024;
    //final static int BUF_SIZE_POST = 8 * 1024 * 1024;

    static final byte[] EOL = {(byte)'\r', (byte)'\n' };

    /* buffer to use for requests */
    byte[] buf;
    /* Socket to client we're handling */
    private Socket s;
    long timestamp1 = 0;
    long timestamp2 = 0;
    String sPathDec;


    Worker() {
        //buf = new byte[BUF_SIZE];
        s = null;
        timestamp1 = System.currentTimeMillis();

    }

    synchronized void setSocket(Socket s) {
        this.s = s;
        notify();
    }

    public synchronized void run() {
        while(true) {
            if (s == null) {
                /* nothing to do */
                try {
                    wait();
                } catch (InterruptedException e) {
                    /* should not happen */
                    continue;
                }
            }
            try {
                //p("handleclient");
                buf = new byte[BUF_SIZE];
                //p("sizeof buf[] #1" + buf.length);
                handleClient();
                buf = null;

            } catch (Exception e) {
                e.printStackTrace();
            }
            /* go back in wait queue if there's fewer
             * than numHandler connections.
             */
            s = null;
            Vector pool = WebServer.threads;
            synchronized (pool) {
                if (pool.size() >= WebServer.workers) {
                    /* too many threads, exit this one */
                    return;
                } else {
                    pool.addElement(this);
                }
            }
        }
    }

    void handleClient() throws IOException {

        //Facebook Post
        String sFBToken="";
        String sFBText="";

        //User Multi Cluster
        String sMultiClusterName="";
        String sMultiClusterUser="";
        String sMultiClusterPassword="";
        String sMultiClusterID="";

        boolean bPasswordValid = false;
        boolean bRedirect = false;
        String sRedirectURI = "";
        boolean bWindows = false;
        boolean bLinux = false;
        boolean bMobile = false;
        boolean bAltRequestHeader = false;   // "X-Alt-Request: 1" — CSRF guard for state-changing uiv5 GETs (setfiletypes-json.fn)
        String[] csrfH = new String[6];      // #3734 Fetch-Metadata headers (+[5] Content-Length, #3077), filled by noteCsrfHeader()
        boolean bIpad = false;
        boolean bIphone = false;
        boolean bAndroid = false;
        boolean bJakarta = false;
        String sRemote = "";
        boolean bAuth = false;
        String sAuthUUID = "";
        boolean bUserAuthenticated = false;





        String sBoxUser = "";
        String sKeyPassword = "";
        String sIV = "";
        String sEncData = "";

        String uuid = null;
        String cluster = "";
        boolean aesEncryptSession = false;
        int aesSizeSession = 0;

        String sGetFileExt = "";
        String sFileExt = "";
        String sGetFileName = "";
        String sChunkMD5 = "";
        bRedirectBulker = false;

        //Agregados para no usar redirectbolker porque usa variables globales que pueden ser modificadas
        //al atender otra solicitud.
        boolean b2Redirect = false;
        String s2RedirectURL="";

        WebFuncs wf = new utils.WebFuncs("");

        String sNamer = "";

        long filechunk_offset = 0;
        long filechunk_size = 0;

        //p("--handleclient()----------------------");

        InputStream is = new BufferedInputStream(s.getInputStream());
        PrintStream ps = new PrintStream(s.getOutputStream());
        /* we will only block in read for this many milliseconds
         * before we fail with java.io.InterruptedIOException,
         * at which point we will abandon the connection.
         */

        //p("entered loop1");
        s.setSoTimeout(WebServer.timeout);
        p("[handleclient()] before tcpnodelay");
        //s.setTcpNoDelay(true);
        p("[handleclient()] after tcpnodelay");
        // Zero-out loop removed: `buf = new byte[BUF_SIZE]` a few lines up
        // guarantees fresh zero-filled memory per JLS §10.3. The hand-rolled
        // loop was iterating 1,048,576 times on every request — under 30-way
        // concurrent load that single wasteful loop was consuming ~2s wall time
        // due to cache/GC contention across workers.
        try {
            /* We only support HTTP GET/HEAD, and don't
             * support any fancy HTTP options,
             * so we're only interested really in
             * the first line.
             */

            int nread = 0, r = 0;
            int offset = 0;
            int nBytes = 0;

            boolean keepread = true;

            // Previously polled is.available() with Thread.sleep(1000) × 10.
            // That added up to 10s of latency per request under concurrent load
            // because available() returns 0 when the kernel hasn't finished
            // delivering the request to the BufferedInputStream yet.
            // is.read() below blocks on data arrival with proper TCP semantics
            // (bounded by the socket SO_TIMEOUT set a few lines above), so the
            // poll loop was pure latency with no benefit.

            ByteArrayOutputStream out=new ByteArrayOutputStream();
            while (keepread) {
                try {

                    nBytes = is.read(buf,0,BUF_SIZE);
                    //p("bytes read = " + nBytes);
                    if (nBytes < 0){
                        keepread = false;
                    }else{
                        out.write(buf,0 , nBytes);
                    }

                    if (keepread) {
                        nread += nBytes;

                        //p("new offset = " + nread);
                        if (buf[0] == (byte)'G' &&
                                buf[1] == (byte)'E' &&
                                buf[2] == (byte)'T' &&
                                buf[3] == (byte)' ') {
                            keepread = false;
                        }
                    }

                } catch (Exception e) {
                    // Instrumentation (2026-04-19): route read-loop exceptions
                    // to rtserver.log so silent empty-body-200 responses leave
                    // a forensic trail. Previously pw() only wrote to stderr.
                    // SocketTimeoutException here typically means the client's
                    // HTTP request bytes didn't arrive within SO_TIMEOUT (the
                    // `timeout` property in www-server.properties).
                    log("READ-TIMEOUT: nread=" + nread + " bufLen=" + buf.length
                            + " err=" + e.getClass().getSimpleName()
                            + ": " + e.getMessage(), 0);
                    pw("exception.1*");
                    e.printStackTrace();
                    pw(e.getMessage());
                    keepread = false;
                    pw("sizeof buf[] #2" + buf.length);
                }
            }

            buf= out.toByteArray();
            out.close();

            if (nread < 0) {
                p("nread = " + nread + " . Setting to 0.");
                nread = 0;
            }

            char[] data = new char[nread];

            //System.out.print("buffer: '");
            for (int i=0;i<nread;i++) {
                //System.out.print((char)buf[i]);
                data[i] = (char)buf[i];
            }
            String text = String.valueOf(data);

            //p("buffer = " + text);
            boolean bFull = true;

            String delim = "\r\n";
            String sFileRange = "";
            int nFileStart = 0;
            int nFileEnd = 0;
            StringTokenizer st2 = new StringTokenizer(text, delim);
            while (st2.hasMoreTokens()) {
                String text2 = st2.nextToken();
                //p("token: '" + text2 + "'");
                if (text2.contains("Range:")) {
                    int npos = text2.indexOf("bytes=");
                    String text3 = text2.substring(npos+6,text2.length());
                    p("Partial range detected: '" + text3 + "'");
                    sFileRange = text3;
                    delim = "-";
                    StringTokenizer st3 = new StringTokenizer(text3, delim);
                    if (st3.countTokens() > 1) {
                        bFull = false;
                        nFileStart = Integer.parseInt(st3.nextToken());
                        p("start: '" + nFileStart + "'");
                        nFileEnd = Integer.parseInt(st3.nextToken());
                        p("nFileEnd: '" + nFileEnd + "'");
                    } else {
                        p("Full Range detected: '" + text3 + "'");
                    }

                }

                if (text2.regionMatches(true, 0, "X-Alt-Request:", 0, 14) && text2.substring(14).trim().equals("1")) {
                    bAltRequestHeader = true;
                }
                noteCsrfHeader(csrfH, text2);   // #3734

                if (text2.contains("User-Agent:")) {
                    //p("agent: '" + text2 + "'");
                    bWindows = false;
                    bLinux=false;
                    if(text2.contains("Linux")){
                        bLinux=true;
                    }
                    else if (!text2.contains("Macintosh") ) {
                        bWindows = true;
                    }
                    p(text2);
                    if(text2.contains("iPhone") || text2.contains("iPad") || text2.contains("Android") || text2.contains("Jakarta")){
                        bMobile = true;
                        if (text2.contains("iPad")) bIpad = true;
                        if (text2.contains("iPhone") && !bIpad) bIphone = true;
                        if (text2.contains("Android")) bAndroid = true;
                        if (text2.contains("Jakarta")) bJakarta = true;
                    }

                }

                if (text2.contains("Cookie:") && text2.contains("uuid")) {
                    p("Cookie values = '" + text2 + "'");
                    String delim3 = " ;";
                    StringTokenizer s3 = new StringTokenizer(text2, delim3);
                    while (s3.hasMoreTokens()) {
                        String s3b = s3.nextToken();
                        //p("cookie = " + s3b);
                        if (s3b.startsWith("uuid=")) {
                            sAuthUUID = s3b.substring(5, s3b.length());
                            //p("Auth UUID = " + sAuthUUID);
                            if (isUUIDValid(sAuthUUID)) {
                                bUserAuthenticated = true;
                            } else {
                                //bUserAuthenticated = true;
                                pw("WARNING: Invalid UUID detected.");
                            }
                        }
                    }

                }


            }



            /* are we doing a GET or just a HEAD */
            boolean doingGet = false;
            boolean doingPost = false;
            /* beginning of file name */
            int index = 0;
            if (buf.length > 0) {
                if (buf[0] == (byte)'G' &&
                        buf[1] == (byte)'E' &&
                        buf[2] == (byte)'T' &&
                        buf[3] == (byte)' ') {
                    doingGet = true;
                    index = 4;
                } else if (buf[0] == (byte)'H' &&
                        buf[1] == (byte)'E' &&
                        buf[2] == (byte)'A' &&
                        buf[3] == (byte)'D' &&
                        buf[4] == (byte)' ') {
                    doingGet = false;
                    index = 5;
                } else if (buf[0] == (byte)'P' &&
                        buf[1] == (byte)'O' &&
                        buf[2] == (byte)'S' &&
                        buf[3] == (byte)'T' &&
                        buf[4] == (byte)' ') {
                    doingPost = true;
                    index = 5;
                } else {
                    /* we don't support this method */
                    ps.print("HTTP/1.0 " + HTTP_BAD_METHOD +
                            " unsupported method type: ");
                    ps.write(buf, 0, 5);
                    ps.write(EOL);
                    ps.flush();
                    s.close();
                    return;
                }
            }


            //p("getpost = " + doingPost);
            //p("getget = " + doingGet);

            int i = 0;
            /* find the file name, from:
             * GET /foo/bar.html HTTP/1.0
             * extract "/foo/bar.html"
             */
            for (i = index; i < nread; i++) {
                if (buf[i] == (byte)' ') {
                    break;
                }
            }
            String fname = (new String(buf, 0, index,
                    i-index)).replace('/', File.separatorChar);



            if (fname.startsWith(File.separator)) {
                fname = fname.substring(1);
            }
            // #3730: compute the targeted endpoint once, from the path only. Every handler below
            // matches on epName.equals(...) rather than fname.contains(...).
            final String epName = endpointOf(fname);
            // #3740/#3743: client IP + session for the security log; an auto-blocked IP is refused here,
            // before any parsing, auth or dispatch.
            secBegin(s.getInetAddress().getHostAddress(), text, fname, sAuthUUID, bUserAuthenticated);
            if (utils.SecurityStore.isBlocked(secIp)) { rejectBlocked(ps); return; }


            //File targ = new File(WebServer.root, fname);
            boolean vaultMode = false;
            boolean genFile = false;

            File targ= null;
            if (doingGet) {
                //p("doingGet = true");
                p("incoming: '" + fname + "'");

                //String sFoo = "";
                //String sHash = "";
                boolean bProcess = false;


                if (epName.equals("fileexist.fn")||fname.contains("cass") && !fname.contains("cassvault")) {

                    if (!fname.contains(".") && !fname.contains("backup") && !fname.contains("uiv5" + File.separator + "dist")) {
                        String fname2 = fname.substring(5,fname.length());
                        p("fname2: '" + fname2 + "'");
                        byte[] s2 = Base64.decode(fname2.toCharArray());
                        sPathDec = new String(s2);
                        p("req_decrypted: '" + sPathDec + "'");

                        // Security: validate decoded path is within allowed directories
                        if (!isPathWithinAllowedDirs(sPathDec)) {
                            log("SECURITY: Base64 path traversal blocked: " + sPathDec + " from " + s.getInetAddress().getHostAddress(), 0);
                            sec("path_traversal", secPath, 403);
                            sPathDec = ""; // Clear path so file won't be found/served
                        }
                    } else {
                        fname = root + File.separator + fname;
                        int nPos = fname.indexOf("?");
                        //                    int nPos2 = fname.indexOf("&");
                        //                    if (nPos2 < 0) {
                        //                        nPos2 = fname.length();
                        //                    }
                        sPathDec = fname;
                        if (nPos > 0) {
                            sPathDec = fname.substring(0, nPos);
                            //                        sFoo = fname.substring(nPos+5,nPos2);
                            //                        p("sfoo = '" + sFoo + "'");
                            //                        p("len = '" + fname.length() + "'");
                            //                        if (nPos2 < fname.length()) {
                            //                            sHash = fname.substring(nPos2 + 6, fname.length());
                            //                            p("hash = '" + sHash + "'");
                            //                        }
                        }



                        if (epName.equals("login.fn") ||
                                epName.equals("query.fn") ||
                                epName.equals("getfile.fn") ||
                                epName.equals("applytags.fn") ||
                                epName.equals("suggest.fn") ||
                                epName.equals("echoClient5.htm") ||
                                epName.equals("viewimg2.htm") ||
                                epName.equals("sendimg2.htm") ||
                                epName.equals("welcome.htm") ||
                                epName.equals("about.htm") ||
                                epName.equals("shares.htm") ||
                                epName.equals("eula.htm") ||
                                epName.equals("bulker.php") ||
                                epName.equals("setup.htm")) {
                            String sName = fname;
                            if (fname.contains("?")) sName = fname.substring(0,fname.indexOf("?"));
                            String sType = "";
                            if (bAWSHosted) {
                                sType = "aws";
                                if (bMobile) {
                                    sType = "aws_mobile";
                                    if (bIpad) sType = "aws_ipad";
                                    if (bIphone) sType = "aws_iphone";
                                    if (bAndroid) sType = "aws_android";
                                    if (bJakarta) sType = "aws_jakarta";
                                }
                            } else {
                                if (bWindows) {
                                    sType = "win";
                                } else {
                                    if (bLinux) {
                                        sType = "linux";
                                    } else {
                                        sType = "mac";
                                    }
                                }
                                if (bMobile) sType = "mobile";
                                if (bIpad) sType = "ipad";
                                if (bIphone) sType = "iphone";
                                if (bAndroid) sType = "android";
                                if (bJakarta) sType = "jakarta";
                            }

                            String sNameSep = "/";
                            if (sName.contains("\\")) sNameSep = "\\";

                            if (bAnalyticsGA) {
                                String sNameGA = sName.substring(sName.lastIndexOf(sNameSep)+1, sName.length());
                                if (gaUUID == null) gaUUID = UUID.randomUUID();
                                int res = StatHat.ezPostCount_GA("1", sAnalyticsKeyGA, gaUUID.toString(), "event", sType, "page", sNameGA, "1", "Alterante");
                            }
                            if (bAnalyticsSH) {
                                String sNameSH = sType + "_" + sName.substring(sName.lastIndexOf(sNameSep)+1, sName.length());
                                StatHat.ezPostCount(sAnalyticsKeySH, sNameSH, 1.0);
                            }
                        }

                        if (epName.endsWith(".php") || // #3730: path-based, the query string cannot route
                                epName.endsWith(".fn") ||
                                epName.equals("nodestats.htm") ||
                                epName.equals("shares.htm") ||
                                epName.equals("echoClient5.htm") ||
                                epName.equals("getconfig.htm") ||
                                epName.equals("setconfig.htm") ||
                                epName.equals("auth.htm") ||
                                epName.equals("setup.htm") ||
                                epName.equals("about.htm") ||
                                epName.equals("welcome.htm")||
                                epName.equals("viewimg2.htm") ||
                                epName.equals("sendimg2.htm") ||
                                epName.equals("fileexist.fn")||
                                epName.equals("initscan.fn")||
                                epName.equals("startscan.fn")||
                                epName.equals("getfolders.fn")||
                                epName.equals("gettranslate_json.fn")||
                                epName.equals("gettranscribestatus.fn")||
                                epName.equals("integritycheck.fn")||
                                epName.equals("getfolders-json.fn")||
                                epName.equals("getfolders_json.fn")||
                                epName.equals("getscannews.fn")||
                                epName.equals("getscannewsack.fn")||
                                epName.equals("getscanmode.fn") ||
                                epName.equals("query.fn") ||
                                epName.equals("openfile.htm") ||
                                epName.equals("sendfile.htm")||
                                epName.equals("openfolder.htm")||
                                epName.equals("openfolder.fn")||
                                fname.contains("navbar2")||
                                epName.equals("eula.htm")||
                                epName.equals("getvideo.m3u8")||
                                epName.equals("getts.fn")||
                                epName.equals("nodeinfo.fn")||
                                epName.equals("invitation_webapp.fn")||
                                epName.equals("index.htm")){
                            genFile = true;
                        }
                    }
                } else {
                    if (fname.contains("cassvault")) {
                        p("*** VAULT MODE **** file rquested: '" + fname + "'");

                        String delimiters = "\\/";
                        StringTokenizer st = new StringTokenizer(fname.trim(), delimiters, true);
                        String w = "";
                        while (st.hasMoreTokens()) {
                            w = st.nextToken();
                        }
                        sPathDec = w;
                        p("*** VAULT MODE **** trimmed filename: '" + w + "'");

                        vaultMode = true;
                    } else {
                        p("fname = '" + fname + "'");
                        String fname2 = fname.substring(0,fname.indexOf(".")>0?fname.indexOf("."):0);
                        p("fname2 = '" + fname2 + "'");
                        if (fname.equals("favicon.ico")) {
                            sPathDec = root + File.separator + "cass" + File.separator + fname;
                        } else {
                            fname2 = fname2.replace("\\","/");
                            String fname3 = URLDecoder.decode(fname2, "UTF-8");
                            p("fname3 = '" + fname3 + "'");
                            byte[] s2 = Base64.decode(fname3.toCharArray());
                            String sPathDec_test = new String(s2);
                            p("block decode: " + sPathDec_test);
                            // SECURITY (#3128): this legacy direct-serve branch previously gated on
                            // CheckPathValid (a substring match that `../` escapes) + CheckIPValid
                            // (peer IP). Behind the Cloudflare tunnel the peer is always loopback, so
                            // the IP check trusted the whole internet and the substring check allowed
                            // traversal — an unauthenticated arbitrary file read. Require an
                            // authenticated session AND canonical-path containment, matching the
                            // /cass/<base64> branch's isPathWithinAllowedDirs guard.
                            // #3728: also enforce the folder ACL and refuse public-link tokens.
                            if (b64ServeAllowed(sPathDec_test, sAuthUUID, bUserAuthenticated)) {
                                sPathDec = sPathDec_test;
                            } else {
                                pw("[b64-serve] SECURITY: direct file serve refused (no full session, outside allowed dirs, or folder ACL) path="
                                    + sPathDec_test);
                                sPathDec = "invalid1";
                                sec(secAuthed ? "acl_denied" : "get_refused", secPath, 403);
                            }
                        }
                        p("req_decrypted: '" + sPathDec + "'");
                    }
                }

                //p("Process tokens.");

                //p("fname = " + fname + "'");
                String delimiters = "?&";
                StringTokenizer st = new StringTokenizer(fname.trim(), delimiters, true);
                Integer nTokens = st.countTokens();
                String sFoo2 = "";
                String sHash2 = "";
                String sPort = "";
                String sIPAddress = "";
                String sBackup = "";
                String sFree = "";
                String sUUID = "";
                String sView = "";
                String sFileType = "";
                String sNumObj = "50"; //default to 50 objects
                String sNumCol = "1"; //default to 1 row
                String sPassword = "";
                String sPID = "0";
                String sDaysBack = "";
                String sDateStart = "";
                String sMailFromURL = "";
                String sMailFromPasswordURL = "";
                String sMailTo = "";
                String sMailMessage = "";
                String sMailSubject = "";
                String sMailFile = "";
                String sMD5 = "";
                String sTS = "";
                String sBatchID = "";
                String sScreenSize = "1000";
                String sPage = "0";
                String previousDate = "";

                //String sBoxUser = "";
                String sBoxPassword = "";

                String cSetupPage = "";
                String sSetupPage = "";

                String sLastSeq = "";
                String sLastBatch = "";
                String sSync = "";
                //String sNamer = "";
                String sFileName = "";
                String sFile = "";
                String sISecret = "";   // #3068/#3126: per-install secret for internal self-calls
                String sFolder="";
                String sFolderSel="";
                String sTargetUuid="";
                String sIntegrityCheck="";   // integritycheck.fn: which check (paths|coverage|downloadbtn|streaming)
                String sIntegrityAction="";  // integritycheck.fn: start|status|result
                String sIntegrityJob="";     // integritycheck.fn: job id (for status/result)
                String sFileTypesPayload=""; // setfiletypes-json.fn: URL-encoded JSON {selected, add, remove, version}
                String sFileTypesRawToken="";
                String sBlacklist="";
                String sPermissions="";

                String shareType = "";
                String shareKey = "";
                String shareUsers = "";
                boolean shareHtml = false;
                String shareOpenmodal = "false";
                boolean debug = false;

                String clientNettyPort = "";
                String sMachine = "";

                String sSortOrder = "";

                sBackupMode1 = "no";
                sBackupMode2 = "no";
                sBackupMode3 = "no";
                sBackupMode4 = "no";

                sSyncMode1 = "no";
                sSyncMode2 = "no";
                sSyncMode3 = "no";
                sSyncMode4 = "no";

                sMailAllowMail = "no";
                sMailSendMail = "no";
                sMailScanMail = "no";
                sMailNotify = "no";

                String analytics = "";
                String code = "";
                String drive_amazon = "";

                boolean bLegacyUI = false;

                //p("----begin URL tokens ----");
                while (st.hasMoreTokens()) {
                    //nTokens = nTokens + 1;

                    String w = st.nextToken();
                    //p("token: " + w);
                    if (w.startsWith("foo=")) {
                        String sFoo2tmp = w.substring(4,w.length());
                        p("foo: " + sFoo2tmp);
                        sFoo2 = sFoo2tmp;
                        sFoo2 = sFoo2.replace("%F1", "ñ"); //0241
                        sFoo2 = sFoo2.replace("%E1", "á"); //0225
                        sFoo2 = sFoo2.replace("%E9", "é"); //0233
                        sFoo2 = sFoo2.replace("%ED", "í"); //0237
                        sFoo2 = sFoo2.replace("%F3", "ó"); //0243
                        sFoo2 = sFoo2.replace("%FA", "ú"); //0250

                        sFoo2 = sFoo2.replace("%D1", "Ñ"); //0209
                        sFoo2 = sFoo2.replace("%C1", "Á"); //0193
                        sFoo2 = sFoo2.replace("%C9", "É"); //0201
                        sFoo2 = sFoo2.replace("%CD", "Í"); //0205
                        sFoo2 = sFoo2.replace("%D3", "Ó"); //0211
                        sFoo2 = sFoo2.replace("%AA", "Ú"); //0218
                        p("foo2: " + sFoo2);
                    }
                    if (w.startsWith("hash=")) {
                        sHash2 = w.substring(5,w.length());
                        p("hash: " + sHash2);
                    }
                    if (w.startsWith("uuid=")) {
                        sUUID = w.substring(5,w.length());
                        p("uuid: " + sUUID);
                        // Use query param UUID if no cookie auth or cookie auth failed
                        if(!bUserAuthenticated && sUUID.length() > 0){
                            sAuthUUID=sUUID;
                            if (isUUIDValid(sAuthUUID)) {
                                bUserAuthenticated = true;
                            }
                        } else if(sAuthUUID==null || sAuthUUID.trim().length()==0){
                            sAuthUUID=sUUID;
                        }
                    }
                    if (w.startsWith("port=")) {
                        sPort = w.substring(5,w.length());
                        p("port: " + sPort);
                    }
                    if (w.startsWith("ipaddress=")) {
                        sIPAddress = w.substring(10,w.length());
                        p("ipaddress: " + sIPAddress);
                    }
                    if (w.startsWith("backup=")) {
                        sBackup = w.substring(7,w.length());
                        //p("backup: " + sBackup);
                    }
                    if (w.startsWith("free=")) {
                        sFree = w.substring(5,w.length());
                        p("free: " + sFree);
                    }
                    if (w.startsWith("view=")) {
                        sView = w.substring(5,w.length());
                        p("view: " + sView);
                    }
                    if (w.startsWith("numobj=")) {
                        sNumObj = w.substring(7,w.length());
                        p("numobj: " + sNumObj);
                    }
                    if (w.startsWith("ftype=")) {
                        sFileType = w.substring(6,w.length());
                        p("ftype: " + sFileType);
                    }
                    if (w.startsWith("screenSize=")) {
                        sScreenSize = w.substring(11,w.length());
                        p("screenSize: " + sScreenSize);
                    }
                    if (w.startsWith("page=")) {
                        sPage = w.substring(5,w.length());
                        p("sPage: " + sPage);
                    }
                    if (w.startsWith("previousDate=")) {
                        previousDate = w.substring(13,w.length());
                        p("previousDate: " + previousDate);
                    }
                    if (w.startsWith("numcol=")) {
                        sNumCol = w.substring(7,w.length());
                        p("sNumCol: " + sFileType);
                    }
                    if (w.startsWith("pw=")) {
                        sPassword = w.substring(3,w.length());
                        p("pw: " + sPassword);
                    }
                    if (w.startsWith("pid=")) {
                        sPID = w.substring(4,w.length());
                        p("pid: " + sPID);
                    }
                    if (w.startsWith("rem=")) {
                        sRemote = w.substring(4,w.length());
                        p("rem: " + sRemote);
                    }
                    if (w.startsWith("days=")) {
                        sDaysBack = w.substring(5,w.length());
                        p("days: " + sDaysBack);
                    }
                    if (w.startsWith("date=")) {
                        //if the postback is from the sidebar (it contains submit), the start date should be reset
                        if (!fname.contains("submit")) {
                            sDateStart = w.substring(5,w.length());
                        }
                        p("date: " + sDateStart);
                    }
                    if (w.startsWith("sendtoemails=")) {
                        sMailTo = w.substring(13,w.length());
                        p("mailto: " + sMailTo);
                    }
                    if (w.startsWith("mailfrom=")) {
                        sMailFromURL = w.substring(9,w.length());
                        p("mailfrom: " + sMailFrom);
                    }
                    if (w.startsWith("mailpass=")) {
                        sMailFromPasswordURL = w.substring(9,w.length());
                        p("mailpass: " + sMailFromPassword);
                    }
                    if (w.startsWith("msubject=")) {
                        sMailSubject = w.substring(9,w.length());
                        p("msubject: " + sMailSubject);
                    }
                    if (w.startsWith("mmsg=")) {
                        sMailMessage = w.substring(5,w.length());
                        p("mmsg: " + sMailMessage);
                    }
                    if (w.startsWith("mfile=")) {
                        sMailFile = w.substring(6,w.length());
                        p("mfile: " + sMailFile);
                    }

                    if (w.startsWith("encdata=")) {
                        sEncData = w.substring(8,w.length());
                        p("encdata: " + sEncData);
                        //sEncData = URLDecoder.decode(sEncData,"UTF-8");
                        sEncData = sEncData.replace("%21", "!");
                        sEncData = sEncData.replace("%23", "#");
                        sEncData = sEncData.replace("%24", "$");
                        sEncData = sEncData.replace("%26", "&");
                        sEncData = sEncData.replace("%27", "'");
                        sEncData = sEncData.replace("%28", "(");
                        sEncData = sEncData.replace("%29", ")");
                        sEncData = sEncData.replace("%2A", "*");
                        sEncData = sEncData.replace("%2B", "+");
                        sEncData = sEncData.replace("%2C", ",");
                        sEncData = sEncData.replace("%2F", "/");
                        sEncData = sEncData.replace("%3A", ":");
                        sEncData = sEncData.replace("%3B", ";");
                        sEncData = sEncData.replace("%3D", "=");
                        sEncData = sEncData.replace("%3F", "?");
                        sEncData = sEncData.replace("%40", "@");
                        sEncData = sEncData.replace("%5B", "[");
                        sEncData = sEncData.replace("%5D", "]");
                        p("encdata(decoded): " + sEncData);
                        p("length encdata: " + sEncData.length());
                    }
                    if (w.startsWith("boxuser=")) {
                        sBoxUser = w.substring(8,w.length());
                        p("boxuser: " + sBoxUser);
                        sBoxUser = URLDecoder.decode(sBoxUser,"UTF-8");
                    }
                    if (w.startsWith("sFileExt=")) {
                        sFileExt = w.substring(9,w.length());
                        p("sExt: " + sFileExt);
                        sFileExt = URLDecoder.decode(sFileExt,"UTF-8");
                    }

                    if (w.startsWith("boxpass=")) {
                        sBoxPassword = w.substring(8,w.length());
                        p("boxpass: " + sBoxPassword);
                        sBoxPassword = URLDecoder.decode(sBoxPassword,"UTF-8");
                    }

                    if (w.startsWith("passwordkey=")) {
                        sKeyPassword = w.substring(12,w.length());
                        p("sKeyPassword: " + sKeyPassword);
                        sKeyPassword = URLDecoder.decode(sKeyPassword,"UTF-8");
                    }

                    if (w.startsWith("iv=")) {
                        sIV = w.substring(3,w.length());
                        p("sIV: " + sIV);
                        sIV = URLDecoder.decode(sIV,"UTF-8");
                    }

                    if (w.startsWith("mfile=")) {
                        sMailFile = w.substring(6,w.length());
                        p("mfile: " + sMailFile);
                    }

                    if (w.startsWith("spage=")) {
                        sSetupPage = w.substring(6,w.length());
                        p("spage: " + sSetupPage);

                    }
                    if (w.startsWith("cpage=")) {
                        cSetupPage = w.substring(6,w.length());
                        p("spage: " + cSetupPage);

                    }
                    if (w.startsWith("sync=")) {
                        sSync = w.substring(5,w.length());
                        p("sync: " + sSync);
                    }
                    if (w.startsWith("lastbat=")) {
                        sLastBatch = w.substring(8,w.length());
                        p("lastbat: " + sLastBatch);
                    }
                    if (w.startsWith("lastseq=")) {
                        sLastSeq = w.substring(8,w.length());
                        p("lastseq: " + sLastSeq);
                    }

                    if (w.startsWith("mode1=")) {
                        sMode = w.substring(6,w.length());
                        p("mode: " + sMode);
                    }

                    if (w.startsWith("ftpayload=")) {
                        sFileTypesRawToken = w;
                        sFileTypesPayload = URLDecoder.decode(w.substring(10), "UTF-8");
                    }
                    if (w.startsWith("sFolder=")) {
                        String sTmp = w.substring(8,w.length());
                        sFolder = URLDecoder.decode(sTmp, "UTF-8");
                        p("sFolder: " + sFolder);
                    }
                    if (w.startsWith("bFolderSel=")) {
                        String sTmp = w.substring(11,w.length());
                        sFolderSel = URLDecoder.decode(sTmp, "UTF-8");
                        p("sFolderSel: " + sFolderSel);
                    }
                    if (w.startsWith("targetUuid=")) {
                        String sTmp = w.substring(11,w.length());
                        sTargetUuid = URLDecoder.decode(sTmp, "UTF-8");
                        p("targetUuid: " + sTargetUuid);
                    }
                    if (w.startsWith("check=")) {
                        sIntegrityCheck = URLDecoder.decode(w.substring(6,w.length()), "UTF-8");
                        p("integrity check: " + sIntegrityCheck);
                    }
                    if (w.startsWith("action=")) {
                        sIntegrityAction = URLDecoder.decode(w.substring(7,w.length()), "UTF-8");
                        p("integrity action: " + sIntegrityAction);
                    }
                    if (w.startsWith("jobid=")) {
                        sIntegrityJob = URLDecoder.decode(w.substring(6,w.length()), "UTF-8");
                        p("integrity jobid: " + sIntegrityJob);
                    }

                    if (w.startsWith("blacklist=")) {
                        String sTmp = w.substring(10,w.length());
                        sBlacklist = URLDecoder.decode(sTmp, "UTF-8");
                        p("sBlacklist: " + sBlacklist);
                    }

                    if (w.startsWith("permissions=")) {
                        String sTmp = w.substring(12,w.length());
                        sPermissions = URLDecoder.decode(sTmp, "UTF-8");
                        p("sPermissions: " + sPermissions);
                    }

                    if (w.startsWith("scan1=")) {
                        String sTmp = w.substring(6,w.length());
                        sScanDirectory11 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scan1: " + sScanDirectory11);
                    }



                    if (w.startsWith("scan2=")) {
                        String sTmp = w.substring(6,w.length());
                        sScanDirectory21 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scan1: " + sScanDirectory21);

                    }

                    if (w.startsWith("scan3=")) {
                        String sTmp = w.substring(6,w.length());
                        sScanDirectory31 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scan3: " + sScanDirectory31);

                    }


                    if (w.startsWith("scan4=")) {
                        String sTmp = w.substring(6,w.length());
                        sScanDirectory41 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scan4: " + sScanDirectory41);

                    }


                    if (w.startsWith("backuppath1=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupDirectory = URLDecoder.decode(sTmp, "UTF-8");

                        p("backuppath1: " + sBackupDirectory);
                    }

                    if (w.startsWith("backuppath2=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupDirectory2 = URLDecoder.decode(sTmp, "UTF-8");

                        p("backuppath2: " + sBackupDirectory2);
                    }

                    if (w.startsWith("backuppath3=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupDirectory3 = URLDecoder.decode(sTmp, "UTF-8");

                        p("backuppath3: " + sBackupDirectory3);
                    }

                    if (w.startsWith("backuppath4=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupDirectory4 = URLDecoder.decode(sTmp, "UTF-8");

                        p("backuppath4: " + sBackupDirectory4);
                    }

                    //
                    if (w.startsWith("sncpath1=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncDirectory1 = URLDecoder.decode(sTmp, "UTF-8");

                        p("sncpath1: " + sSyncDirectory1);
                    }

                    if (w.startsWith("sncpath2=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncDirectory2 = URLDecoder.decode(sTmp, "UTF-8");

                        p("sncpath2: " + sSyncDirectory2);
                    }

                    if (w.startsWith("sncpath3=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncDirectory3 = URLDecoder.decode(sTmp, "UTF-8");

                        p("sncpath3: " + sSyncDirectory3);
                    }

                    if (w.startsWith("sncpath4=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncDirectory4 = URLDecoder.decode(sTmp, "UTF-8");

                        p("sncpath4: " + sSyncDirectory4);
                    }

                    //


                    if (w.startsWith("backupnode1=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupMode1 = URLDecoder.decode(sTmp, "UTF-8");
                        p("backupnode1: " + sBackupMode1);
                    }

                    if (w.startsWith("backupnode2=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupMode2 = URLDecoder.decode(sTmp, "UTF-8");
                        p("backupnode2: " + sBackupMode2);
                    }

                    if (w.startsWith("backupnode3=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupMode3 = URLDecoder.decode(sTmp, "UTF-8");
                        p("backupmode3: " + sBackupMode3);
                    }

                    if (w.startsWith("backupnode4=")) {
                        String sTmp = w.substring(12,w.length());
                        sBackupMode4 = URLDecoder.decode(sTmp, "UTF-8");
                        p("backupmode4: " + sBackupMode4);
                    }

                    if (w.startsWith("sncnode1=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncMode1 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncnode1: " + sSyncMode1);
                    }

                    if (w.startsWith("sncnode2=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncMode2 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncnode2: " + sSyncMode2);
                    }

                    if (w.startsWith("sncnode3=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncMode3 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncnode3: " + sSyncMode3);
                    }

                    if (w.startsWith("sncnode4=")) {
                        String sTmp = w.substring(9,w.length());
                        sSyncMode4 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncnode4: " + sSyncMode4);
                    }

                    if (w.startsWith("scannode1=")) {
                        String sTmp = w.substring(10,w.length());
                        sScanMode = URLDecoder.decode(sTmp, "UTF-8");
                        p("scannode1: " + sScanMode);
                    }

                    if (w.startsWith("scannode2=")) {
                        String sTmp = w.substring(10,w.length());
                        sScanMode2 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scannode2: " + sScanMode2);
                    }

                    if (w.startsWith("scannode3=")) {
                        String sTmp = w.substring(10,w.length());
                        sScanMode3 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scannode3: " + sScanMode3);
                    }

                    if (w.startsWith("scannode4=")) {
                        String sTmp = w.substring(10,w.length());
                        sScanMode4 = URLDecoder.decode(sTmp, "UTF-8");
                        p("scannode4: " + sScanMode4);
                    }



                    if (w.startsWith("smtphost=")) {
                        String sTmp = w.substring(9,w.length());
                        sMailHost = URLDecoder.decode(sTmp, "UTF-8");
                        p("smtphost: " + sMailHost);
                    }

                    if (w.startsWith("smtpprt=")) {
                        String sTmp = w.substring(8,w.length());
                        sMailPort = URLDecoder.decode(sTmp, "UTF-8");
                        p("smtpport: " + sMailPort);
                    }

                    if (w.startsWith("pop3user=")) {
                        String sTmp = w.substring(9,w.length());
                        sMailFrom = URLDecoder.decode(sTmp, "UTF-8");
                        p("pop3user: " + sMailFrom);
                    }

                    if (w.startsWith("pop3pass=")) {
                        String sTmp = w.substring(9,w.length());
                        if(!sTmp.isEmpty()){
                            sMailFromPassword = URLDecoder.decode(sTmp, "UTF-8");
                            p("pop3pass: " + sMailFromPassword);
                        }
                    }

                    if (w.startsWith("pop3host=")) {
                        String sTmp = w.substring(9,w.length());
                        sMailHostPOP = URLDecoder.decode(sTmp, "UTF-8");
                        p("pop3host: " + sMailHostPOP);
                    }

                    if (w.startsWith("pop3prt=")) {
                        String sTmp = w.substring(8,w.length());
                        sMailPortPOP = URLDecoder.decode(sTmp, "UTF-8");
                        p("pop3port: " + sMailPortPOP);
                    }

                    if (w.startsWith("allowmail=")) {
                        String sTmp = w.substring(10,w.length());
                        sMailAllowMail = URLDecoder.decode(sTmp, "UTF-8");
                        p("allowmail: " + sMailAllowMail);
                    }
                    if (w.startsWith("sendmail=")) {
                        String sTmp = w.substring(9,w.length());
                        sMailSendMail = URLDecoder.decode(sTmp, "UTF-8");
                        p("sendmail: " + sMailSendMail);
                    }
                    if (w.startsWith("scanmail=")) {
                        String sTmp = w.substring(9,w.length());
                        sMailScanMail = URLDecoder.decode(sTmp, "UTF-8");
                        p("scanmail: " + sMailScanMail);
                    }
                    if (w.startsWith("notifymail=")) {
                        String sTmp = w.substring(11,w.length());
                        sMailNotify = URLDecoder.decode(sTmp, "UTF-8");
                        p("notifymail: " + sMailNotify);
                    }
                    if (w.startsWith("sNamer=")) {
                        String sTmp = w.substring(7,w.length());
                        sNamer = URLDecoder.decode(sTmp, "UTF-8");
                        p("sNamer: " + sNamer);
                    }
                    if (w.startsWith("sFileName=")) {
                        String sTmp = w.substring(10,w.length());
                        try {
                            sFileName = URLDecoder.decode(sTmp, "UTF-8");
                        } catch (Exception e) {
                            e.printStackTrace();
                            sFileName = sTmp;
                        }
                        p("sFileName: " + sFileName);
                    }

                    if (w.startsWith("sfileexist=")) {
                        String sTmp = w.substring(11,w.length());
                        sFile = URLDecoder.decode(sTmp, "UTF-8");
                        p("sFile: " + sFile);
                    }

                    if (w.startsWith("isecret=")) {
                        sISecret = w.substring(8,w.length());
                    }

                    if (w.startsWith("rfactor=")) {
                        String sTmp = w.substring(8,w.length());
                        sRepFactor = URLDecoder.decode(sTmp, "UTF-8");
                        p("rfactor: " + sRepFactor);
                    }

                    if (w.startsWith("isprev=")) {
                        String sTmp = w.substring(7,w.length());
                        bIsPrevious = Boolean.parseBoolean(sTmp);
                        p("isprev: " + bIsPrevious);
                    } else {
                        bIsPrevious = false;
                    }

                    if (w.startsWith("expresssetup=")) {
                        String sTmp = w.substring(13,w.length());
                        bIsExpressSetup = Boolean.parseBoolean(sTmp);
                        p("expresssetup: " + bIsExpressSetup);
                    } else {
                        bIsExpressSetup = false;
                    }

                    if (w.startsWith("qaccounts=")) {
                        String sTmp = w.substring(10,w.length());
                        qAccounts = URLDecoder.decode(sTmp, "UTF-8");
                        p("qAccounts: " + qAccounts);
                    }

                    if (w.startsWith("sdaccounts=")) {
                        String sTmp = w.substring(11,w.length());
                        sendAccounts = URLDecoder.decode(sTmp, "UTF-8");
                        p("sendAccounts: " + sendAccounts);
                    }
                    if (w.startsWith("mailgroups=")) {
                        String sTmp = w.substring(11,w.length());
                        mailGroups = URLDecoder.decode(sTmp, "UTF-8");
                        p("mailGroups: " + mailGroups);
                    }
                    if (w.startsWith("allowpeer=")) {
                        String sTmp = w.substring(10,w.length());
                        sAllowPeer = URLDecoder.decode(sTmp, "UTF-8");
                        p("allowpeer: " + sAllowPeer);
                    }
                    if (w.startsWith("allowotherusers=")) {
                        String sTmp = w.substring(16,w.length());
                        sAllowOtherUsers = URLDecoder.decode(sTmp, "UTF-8");
                        p("allowotherusers: " + sAllowOtherUsers);
                    }

                    if (w.startsWith("allowremote=")) {
                        String sTmp = w.substring(12,w.length());
                        sAllowRemote = URLDecoder.decode(sTmp, "UTF-8");
                        p("allowremote: " + sAllowRemote);
                    }

                    if (w.startsWith("signature=")) {
                        String sTmp = w.substring(10,w.length());
                        sSignature = URLDecoder.decode(sTmp, "UTF-8");
                        p("signature: " + sSignature);
                    }

                    if (w.startsWith("adminuser=")) {
                        String sTmp = w.substring(10,w.length());
                        adminuser = URLDecoder.decode(sTmp, "UTF-8");
                        p("adminuser: " + adminuser);
                    }

                    if (w.startsWith("adminpw1=")) {
                        String sTmp = w.substring(9,w.length());
                        adminpw1 = URLDecoder.decode(sTmp, "UTF-8");
                        p("adminpw1: " + adminpw1);
                    }


                    if (w.startsWith("useraccounts=")) {
                        String sTmp = w.substring(13,w.length());
                        useraccounts = URLDecoder.decode(sTmp, "UTF-8");
                        p("useraccounts: " + useraccounts);
                    }


                    if (w.startsWith("syncrules1=")) {
                        String sTmp = w.substring(11,w.length());
                        syncrules1 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncrules1: " + syncrules1);
                    }


                    if (w.startsWith("syncrules2=")) {
                        String sTmp = w.substring(11,w.length());
                        syncrules2 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncrules2: " + syncrules2);
                    }


                    if (w.startsWith("syncrules3=")) {
                        String sTmp = w.substring(11,w.length());
                        syncrules3 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncrules3: " + syncrules3);
                    }


                    if (w.startsWith("syncrules4=")) {
                        String sTmp = w.substring(11,w.length());
                        syncrules4 = URLDecoder.decode(sTmp, "UTF-8");
                        p("syncrules4: " + syncrules4);
                    }

                    if (w.startsWith("filename=")) {
                        String sTmp = w.substring(9,w.length());
                        sFileNameFolder = URLDecoder.decode(sTmp, "UTF-8");
                        p("filename: " + sFileNameFolder);
                    }

                    if (w.startsWith("sscantreemode=")) {
                        String sTmp = w.substring("sscantreemode".length()+1,w.length());
                        int scanTreeModeNew=Integer.valueOf(sTmp);
                        if(scanTreeMode==2 && scanTreeModeNew==0){
                            CacheMetadataWeb.getInstance().clearScan();
                        }
                        scanTreeMode=scanTreeModeNew;
                        UpdateConfig("scantreemode", String.valueOf(scanTreeMode), "config/" + "www-server.properties");
                        p("scantreemode: " + scanTreeMode);

                    }

                    if (w.startsWith("md5=")) {
                        String sTmp = w.substring(4,w.length());
                        sMD5 = URLDecoder.decode(sTmp, "UTF-8");
                        p("MD5: " + sMD5);
                    }

                    if (w.startsWith("ts=")) {
                        String sTmp = w.substring(3,w.length());
                        sTS = URLDecoder.decode(sTmp, "UTF-8");
                        p("TS: " + sTS);
                    }

                    if (w.startsWith("batchid=")) {
                        String sTmp = w.substring(8,w.length());
                        sBatchID = URLDecoder.decode(sTmp, "UTF-8");
                        p("batchid: " + sBatchID);
                    }

                    if (w.startsWith("retries=")) {
                        String sTmp = w.substring(8,w.length());
                        retries = URLDecoder.decode(sTmp, "UTF-8");
                        p("retries: " + retries);
                    }

                    if (w.startsWith("machine=")) {
                        String sTmp = w.substring(8,w.length());
                        sMachine = URLDecoder.decode(sTmp, "UTF-8");
                        p("machine: " + sMachine);
                    }

                    if (w.startsWith("netty=")) {
                        String sTmp = w.substring(6,w.length());
                        clientNettyPort = URLDecoder.decode(sTmp, "UTF-8");
                        p("clientNettyPort: " + clientNettyPort);
                    }

                    if (w.startsWith("property=")) {
                        String sTmp = w.substring(9,w.length());
                        sProperty = URLDecoder.decode(sTmp, "UTF-8");
                        p("sProperty: " + sProperty);
                    }

                    if (w.startsWith("pvalue=")) {
                        String sTmp = w.substring(7,w.length());
                        sPropertyValue = URLDecoder.decode(sTmp, "UTF-8");
                        p("sPropertyValue: " + sPropertyValue);
                    }

                    if (w.startsWith("fbtoken=")) {
                        String sTmp = w.substring(8,w.length());
                        sFBToken = URLDecoder.decode(sTmp, "UTF-8");
                        p("sFBToken: " + sFBToken);
                    }


                    if (w.startsWith("access_token=")) {
                        String sTmp = w.substring(13,w.length());
                        sFBToken = URLDecoder.decode(sTmp, "UTF-8");
                        p("sFBToken: " + sFBToken);
                    }

                    if (w.startsWith("multiclusteruser=")) {
                        String sTmp = w.substring("multiclusteruser".length()+1,w.length());
                        sMultiClusterUser = URLDecoder.decode(sTmp, "UTF-8");
                        p("sMultiClusterUser: " + sMultiClusterUser);
                    }

                    if (w.startsWith("multiclusterpassword=")) {
                        String sTmp = w.substring("multiclusterpassword".length()+1,w.length());
                        sMultiClusterPassword = URLDecoder.decode(sTmp, "UTF-8");
                        p("sMultiClusterPassword length: " + sMultiClusterPassword.length());
                    }

                    if (w.startsWith("multiclusterid=")) {
                        String sTmp = w.substring("multiclusterid".length()+1,w.length());
                        sMultiClusterID = URLDecoder.decode(sTmp, "UTF-8");
                        p("sMultiClusterID: " + sMultiClusterID);
                    }

                    if (w.startsWith("multiclustername=")) {
                        String sTmp = w.substring("multiclustername".length()+1,w.length());
                        sMultiClusterName= URLDecoder.decode(sTmp, "UTF-8");
                        p("sMultiClusterName: " + sMultiClusterName);
                    }



                    if (w.startsWith("fbtext=")) {
                        String sTmp = w.substring(7,w.length());
                        sFBText = URLDecoder.decode(sTmp, "UTF-8");
                        p("sFBText: " + sFBText);
                    }

                    if (w.startsWith("sharetype=")) {
                        String sTmp = w.substring(10,w.length());
                        shareType = URLDecoder.decode(sTmp, "UTF-8");
                        p("shareType: " + shareType);
                    }
                    if (w.startsWith("sharekey=")) {
                        String sTmp = w.substring(9,w.length());
                        shareKey = URLDecoder.decode(sTmp, "UTF-8");
                        p("shareKey: " + shareKey);
                    }
                    if (w.startsWith("shareusers=")) {
                        String sTmp = w.substring(11,w.length());
                        shareUsers = URLDecoder.decode(sTmp, "UTF-8");
                        p("shareUsers: " + shareUsers);
                    }
                    if (w.startsWith("shareopenmodal=")) {
                        String sTmp = w.substring(15,w.length());
                        shareOpenmodal = URLDecoder.decode(sTmp, "UTF-8");
                        p("shareOpenmodal: " + shareOpenmodal);
                    }
                    if (w.startsWith("sharehtml=")) {
                        String sTmp = w.substring(10,w.length());
                        shareHtml = Boolean.valueOf(URLDecoder.decode(sTmp, "UTF-8"));
                        p("shareHtml: " + shareHtml);
                    }
                    if (w.startsWith("debug=")) {
                        String sTmp = w.substring(6,w.length());
                        debug = Boolean.valueOf(URLDecoder.decode(sTmp, "UTF-8"));
                        p("debug: " + debug);
                    }
                    if (w.startsWith("useremail=")) {
                        String sTmp = w.substring(10,w.length());
                        useremail = URLDecoder.decode(sTmp, "UTF-8");
                        p("useremail: " + useremail);
                    }

                    if (w.startsWith("analytics=")) {
                        String sTmp = w.substring(10,w.length());
                        analytics = URLDecoder.decode(sTmp, "UTF-8");
                        p("analytics: " + analytics);
                    }

                    if (w.startsWith("cluster=")) {
                        String sTmp = w.substring(8,w.length());
                        cluster = URLDecoder.decode(sTmp, "UTF-8");
                        p("cluster: " + cluster);
                    }

                    //amazon cloud drive code
                    if (w.startsWith("code=")) {
                        String sTmp = w.substring(5,w.length());
                        code = URLDecoder.decode(sTmp, "UTF-8");
                        p("code: " + code);
                    }

                    if (w.startsWith("drive_amazon=")) {
                        String sTmp = w.substring(13,w.length());
                        drive_amazon = URLDecoder.decode(sTmp, "UTF-8");
                        p("drive_amazon: " + drive_amazon);
                        bDriveAmazonURL = true;
                    } else {
                        bDriveAmazonURL = false;
                    }

                    if (w.startsWith("order=")) {
                        String sTmp = w.substring(6,w.length());
                        sSortOrder = URLDecoder.decode(sTmp, "UTF-8");
                        p("Sort Order[1]: " + sSortOrder);
                    }

                    if (w.startsWith("uiver=")) {
                        String sTmp = w.substring(6,w.length());
                        if (sTmp.equals("1")) {
                            bLegacyUI = true;
                        } else {
                            bLegacyUI = false;
                        }
                        p("bLegacyUI = " + bLegacyUI);
                    }

                    if (w.startsWith("msg_user=")) {
                        String sTmp = w.substring(9,w.length());
                        msg_user = URLDecoder.decode(sTmp, "UTF-8");
                        p("msg_user: " + msg_user);
                    }

                    if (w.startsWith("msg_from=")) {
                        String sTmp = w.substring(9,w.length());
                        msg_date = URLDecoder.decode(sTmp, "UTF-8");
                        p("msg_date: " + msg_date);
                    }

                    if (w.startsWith("msg_type=")) {
                        String sTmp = w.substring(9,w.length());
                        msg_type = URLDecoder.decode(sTmp, "UTF-8");
                        p("msg_type: " + msg_type);
                    }

                    if (w.startsWith("msg_body=")) {
                        String sTmp = w.substring(9,w.length());
                        msg_body = URLDecoder.decode(sTmp, "UTF-8");
                        p("msg_body: " + msg_body);
                    }

                    if (w.startsWith("filechunk_offset=")) {
                        String sTmp = w.substring(w.indexOf("=")+1,w.length());
                        filechunk_offset = Long.parseLong(URLDecoder.decode(sTmp, "UTF-8"));
                        p("filechunk_offset = " + filechunk_offset);
                    }

                    if (w.startsWith("filechunk_size=")) {
                        String sTmp = w.substring(w.indexOf("=")+1,w.length());
                        filechunk_size = Long.parseLong(URLDecoder.decode(sTmp, "UTF-8"));
                        p("filechunk_size = " + filechunk_size);
                    }


                }
                // setfiletypes-json.fn: drop the payload from fname now that it is parsed. Every handler below
                // dispatches on fname.contains("<name>") over the RAW URL, so user-supplied text must not be able
                // to spell another endpoint's name (plan internal/PROJECT_TAB_ADMIN_FILETYPES.md, §2).
                if (!sFileTypesRawToken.isEmpty()) {
                    fname = fname.replace(sFileTypesRawToken, "");
                }
                //p("----end URL tokens ----");
                //p("sPathDec: '" + sPathDec + "'");
                String sPathDec2 = sPathDec;
                if (sPathDec.indexOf("?") > 0) {
                    sPathDec2 = sPathDec.substring(1,sPathDec.indexOf("?"));
                }
                //p("sPathDec2: '" + sPathDec2 + "'");

                if (!bWindowsServer && !sPathDec2.startsWith("/")) {
                    p("appendage len " + appendage.length());
                    if (appendage.length() == 0)
                        sPathDec2 = "/" + sPathDec2;
                    else
                        p("not appending, appendage exists.");
                }
                //p("sPathDec3: '" + sPathDec2 + "'");

                // SECURITY (#3727): refuse to serve legacy static pages through the generic fallthrough,
                // case-insensitively. Handler dispatch is case-sensitive but the FS is not, so a variant
                // like /cass/GetConfig.htm would dodge the gated handler and be served raw (config +
                // shipped password leak). Clear the path so nothing is found/served (same pattern as the
                // Base64 traversal block above).
                {
                    String legacyBase = new File(sPathDec2).getName();
                    if (legacyBase != null && LEGACY_STATIC_DENY.contains(legacyBase.toLowerCase())) {
                        pw("[sec #3727] refused legacy static page via fallthrough: " + fname);
                        sec("dangerous_endpoint", secPath, 404);
                        sPathDec2 = "";
                    }
                }

                targ = new File(sPathDec2);
                if (targ.exists()) {
                    //p("FILE EXISTS");
                } else {
                    p("FILE NOT EXISTS getAbs() : " + targ.getAbsolutePath());
                    p("FILE NOT EXISTS getCan() : " + targ.getCanonicalPath());
                    p("FILE NOT EXISTS getPath(): " + targ.getPath());
                    p("FILE NOT EXISTS getName(): " + targ.getName());

                    // SPA fallback: if path is under uiv5/dist/ and file doesn't exist,
                    // serve i.html (or index.html) so React Router can handle the route client-side
                    if (sPathDec2.contains("cass" + File.separator + "uiv5" + File.separator + "dist" + File.separator)) {
                        String spaDir = root + File.separator + "cass" + File.separator + "uiv5" + File.separator + "dist" + File.separator;
                        File spaFile = new File(spaDir + "i.html");
                        if (!spaFile.exists()) {
                            spaFile = new File(spaDir + "index.html");
                        }
                        if (spaFile.exists()) {
                            p("SPA fallback: serving " + spaFile.getName() + " for route: " + sPathDec2);
                            targ = spaFile;
                            sPathDec = spaFile.getPath();
                            sPathDec2 = spaFile.getPath();
                        }
                    }
                }

                // SECURITY (#3155, retires #3140): the pw= second factor compared the request param
                // to a shared, fleet-wide shipped password and gated 8 LEGACY endpoints
                // (echoClient4/5/6/7, test4.php, nodestats.htm, cass7.php) — none used by uiv5. Those
                // endpoints are retired: bPasswordValid is forced false, so every `... && bPasswordValid
                // && bUserAuthenticated` handler is unreachable and falls through to not-found. The dead
                // handler bodies + the pw=/password machinery are a separate cosmetic cleanup.
                bPasswordValid = false;
                if (!genFile && !secAuthed && !targ.exists()) secStatic404();   // #3740

                //p("Sbackupmode1[b]: " + sBackupMode1);

                if (genFile) {
                    p("genFile = true");

                    Random generator = new Random();
                    int roll = generator.nextInt(1000000) + 1;

                    String sFileNew = "";
                    if (appendageRW.length() > 0) {
                        sFileNew = appendageRW + "/tmp/" + targ.getName() + "_" + roll + ".tmp";
                    } else {
                        sFileNew = targ.getAbsolutePath() + "_" + roll + ".tmp";
                    }

                    //***

                    targ = new File(sFileNew);

                    p("Filename:" + sFileNew);
                    p("Targ: " + targ.getAbsolutePath());

                    new FileOutputStream(sFileNew, false).close();

                    FileOutputStream outFile = new FileOutputStream(sFileNew, false);

                    // SECURITY (#3142): a public-link token is a per-file serving capability, not a full
                    // session. Confine it to the file-serving endpoints; for anything else it is treated
                    // as unauthenticated (so it cannot browse/search/enumerate as the target user).
                    // SECURITY (#3734 CSRF, #3715/#3142 public-link scope): demote the session if needed.
                    int demote = sessionDemotion(epName, fname, csrfH, sAuthUUID, bUserAuthenticated);
                    secDispatch(epName, demote, sAuthUUID, bUserAuthenticated, bAltRequestHeader);   // #3740
                    if (demote != 0) { bUserAuthenticated = false; if (demote == 1) sAuthUUID = ""; }

                    if (epName.equals("getscannewsack.fn") && bUserAuthenticated){ // SECURITY (#3722): was ungated (anon state change)

                        for(String path: sFolder.split(";")){
                            path=URLEncoder.encode(path, "UTF-8").replaceAll("\\+", "%20");
                            if(CacheMetadataWeb.getInstance().getScanMap().containsKey(path)){
                                CacheMetadataWeb.getInstance().getScanMap().get(path).setNotificada(true);
                            }
                        }

                    }

                    if (epName.equals("index.htm") && !fname.contains("index.html")){
                        if (bLegacyUI) {
                            File f = new File (root + File.separator + "cass/index_static.htm");
                            String sBuffer = loadFileStr(f);
                            String res;
                            String sState = GetConfig("state", "../rtserver/config/www-setup.properties");
                            if (sState.equals("NEW")) {
                                res = "<FRAME SRC=\"setup.htm?spage=7\" id='MAIN' NAME=MAIN1 FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                            }else{
                                res = "<FRAME SRC=\"main_bs.htm\" id='MAIN' NAME=MAIN1 FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                            }
                            sBuffer = sBuffer.replace("***REP1***", res);

                            if(cluster.isEmpty()){
                                res = "<FRAME SRC=\"navbar2_bs.htm\" id=\"NAVBAR\" NAME=NAVBAR FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                            }else{
                                res = "<FRAME SRC=\"navbar2_bs.htm?cluster=" + cluster + "\" id=\"NAVBAR\" NAME=NAVBAR FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                            }
                            sBuffer = sBuffer.replace("***REP2***", res);

                            byte[] kk = sBuffer.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        } else {
                            String sState = GetConfig("state", "../rtserver/config/www-setup.properties");
                            String sIndex = "cass/redir.htm";
                            String res;

                            if (sState.equals("NEW")) {
                                sIndex = "cass/index_static.htm";
                            }
                            File f = new File (root + File.separator + sIndex);
                            String sBuffer = loadFileStr(f);
                            if (sState.equals("NEW")) {
                                res = "<FRAME SRC=\"setup.htm?spage=7\" id='MAIN' NAME=MAIN1 FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                                sBuffer = sBuffer.replace("***REP1***", res);
                                if(cluster.isEmpty()){
                                    res = "<FRAME SRC=\"navbar2_bs.htm\" id=\"NAVBAR\" NAME=NAVBAR FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                                }else{
                                    res = "<FRAME SRC=\"navbar2_bs.htm?cluster=" + cluster + "\" id=\"NAVBAR\" NAME=NAVBAR FRAMESPACING=\"0\" BORDER=\"0\" FRAMEBORDER=\"0\">";
                                }
                                sBuffer = sBuffer.replace("***REP2***", res);
                            }

                            byte[] kk = sBuffer.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }


                    }

// ***************************************************
// Se recuperan las novedades del scan, los directorios que se van completando en el
// scan se informan a la UI para actualizar los datos ya mostrados en pantalla.
// ***************************************************

                    if (epName.equals("getscannews.fn") && bUserAuthenticated) {   // SECURITY: auth gate (Group B)
                        String result="";
                        try{
                            synchronized(CacheMetadataWeb.getInstance().getScanMap()){
                                ArrayList<String> paths=new ArrayList<String>();
                                ArrayList<String> pathsRecommended=new ArrayList<String>();
                                if(scanTreeMode==2 || scanTreeMode==3){

                                    if(CacheMetadataWeb.getInstance().getScanPathNews().size()>0){
                                        paths.addAll(CacheMetadataWeb.getInstance().getScanPathNews());
                                        // CacheMetadataWeb.getInstance().getScanPathNews().clear();
                                    }else{
                                        //CacheMetadataWeb.getInstance().getScanPathNews().wait();
                                        //paths.addAll(CacheMetadataWeb.getInstance().getScanPathNews());
                                    }
                                    if(CacheMetadataWeb.getInstance().getScanPathRecommended().size()>0){
                                        pathsRecommended.addAll(CacheMetadataWeb.getInstance().getScanPathRecommended());
                                    }

                                    if(CacheMetadataWeb.getInstance().getScanObject().keySet().size()>0){
                                        ScannerRecursive scanner= CacheMetadataWeb.getInstance().getScanObject().values().iterator().next();
                                        if(scanner.getEjecutanto()){
                                            result+=" setScannerRunOn(); ";
                                        }else{
                                            result+=" setScannerRunOff();";
                                        }

                                        result+=" setScannerTiming('"+scanner.getTiming()+"');";


                                    }

                                }else{
                                    result="scanoff";
                                }

                                if(pathsRecommended.size()>0){
                                    result+=" clearRecommended(); ";


                                    for(String pathEnc:pathsRecommended){
                                        if(CacheMetadataWeb.getInstance().getScanMap().containsKey(pathEnc)){
                                            FolderMetaData meta=CacheMetadataWeb.getInstance().getScanMap().get(pathEnc);
                                            for(FolderMetaData.RecommendedMetaData rm:meta.getRecommendedMetaData().values()){
                                                result+=" addRecommended('"+pathEnc+"','"+rm.getSeccion()+"',"+rm.getCount()+"); ";
                                            }
                                        }
                                    }
                                }
                                //BufferedWriter  writer=new BufferedWriter(new FileWriter("C:\\Users\\fcarriquiry\\Desktop\\test.txt",true));

                                for(String pathEnc: paths){
                                    // writer.write("Scanned:"+pathEnc);
                                    // writer.newLine();

                                    if(CacheMetadataWeb.getInstance().getScanMap().containsKey(pathEnc)){
                                        FolderMetaData meta=CacheMetadataWeb.getInstance().getScanMap().get(pathEnc);
                                        if(!meta.getNotificada()){

                                            int folders= meta.getFolders();

                                            String path=URLDecoder.decode( meta.getPath(),"UTF-8");
                                            if(!path.endsWith(File.separator)){
                                                path+= File.separator;
                                            }

                                            path=URLEncoder.encode(path,"UTF-8").replaceAll("\\+", "%20");;

                                            File fileExt=new File(appendage + "../scrubber/config/FileExtensions_All.txt");
                                            BufferedReader reader=new BufferedReader(new FileReader(fileExt));
                                            String s=reader.readLine();
                                            StringBuilder objectMetadata=new StringBuilder("");
                                            boolean br=false;
                                            boolean br2=false;

                                            result+=" addMetadataObjectR($.parseJSON('{\"Path\":\""+path+"\",\"Recursive\":\"1\",\"Renderizado\":\"1\",\"Folders\":\""+folders+"\",\"Metadatos\":[] }')); ";

                                            while( s!=null && s.split(",").length>0)
                                            {
                                                if(s.split(",")[0].equals("@")){
                                                    if(br) objectMetadata.append("]}'));  ");
                                                    objectMetadata.append(" addMetadata('"+path+"',$.parseJSON('{\"Sec\":\""+s.split(",")[1]+"\",\"Exts\":[");
                                                    br2=false;
                                                }else if(s.split(",").length>1){
                                                    int countFiles=0;
                                                    String ext=s.split(",")[0];
                                                    countFiles+=meta.getMetadata().get(ext).getCount();

                                                    if(br2)objectMetadata.append(",");
                                                    br2=true;
                                                    objectMetadata.append("{\"Ext\":\""+s.split(",")[0]+"\",\"Dsc\":\""+s.split(",")[1]+"\",\"Count\":\""+countFiles+"\"}");
                                                }

                                                br=true;
                                                s=reader.readLine();

                                            }
                                            reader.close();
                                            objectMetadata.append("]}'));");

                                            result+= objectMetadata.toString();

                                        }
                                    }
                                }

                                // writer.close();
                            }
                        }catch(Throwable th){
                            th.printStackTrace();
                        }

                        outFile.write(result.getBytes());
                    }
//********************************
//  Retorna el modo de scan tree
//********************************
                    if(epName.equals("getscanmode.fn") && bUserAuthenticated){ // SECURITY (#3722): was ungated
                        outFile.write(String.valueOf(scanTreeMode).getBytes());
                        outFile.close();
                    }
// ***************************************************
// Se inicializan variables globales para scan
// ***************************************************
                    if (epName.equals("initscan.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        CacheMetadataWeb.getInstance().clearScan();
                        outFile.close();
                    }

// *******
// shutdown
// *******

                    // #3080: same path as the tray's Quit: answer first, then exit from a separate thread and
                    // let the shutdown hook close the DB (its 5s halt guarantees termination). Exiting inline
                    // killed the JVM before the response went out, so the admin got an empty reply.
                    if (epName.equals("shutdown.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate
                        pw("shutdown.fn: shutdown requested by admin session");
                        outFile.write("{\"status\":\"shutting_down\"}".getBytes());
                        outFile.close();
                        Thread exiter = new Thread(() -> {
                            try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
                            System.exit(0);
                        }, "shutdown-fn-trigger");
                        exiter.setDaemon(true);
                        exiter.start();
                    }

                    // reloadconfig.fn — admin-only, triggers immediate config reload.
                    // Useful because the background reloader only picks up changes
                    // within 30s; admins can force a reload via this endpoint.
                    if (epName.equals("reloadconfig.fn")) {
                        String result = "{\"status\":\"unauthorized\"}";
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            if (us != null) {
                                User user = UserCollection.getInstance().getUsersByName(us.getUsername());
                                if (user != null && user.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                try {
                                    loadProps();
                                    loadPropsMailer();
                                    result = "{\"status\":\"ok\"}";
                                    log("reloadconfig.fn — config reloaded by admin", 1);
                                } catch (Exception ex) {
                                    result = "{\"status\":\"error\",\"message\":\"" + ex.getMessage().replace("\"", "\\\"") + "\"}";
                                }
                            }
                        }
                        outFile.write(result.getBytes());
                        outFile.close();
                    }


// ***************************************************
// Se inicia scan del disco duro
// ***************************************************
                    if (epName.equals("startscan.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        sFolder = URLDecoder.decode(sFolder, "UTF-8");
                        CacheMetadataWeb.getInstance().startScan(sFolder,scanTreeVelocity, scanTreeVariant, scanTreeMode, bWindowsServer);
                        outFile.close();
                    }



// ***************************************************
// fileexist.fn Función que controla si existe un archivo determinado en el nodo
// recive sNamer que es el MD5 y sFileName que es el nombre del archivo que se conoce.
// Esta función sirve para controlar si efectivamente existe un arcvhivo determinado en
// un nodo determinado.
// ***************************************************
                    if (epName.equals("fileexist.fn")) {
                        // Allow authenticated users OR internal server-to-server calls
                        // Internal calls use sfileexist= param and come from own IP/localhost
                        // SECURITY (#3126): the old gate trusted any loopback peer (bLocalCall),
                        // which behind the Cloudflare tunnel is the whole internet, with no path
                        // restriction — an unauthenticated existence/size oracle for any path.
                        // Now: an authenticated session OR the internal self-call secret, AND the
                        // requested path must be inside the allowed dirs.
                        String feClientIP = s.getInetAddress().getHostAddress();
                        boolean bInternalCall = isValidInternalSecret(sISecret) && !sFile.isEmpty();
                        boolean bPathAllowed = !sFile.isEmpty() && isPathWithinAllowedDirs(sFile);
                        p("[fileexist.fn] clientIP=" + feClientIP + " auth=" + bUserAuthenticated + " internal=" + bInternalCall + " pathOK=" + bPathAllowed);
                        if (!bPathAllowed) {
                            pw("[fileexist.fn] SECURITY: blocked path outside allowed dirs from " + feClientIP + " sFile=" + sFile);
                            outFile.write("E,0".getBytes());
                            outFile.close();
                        } else if (bUserAuthenticated || bInternalCall) {
                        p("INICIO FN FILEEXIST, file="+sFile);
                        String resFileExist="E,0";
                        if(!bWindowsServer && !sFile.startsWith("/")){
                            sFile="/"+sFile;
                        }
                        File fAux=new File(sFile);
                        if(fAux.exists()){
                            if(fAux.isDirectory()){
                                resFileExist="S,0,0";
                            }else
                            if(fAux.length()>0){
                                resFileExist="S,"+fAux.length()+",1";
                            }else{
                                resFileExist="N,"+fAux.length()+",2";
                            }
                        }else{
                            resFileExist="N,"+fAux.length()+",3";
                        }

                        byte[] kk = resFileExist.getBytes();
                        outFile.write(kk);
                        outFile.close();
                        p("FIN FN FILEEXIST: "+resFileExist);
                        } else {
                            // path allowed but neither authenticated nor a valid internal call
                            pw("[fileexist.fn] SECURITY: blocked unauthenticated call from " + feClientIP + " sFile=" + sFile);
                            outFile.write("E,0".getBytes());
                            outFile.close();
                        }
                    }


// ***************************************************
// getcluster.fn (mobile)
// ***************************************************

                    if (epName.equals("getcluster.fn")) {
                        String clusterid = getClusterID();
                        outFile.write(clusterid.getBytes());
                        outFile.close();
                    }

// ***************************************************
// getauthtoken.fn (mobile)
// ***************************************************

                    // SECURITY (#3722): disabled. Echoing the session uuid handed the HttpOnly cookie to page
                    // JavaScript, so any XSS became session theft. Only the unused abc.alterante.com relay
                    // called it (uiv5 and alt-mobile-ti don't).
                    if (epName.equals("getauthtoken.fn") && bUserAuthenticated) {
                        pw("getauthtoken.fn: disabled (#3722)");
                    }


// ***************************************************
// serverproperty.fn (mobile)
// ***************************************************

                    if (epName.equals("serverproperty.fn")) {
                        if (bUserAuthenticated){
                            // SECURITY (#3719): allowlist readable keys. The old code returned ANY key,
                            // so a non-admin could read `password`, `root`, etc. uiv5 only reads allowremote.
                            String result;
                            if ("allowremote".equals(sProperty)) {
                                result = GetConfig(sProperty, appendage + "config/www-server.properties");
                            } else {
                                result = "";
                                pw("serverproperty.fn: refused non-allowlisted key '" + sProperty + "'");
                            }
                            outFile.write(result.getBytes());
                            outFile.close();
                        }

                    }

// ***************************************************
// serverupdateproperty.fn
// ***************************************************

                    if (epName.equals("serverupdateproperty.fn")) {
                        // SECURITY (#3719): admin + X-Alt-Request CSRF guard. Writing www-server.properties
                        // on a plain GET let any link an admin opened (SameSite=Lax) set root/allowremote/
                        // port/etc. uiv5 does not call this endpoint, so requiring the header is free.
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated) && bAltRequestHeader) {
                            Integer result = UpdateConfig(sProperty,sPropertyValue, appendage + "config/www-server.properties");
                            outFile.write(result.toString().getBytes());
                            outFile.close();
                        } else if (bUserAuthenticated) {
                            pw("serverupdateproperty.fn: refused (need admin + X-Alt-Request)");
                            outFile.write("-1".getBytes());
                            outFile.close();
                        }

                    }

// ***************************************************
// getmulticlusters.fn
// ***************************************************

                    if (epName.equals("getmulticlusters.fn")) {
                        if (bUserAuthenticated){

                            UserSession us = uuidmap.get(sAuthUUID);
                            String clusterid = getClusterID();
                            String result=MultiClusterManager.getInstance().getClusters(us.getUsername());
                            outFile.write(result.toString().getBytes());
                            outFile.close();
                        }

                    }

//***************************************************
// saveloginmulticluster.fn
//***************************************************
                    if (epName.equals("saveloginmulticluster.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            // SECURITY (#3718): owner is the SESSION user, never the request param
                            // `multiclusteruser=`. The old code let a caller claim another user's slot and,
                            // combined with the static sAux* login creds, steal the last cluster-login's
                            // credentials (then read them back via getmulticlusters.fn).
                            String mcOwner = (us != null) ? us.getUsername() : null;
                            if (mcOwner == null) { outFile.write("{\"result\":false}".getBytes()); outFile.close(); }
                            else {
                            MultiClusterManager.getInstance().addCluster(mcOwner, sAuxCluster,sAuxBoxUser ,sAuxBoxPassword, sMultiClusterName);
                            sAuxCluster="";
                            sAuxBoxUser="";
                            sAuxBoxPassword="";
                            outFile.write("{\"reslut\":true}".getBytes());
                            outFile.close();
                            } // end else mcOwner != null
                        }
                    }
//***************************************************
// getpropertymulticluster.fn
//***************************************************
                    if (epName.equals("getpropertymulticluster.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            String res=MultiClusterManager.getInstance().getPropertyMulticluster(us.getUsername());
                            outFile.write(res.getBytes());
                            outFile.close();

                        }
                    }

//***************************************************
// savepropertymulticluster.fn
//***************************************************
                    if (epName.equals("savepropertymulticluster.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            //Se reutiliza el param sMultiClusterName para no agregar mas parametros
                            MultiClusterManager.getInstance().savePropertyMulticluster(us.getUsername(), sMultiClusterName);
                            outFile.write("{\"reslut\":true}".getBytes());
                            outFile.close();

                        }
                    }


// ***************************************************
// addmulticluster.fn
// ***************************************************

                    if (epName.equals("addmulticluster.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            String res=MultiClusterManager.getInstance().testCluster(us.getUsername(), sMultiClusterID,sMultiClusterUser ,sMultiClusterPassword, sMultiClusterName);
                            if(res.equalsIgnoreCase("LOGININVALID")){
                                outFile.write("{\"result\":false}".getBytes());
                                outFile.close();
                            }else{
                                MultiClusterManager.getInstance().addCluster(us.getUsername(), sMultiClusterID,sMultiClusterUser ,sMultiClusterPassword, sMultiClusterName);
                                outFile.write("{\"result\":true}".getBytes());
                                outFile.close();
                            }

                        }
                    }

// ***************************************************
// addmulticluster.fn
// ***************************************************

                    if (epName.equals("querymulticluster.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            String res=MultiClusterManager.getInstance().queryRemote(us.getUsername(), sMultiClusterID, sFoo2,sDateStart,sFileType, sDaysBack);
                            outFile.write(res.getBytes());
                            outFile.close();
                        }
                    }

// ***************************************************
// removemulticluster.fn
// ***************************************************

                    if (epName.equals("removemulticluster.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            MultiClusterManager.getInstance().removeCluster(us.getUsername(), sMultiClusterID);
                            outFile.write("{\"reslut\":true}".getBytes());
                            outFile.close();
                        }

                    }

// ***************************************************
// fbpublish.fn
// ***************************************************

                    if (epName.equals("fbpublish.fn")) {
                        // SECURITY (#3721): legacy. Fetches any indexed file by md5 (bypassing the folder
                        // ACL) and uploads it to Facebook — an exfil channel. Not used by uiv5. Admin only.
                        // (Follow-up: remove the endpoint + the hardcoded FacebookUtil API key/secret.)
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)){

                            UserSession us = uuidmap.get(sAuthUUID);

                            FacebookUtil facebook=new FacebookUtil(us.getUsername());
                            if(sFBToken!=null && sFBToken.trim().length()>0){
                                facebook.setUserToken(sFBToken);
                            }

                            String urlgetfile = wf.getfile_mobile(sMD5, "", "", "", "",false, "", "");
                            if (!urlgetfile.equals("ERROR") && !urlgetfile.equals("FILENOTFOUND") && !urlgetfile.equals("TIMEOUT")) {
                                String sTmpFileName = "tmp/" + sMD5;
                                File fh = new File("tmp/");
                                fh.mkdirs();

                                int gf = NetUtils.getfile(urlgetfile, sTmpFileName, 3, 500, 10000);
                                Boolean res=facebook.publishPhoto(sFBText, new File(sTmpFileName));
                                outFile.write(("{\"result\":"+res+"}").getBytes());
                                outFile.close();

                            }else{
                                outFile.write(("{\"result\":false}").getBytes());
                                outFile.close();
                            }

                        }

                    }


// ***************************************************
// getremoteeula.fn (mobile)
// ***************************************************

                    if (epName.equals("getremoteeula.fn")) {
                        if (bUserAuthenticated){

                            File f2 = new File (root + File.separator + "cass/remoteeula.txt");
                            String sEULABuffer = loadFileStr(f2);

                            outFile.write(("{ \"licence\":\""+ URLEncoder.encode(sEULABuffer,"UTF-8")+"\" }").getBytes());
                            outFile.close();
                        }

                    }

// ***************************************************
// gettags.fn (mobile)
// ***************************************************

                    if (epName.equals("gettags_m.fn") || epName.equals("gettags_webapp.fn")) {
                        if (bUserAuthenticated){
                            String result = "";
                            UserSession us = uuidmap.get(sAuthUUID);
                            if (us != null && (us.isRemote() || (isValidMultiClusterID(sMultiClusterID)))) {
                                p("REMOTE GETTAGS");
                                RemoteAccess ra =null;
                                if(isValidMultiClusterID(sMultiClusterID)){
                                    ra=MultiClusterManager.getInstance().getRA(us.getUsername(),sMultiClusterID);
                                }else{
                                    ra=new RemoteAccess(us.getRemoteCluster());
                                    ra.setUuid(us.getUuid());
                                }

                                result = ra.remoteGetTags_webapp();
                                outFile.write(result.getBytes());
                                outFile.close();
                            } else {
                                String sUser;
                                boolean isAdmin=false;
                                if(us != null){
                                    sUser = us.getUsername();
                                    UserCollection uc = UserCollection.getInstance();
                                    User user = uc.getUsersByName(sUser);
                                    if(user != null && "admin".equals(user.getRole())){ // #3722: NPE when the session's user was deleted
                                        isAdmin = true;
                                    }

                                }else{
                                    sUser = null;
                                }
                                result += wf.getTagsLeftNavBar(sUser, true, epName.equals("gettags_webapp.fn"),isAdmin);

                                outFile.write(result.getBytes());
                                outFile.close();
                            }
                        }
                    }



// ***************************************************
// gettags.fn (desktop)
// ***************************************************

                    if (epName.equals("gettags.fn")) {
                        String result = "";
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }
                            if(us == null || !us.isRemote()){

                                result += wf.getTagsLeftNavBar(sUser, false, false,false);
                                if (result.trim().equals("")){
                                    result = "<span style=\"color: black\">No tags</span>";
                                }


                            }else{

                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());
                                result = HtmlFromJSON.getTagsRemote(ra.remoteGetTags());
                            }
                        }
                        else
                            result = "";
                        outFile.write(result.getBytes());
                        outFile.close();
                    }

// ***************************************************
// getfolders.htm Dada una carpeta de entrada retorna
// la lista de directorios a que contiene la carpeta.
// se utiliza para el treeview de carpetas en el setup
// wizard web
// ***************************************************
                    if (epName.equals("getfolders-json.fn") || epName.equals("getfolders_json.fn")) {
                        if (bUserAuthenticated) {
                        p("   ***   -----getfolders-json.fn - sFolder: '" + sFolder+ "'");
                        p("   ***   bUserAuthenticated          : " + bUserAuthenticated);
                        p("   ***   bMobile                     : " + bMobile);
                        p("   ***   scanTreeVariant             : " + scanTreeVariant);
                        p("   ***   scanTreeMode                : " + scanTreeMode);

                        sFolder= URLDecoder.decode(sFolder,"UTF-8");

                        p("after decode: " + sFolder);

                        if(sFolder.equals("scanfolders")){

                            File f = new File(appendage + "../scrubber/config/www-rtbackup.properties");
                            if (f.exists() ) {
                                Properties props = new Properties();

                                InputStream  isscan =new BufferedInputStream(new FileInputStream(f));
                                props.clear();
                                props.load(isscan);
                                isscan.close();

                                String p = props.getProperty("scandir"); //Path al archivo
                                p("scandir: " + p);
                                File f2 = new File(appendage + p);
                                if (f2.exists()) {
                                    props.clear();
                                    isscan =new BufferedInputStream(new FileInputStream(f2));
                                    props.load(isscan);
                                    isscan.close();
                                    String p2 = props.getProperty("scandir"); //Path al archivo
                                    p("scandir2: " + p2);
                                    String result = "";
                                    if (p2.length() > 0) {
                                        result +="[";
                                        String delimitersgf = ";";
                                        StringTokenizer stgf = new StringTokenizer(p2,delimitersgf, true);
                                        boolean bFirst = true;
                                        String sType = "folder";

                                        while (stgf.hasMoreTokens()) {
                                            String sScanPath = stgf.nextToken();
                                            if (sScanPath.equalsIgnoreCase(delimitersgf)) {
                                                p("skip delimiter");
                                            } else {
                                                if (!bFirst)
                                                    result += ",";
                                                else
                                                    bFirst = false;
                                                result += "{" +
                                                        "\"" + "name\"" + ":" + "\""+ sScanPath + "\"" +
                                                        "," +
                                                        "\"" + "type\"" + ":" + "\"" + sType + "\"" + "}";
                                            }
                                        } //end while
                                        result +="]";
                                        outFile.write(result.getBytes());
                                    }
                                    p("FIN getfolders-json.fn: "+result);
                                } else {
                                    p("file not found f2: " + f2.getAbsolutePath());
                                }
                            } else {
                                p("file not found f1: " + f.getAbsolutePath());
                            }
                        }

                        //case root units
                        if(sFolder.equals("units")){
                            //root folder case
                            String result="[";
                            if(bWindowsServer){
                                boolean coma=false;

                                for(File f:File.listRoots()){
                                    if(coma) result+=",";
                                    result+="\""+f.getAbsolutePath()+"\\\"";
                                    coma=true;
                                }

                            }else{
                                //Linux Unix root /
                                //result+="\"/\"";
                                boolean firstDrive = true;
                                File volumes=new File("/Volumes/");
                                if(volumes.exists()){
                                    for(File f:volumes.listFiles()){
                                        if(f.isDirectory()){
                                            result+= (firstDrive ? "\"" : ",\"")+f.getAbsolutePath()+"\"";
                                            if (firstDrive) { firstDrive = false; }
                                        }
                                    }
                                }

                                File media=new File("/media/");
                                if(media.exists()){
                                    for(File f:media.listFiles()){
                                        if(f.isDirectory()){
                                            result+=(firstDrive ? "\"" : ",\"")+f.getAbsolutePath()+"\"";
                                            if (firstDrive) { firstDrive = false; }
                                        }
                                    }
                                }
                            }

                            result+="]";
                            outFile.write(result.getBytes());
                            p("FIN getfolders-json.fn: "+result);
                        } // end case units

                        //case 3- specific path
                        if(sFolder!=null && !sFolder.equals("units") && !sFolder.equals("scanfolders")){
                            // Check if current user is admin AND explicitly browsing for scan folder selection
                            // (bFolderSel=browse signals the Edit Scan Folders modal)
                            boolean isAdminBrowse = false;
                            if (sFolderSel != null && sFolderSel.equals("browse")) {
                                UserSession usBrowse = uuidmap.get(sAuthUUID);
                                if (usBrowse != null) {
                                    String browseUser = usBrowse.getUsername();
                                    UserCollection ucBrowse = UserCollection.getInstance();
                                    User userBrowse = ucBrowse.getUsersByName(browseUser);
                                    if (userBrowse != null && userBrowse.getRole().equals("admin")) {
                                        isAdminBrowse = true;
                                    }
                                }
                            }

                            // Validate folder is within configured scan roots (bypass for admin)
                            boolean isWithinScanRoot = isAdminBrowse;
                            if (!isAdminBrowse) {
                            try {
                                String canonicalRequested = new File(sFolder).getCanonicalPath();
                                File scanConfigFile = new File(appendage + "../scrubber/config/www-rtbackup.properties");
                                if (scanConfigFile.exists()) {
                                    Properties scanProps = new Properties();
                                    InputStream scanStream = new BufferedInputStream(new FileInputStream(scanConfigFile));
                                    scanProps.load(scanStream);
                                    scanStream.close();
                                    String scanDirPath = scanProps.getProperty("scandir");
                                    if (scanDirPath != null) {
                                        File scanFile = new File(appendage + scanDirPath);
                                        if (scanFile.exists()) {
                                            Properties scanDirProps = new Properties();
                                            InputStream scanDirStream = new BufferedInputStream(new FileInputStream(scanFile));
                                            scanDirProps.load(scanDirStream);
                                            scanDirStream.close();
                                            String scanDirs = scanDirProps.getProperty("scandir", "");
                                            for (String dir : scanDirs.split(";")) {
                                                if (!dir.isEmpty()) {
                                                    String decodedDir = URLDecoder.decode(dir.trim(), "UTF-8");
                                                    String canonicalScanRoot = new File(decodedDir).getCanonicalPath();
                                                    if (canonicalRequested.startsWith(canonicalScanRoot)) {
                                                        isWithinScanRoot = true;
                                                        break;
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (Exception e) {
                                p("Error validating folder path: " + e.getMessage());
                            }
                            } // end !isAdminBrowse

                            // SECURITY (#3111): enforce the folder ACL for the session user (open by default).
                            boolean aclAllowsList = true;
                            if (isWithinScanRoot && !isAdminBrowse) {
                                UserSession usAcl = uuidmap.get(sAuthUUID);
                                String aclUser = (usAcl != null) ? usAcl.getUsername() : null;
                                aclAllowsList = userCanReadFolder(sFolder, aclUser, isRequestAdmin(sAuthUUID, bUserAuthenticated));
                            }
                            if (!isWithinScanRoot) {
                                p("SECURITY: folder path rejected (not within scan roots): " + sFolder);
                                outFile.write("[]".getBytes());
                            } else if (!aclAllowsList) {
                                pw("[acl] getfolders-json denied by folder ACL: " + sFolder);
                                outFile.write("[]".getBytes());
                            } else {
                            //folder case
                            File folder = new File(sFolder);
                            p("folder          : '" + sFolder + "'");
                            p("isDirectory()   : " + folder.isDirectory());
                            p("exists()        : " + folder.exists());
                            if (folder.listFiles() != null) p("listfiles size : " + folder.listFiles().length);

                            if(folder.isDirectory() && folder.exists() && folder.listFiles()!=null) {
                                File[] filesRoot=null;
                                filesRoot = folder.listFiles();

                                String result="[";
                                boolean bFirst = true;
                                String sType = "";
                                String sMD5gf = "";
                                for(File f:filesRoot){
                                    if (!bFirst)
                                        result += ",";
                                    else
                                        bFirst = false;
                                    if(f.isDirectory()){
                                        p("folder: '" + f.getName() + "'");
                                        sType = "folder";
                                    } else {
                                        p("  file: '" + f.getName() + "'");
                                        sType = "file";
                                    }
                                    String sNameEscaped = f.getName().replace("\\", "\\\\").replace("\"", "\\\"");
                                    String sExtension = getFileExtension(f.getName()).replace("\\", "\\\\").replace("\"", "\\\"");
                                    if (sType == "file") sMD5gf = getFileMD5(f.getName(), f.getCanonicalPath());
                                    String sMD5Escaped = sMD5gf.replace("\\", "\\\\").replace("\"", "\\\"");
                                    // BE1 (PROJECT_FOLDER_DOWNLOAD): include file size so folder-download
                                    // enumeration needs no per-file getfileinfo.fn call. Files only; folders -> 0.
                                    long lSize = (sType == "file") ? f.length() : 0L;
                                    // SPEC_FOLDER_READY_HINT (#5272): "ready" = this file can be downloaded now, i.e. the
                                    // index resolved an md5 for it. The indexer writes the Standard1 row that getfileinfo.fn
                                    // reads (ProcessorService "name" attribute) BEFORE the per-filename index getFileMD5
                                    // reads, so a resolved md5 implies the Download button will work. Sent in this listing
                                    // so uiv5 needs NO per-file call to draw its ready badge. Files only; folders -> false.
                                    boolean bReady = (sType == "file") && sMD5gf.length() > 0 && !sMD5gf.equals("ERROR");
                                    result += "{" +
                                            "\"" + "name\"" + ":" + "\""+ sNameEscaped + "\"" +
                                            "," +
                                            "\"" + "type\"" + ":" + "\"" + sType + "\"" +
                                            "," +
                                            "\"" + "md5\"" + ":" + "\"" + sMD5Escaped + "\"" +
                                            "," +
                                            "\"" + "extension\"" + ":" + "\"" + sExtension + "\"" +
                                            "," +
                                            // PROJECT_TAB_ADMIN_FILETYPES M4.4: server decides "is video" from the catalog's
                                            // Video Files group (Cass7Funcs.is_movie), so uiv5's folder view agrees with search.
                                            "\"" + "video\"" + ":" + ((sType == "file") && utils.Cass7Funcs.is_movie(f.getName())) +
                                            "," +
                                            "\"" + "ready\"" + ":" + bReady +
                                            "," +
                                            "\"" + "size\"" + ":" + lSize + "}";
                                    sMD5gf = ""; //clear after use
                                }
                                result+="]";
                                outFile.write(result.getBytes());
                                p("FIN getfolders-json.fn: "+result);
                            } else {
                                p("**** case empty or not exists");
                                if (folder.listFiles() == null) {
                                    p("folder.listFiles() is null");
                                }
                                //empty folder case
                                String result="[]";
                                outFile.write(result.getBytes());
                            }
                            } // end isWithinScanRoot else
                        }  // end case scanfolders

                        } // end bUserAuthenticated getfolders-json
                    } // end getfolders json
                    if(epName.equals("gettranslate_json.fn")){
                        if (bUserAuthenticated) {
                        // Safe extraction of md5 parameter
                        String[] urlParts = fname.split("=");
                        if (urlParts.length >= 2) {
                            sMD5 = urlParts[1];
                        } else {
                            sMD5 = "";
                        }

                        // Validate MD5 is hex-only (prevents path traversal)
                        if (sMD5 != null && sMD5.matches("[a-fA-F0-9]+")) {
                        p("   ***   -----gettranslate_json.fn - sMD5: '" + sMD5+ "'");

                        String projectsFolderPath;
                        String OS = System.getProperty("os.name").toLowerCase();
                        boolean isWin = OS.contains("win");
                        if (isWin) {
                            projectsFolderPath = "..\\";
                        } else {
                            projectsFolderPath = appendage + "../";
                        }
                        p("  *** (gettrasnalte.json) projectsFolderPath: " + projectsFolderPath);

                        String outputfolderPath;
                        if (isWin) {
                            outputfolderPath = projectsFolderPath + "\\rtserver\\streaming\\" + sMD5;
                        }else{
                            outputfolderPath = projectsFolderPath + "rtserver/streaming/" + sMD5;
                        }
                        // SECURITY (#3721): enforce folder ACL on the md5 (parity with getfile.fn #3111).
                        // On denial, poison the path so the file is "not found" -> status not_available.
                        if (md5FolderDenied(sMD5, sAuthUUID, bUserAuthenticated)) {
                            pw("[acl] gettranslate_json.fn denied md5=" + sMD5);
                            outputfolderPath = outputfolderPath + "/__acl_denied__";
                        }
                        File audioJsonFile = new File(outputfolderPath + "/audio.json");
                        if(audioJsonFile.exists()) {
                            String result = loadFileStr(audioJsonFile);
                            // Empty file = curl is mid-flight (LocalAI processing).
                            if (result == null || result.trim().isEmpty()) {
                                outFile.write("{\"segments\":[],\"status\":\"in_progress\"}".getBytes());
                            }
                            // LocalAI error JSON e.g. {"error":{"code":413,"message":"..."}}
                            else if (result.contains("\"error\"") && result.contains("\"code\"")) {
                                String errMsg = extractJsonStringField(result, "message");
                                String errCode = extractJsonNumberField(result, "code");
                                String escapedMsg = errMsg.replace("\\", "\\\\").replace("\"", "\\\"");
                                outFile.write(("{\"segments\":[],\"status\":\"error\",\"errorCode\":\"" + errCode +
                                               "\",\"errorMessage\":\"" + escapedMsg + "\"}").getBytes());
                            }
                            // Normal success — pass through unchanged.
                            else {
                                outFile.write(result.getBytes());
                            }
                        } else {
                            outFile.write("{\"segments\":[],\"status\":\"not_available\"}".getBytes());
                        }
                        } else {
                            outFile.write("{\"error\": \"Invalid md5 parameter\"}".getBytes());
                        }
                        } // end bUserAuthenticated
                    }

// ***************************************************
// gettranscribestatus.fn - Get the current encoding/transcription status for a video
// Returns JSON describing where in the pipeline the file is, so the UI can show
// progress instead of an indistinguishable "no transcript available" message.
// Status values:
//   not_started  - streaming dir doesn't exist (encoding hasn't started)
//   encoding     - HLS segments being produced; includes progress fraction
//   transcribing - audio.aac extracted, curl-to-LocalAI in flight
//   complete     - audio.json has segments
//   error        - audio.json contains an error blob
// ***************************************************
                    if (epName.equals("gettranscribestatus.fn")) {
                        if (bUserAuthenticated) {
                            String[] urlParts = fname.split("=");
                            if (urlParts.length >= 2) {
                                sMD5 = urlParts[1];
                            } else {
                                sMD5 = "";
                            }
                            if (sMD5 != null && sMD5.matches("[a-fA-F0-9]+")) {
                                String OS = System.getProperty("os.name").toLowerCase();
                                boolean isWin = OS.contains("win");
                                String projectsFolderPath = isWin ? "..\\" : (appendage + "../");
                                String outputfolderPath = isWin
                                    ? (projectsFolderPath + "\\rtserver\\streaming\\" + sMD5)
                                    : (projectsFolderPath + "rtserver/streaming/" + sMD5);

                                // SECURITY (#3721): folder-ACL on the md5 (parity with getfile.fn #3111).
                                // On denial, poison the path so the dir is "missing" -> status not_started.
                                if (md5FolderDenied(sMD5, sAuthUUID, bUserAuthenticated)) {
                                    pw("[acl] gettranscribestatus.fn denied md5=" + sMD5);
                                    outputfolderPath = outputfolderPath + "/__acl_denied__";
                                }

                                File streamDir = new File(outputfolderPath);
                                File audioAacFile = new File(outputfolderPath + "/audio.aac");
                                File audioJsonFile = new File(outputfolderPath + "/audio.json");
                                File logFile = new File(outputfolderPath + "/log.txt");

                                String status = "not_started";
                                String progressJson = "";

                                if (!streamDir.exists()) {
                                    status = "not_started";
                                } else if (audioJsonFile.exists() && audioJsonFile.length() > 0) {
                                    String content = loadFileStr(audioJsonFile);
                                    if (content != null && content.contains("\"error\"") && content.contains("\"code\"")) {
                                        status = "error";
                                        String errMsg = extractJsonStringField(content, "message");
                                        String errCode = extractJsonNumberField(content, "code");
                                        String escapedMsg = errMsg.replace("\\", "\\\\").replace("\"", "\\\"");
                                        progressJson = ",\"errorCode\":\"" + errCode + "\",\"errorMessage\":\"" + escapedMsg + "\"";
                                    } else if (content != null && content.contains("\"segments\"")) {
                                        status = "complete";
                                    } else {
                                        // Non-empty but doesn't match either pattern — treat as complete and let the
                                        // transcript fetcher figure it out. Avoids flagging valid-but-unusual JSON.
                                        status = "complete";
                                    }
                                } else if (audioAacFile.exists()) {
                                    // audio.aac extracted; audio.json missing or empty -> curl/whisper in flight.
                                    status = "transcribing";
                                } else {
                                    // streamDir exists, no audio.aac yet -> ffmpeg HLS in progress (or just starting).
                                    status = "encoding";
                                    // Best-effort progress: scan the tail of log.txt for the most recent
                                    // "time=HH:MM:SS.mm" emitted by ffmpeg, plus the source duration ffmpeg
                                    // prints at startup ("Duration: HH:MM:SS.mm,").
                                    if (logFile.exists()) {
                                        try {
                                            String log = loadFileStr(logFile);
                                            double currentSec = parseFfmpegTime(log, "time=");
                                            double totalSec = parseFfmpegTime(log, "Duration: ");
                                            if (totalSec > 0 && currentSec >= 0) {
                                                double frac = currentSec / totalSec;
                                                if (frac > 1.0) frac = 1.0;
                                                if (frac < 0.0) frac = 0.0;
                                                progressJson = ",\"progress\":" + String.format("%.4f", frac) +
                                                    ",\"currentSec\":" + String.format("%.1f", currentSec) +
                                                    ",\"totalSec\":" + String.format("%.1f", totalSec);
                                            }
                                        } catch (Exception ex) {
                                            // Don't fail the status call if log parsing breaks.
                                        }
                                    }
                                }

                                outFile.write(("{\"status\":\"" + status + "\"" + progressJson + "}").getBytes());
                            } else {
                                outFile.write("{\"status\":\"error\",\"errorMessage\":\"Invalid md5 parameter\"}".getBytes());
                            }
                        }
                    }

// ***************************************************
// getfolderperm.fn - Get folder permissions from .acl.hivebot file
// Returns JSON with permissions array, current user's permission, and inheritedFrom path
// Supports recursive parent lookup for inherited permissions with depth='*'
// ***************************************************
                    if (epName.equals("getfolderperm.fn")) {
                        if (bUserAuthenticated) {
                        p("   ***   -----getfolderperm.fn - sFolder: '" + sFolder + "'");

                        String decodedFolder = URLDecoder.decode(sFolder, "UTF-8");
                        p("decoded folder: " + decodedFolder);

                        // Get current user info
                        UserSession us = uuidmap.get(sAuthUUID);
                        String currentUser = null;
                        boolean isAdmin = false;
                        if (us != null) {
                            currentUser = us.getUsername();
                            UserCollection uc = UserCollection.getInstance();
                            User user = uc.getUsersByName(currentUser);
                            if (user != null && user.getRole().equals("admin")) {
                                isAdmin = true;
                            }
                        }
                        p("currentUser: " + currentUser + ", isAdmin: " + isAdmin);

                        // Get list of scan root folders to know when to stop recursive lookup
                        java.util.Set<String> scanRoots = new java.util.HashSet<>();
                        try {
                            File scanConfigFile = new File(appendage + "../scrubber/config/www-rtbackup.properties");
                            if (scanConfigFile.exists()) {
                                Properties scanProps = new Properties();
                                InputStream scanStream = new BufferedInputStream(new FileInputStream(scanConfigFile));
                                scanProps.load(scanStream);
                                scanStream.close();
                                String scanDirPath = scanProps.getProperty("scandir");
                                if (scanDirPath != null) {
                                    File scanFile = new File(appendage + scanDirPath);
                                    if (scanFile.exists()) {
                                        Properties scanDirProps = new Properties();
                                        InputStream scanDirStream = new BufferedInputStream(new FileInputStream(scanFile));
                                        scanDirProps.load(scanDirStream);
                                        scanDirStream.close();
                                        String scanDirs = scanDirProps.getProperty("scandir", "");
                                        for (String dir : scanDirs.split(";")) {
                                            if (!dir.isEmpty()) {
                                                String decodedDir = URLDecoder.decode(dir.trim(), "UTF-8");
                                                scanRoots.add(decodedDir);
                                                p("Scan root: " + decodedDir);
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (Exception e) {
                            p("Error loading scan roots: " + e.getMessage());
                        }

                        // Check if folder is a scan root
                        boolean isScanRoot = scanRoots.contains(decodedFolder);

                        // Build the path to .acl.hivebot file
                        String aclFilePath = decodedFolder + File.separator + ".acl.hivebot";
                        File aclFile = new File(aclFilePath);
                        p("ACL file path: " + aclFilePath);

                        StringBuilder jsonResult = new StringBuilder();
                        jsonResult.append("{");
                        jsonResult.append("\"permissions\":[");

                        String currentUserPermission = "none";
                        String inheritedFrom = null;
                        Properties aclProps = null;

                        // First, check if local ACL exists
                        if (aclFile.exists()) {
                            p("ACL file exists, reading...");
                            try {
                                aclProps = new Properties();
                                InputStream aclStream = new BufferedInputStream(new FileInputStream(aclFile));
                                aclProps.load(aclStream);
                                aclStream.close();
                            } catch (Exception e) {
                                p("Error reading ACL file: " + e.getMessage());
                                aclProps = null;
                            }
                        } else {
                            p("ACL file does not exist, checking parent folders...");
                            // Walk up parent directories looking for inherited permissions
                            File currentDir = new File(decodedFolder).getParentFile();
                            while (currentDir != null) {
                                String parentPath = currentDir.getAbsolutePath();
                                p("Checking parent: " + parentPath);

                                File parentAclFile = new File(parentPath + File.separator + ".acl.hivebot");
                                if (parentAclFile.exists()) {
                                    try {
                                        Properties parentProps = new Properties();
                                        InputStream parentStream = new BufferedInputStream(new FileInputStream(parentAclFile));
                                        parentProps.load(parentStream);
                                        parentStream.close();

                                        // Check if any user has '*' depth (recursive permission)
                                        // Only inherit permissions with '*' depth
                                        Properties inheritedProps = new Properties();
                                        boolean hasInheritablePerms = false;
                                        for (String username : parentProps.stringPropertyNames()) {
                                            String value = parentProps.getProperty(username, "");
                                            // Parse format: permission,depth (e.g., "rw,*" or "r,.")
                                            String[] parts = value.split(",");
                                            String permission = parts[0].trim();
                                            String depth = parts.length > 1 ? parts[1].trim() : ".";

                                            if ("*".equals(depth)) {
                                                // This permission is inheritable
                                                inheritedProps.setProperty(username, value);
                                                hasInheritablePerms = true;
                                                p("Found inheritable permission: " + username + "=" + value);
                                            }
                                        }

                                        if (hasInheritablePerms) {
                                            aclProps = inheritedProps;
                                            inheritedFrom = parentPath;
                                            p("Inheriting permissions from: " + parentPath);
                                            break;
                                        }
                                    } catch (Exception e) {
                                        p("Error reading parent ACL file: " + e.getMessage());
                                    }
                                }

                                // Stop at scan root
                                if (scanRoots.contains(parentPath)) {
                                    p("Reached scan root, stopping lookup: " + parentPath);
                                    break;
                                }

                                currentDir = currentDir.getParentFile();
                            }
                        }

                        // Build the JSON response from permissions
                        if (aclProps != null && !aclProps.isEmpty()) {
                            boolean firstPerm = true;
                            for (String username : aclProps.stringPropertyNames()) {
                                String value = aclProps.getProperty(username, "none");
                                // Parse format: permission,depth (e.g., "rw,*" or "r,." or just "rw")
                                String[] parts = value.split(",");
                                String permission = parts[0].trim();
                                String depth = parts.length > 1 ? parts[1].trim() : ".";

                                if (!firstPerm) {
                                    jsonResult.append(",");
                                }
                                firstPerm = false;

                                jsonResult.append("{");
                                jsonResult.append("\"username\":\"").append(username).append("\",");
                                jsonResult.append("\"permission\":\"").append(permission).append("\",");
                                jsonResult.append("\"depth\":\"").append(depth).append("\"");
                                jsonResult.append("}");

                                // Check if this is the current user's permission
                                if (currentUser != null && username.equals(currentUser)) {
                                    currentUserPermission = permission;
                                }
                            }
                        }

                        // Admin always has rw access
                        if (isAdmin) {
                            currentUserPermission = "rw";
                        }

                        jsonResult.append("],");
                        jsonResult.append("\"currentUserPermission\":\"").append(currentUserPermission).append("\",");
                        jsonResult.append("\"inheritedFrom\":").append(inheritedFrom != null ? "\"" + inheritedFrom + "\"" : "null");
                        jsonResult.append("}");

                        String result = jsonResult.toString();
                        p("getfolderperm.fn result: " + result);
                        outFile.write(result.getBytes("UTF-8"));
                        outFile.close();
                        } // end bUserAuthenticated getfolderperm
                    }

// ***************************************************
// setfolderperm.fn - Save folder permissions to .acl.hivebot file
// Requires admin role. Accepts permissions as URL parameter (JSON array)
// Format: ?sFolder=path&permissions=[{"username":"user1","permission":"rw","depth":"*"},...]
// Depth: "." = current folder only, "*" = recursive (applies to subfolders)
// ***************************************************
                    if (epName.equals("setfolderperm.fn")) {
                        p("   ***   -----setfolderperm.fn - sFolder: '" + sFolder + "'");
                        p("   ***   permissions: '" + sPermissions + "'");

                        String resultMsg = setFolderPermJson(sFolder, sPermissions, sAuthUUID);   // out of line: 64KB limit

                        outFile.write(resultMsg.getBytes("UTF-8"));
                        outFile.close();
                    }

// ***************************************************
// setfolder-json.fn - Save scan folder paths to scan1.txt
// Requires admin role. Accepts scandir parameter with URL-encoded semicolon-separated paths.
// Format: ?scandir=%2FVolumes%2FMac%20HD%2FUsers%2F;%2FVolumes%2FMac%20HD%2FPictures%2F
// ***************************************************
                    if (epName.equals("setfolder-json.fn")) {
                        p("   ***   -----setfolder-json.fn");

                        // Get current user info - only admins can set scan folders
                        UserSession us = uuidmap.get(sAuthUUID);
                        String currentUser = null;
                        boolean isAdmin = false;
                        if (us != null) {
                            currentUser = us.getUsername();
                            UserCollection uc = UserCollection.getInstance();
                            User user = uc.getUsersByName(currentUser);
                            if (user != null && user.getRole().equals("admin")) {
                                isAdmin = true;
                            }
                        }
                        p("currentUser: " + currentUser + ", isAdmin: " + isAdmin);

                        String resultMsg;
                        if (!isAdmin) {
                            resultMsg = "{\"success\":false,\"error\":\"Permission denied. Admin role required.\"}";
                            p("setfolder-json.fn: permission denied - not admin");
                        } else if (sFolder == null || sFolder.isEmpty()) {
                            resultMsg = "{\"success\":false,\"error\":\"No scandir data provided.\"}";
                            p("setfolder-json.fn: no scandir data");
                        } else {
                            try {
                                // sFolder contains the URL-encoded semicolon-separated paths
                                String scanDirValue = sFolder;
                                p("setfolder-json.fn: scandir value = " + scanDirValue);

                                // Validate each path exists and is a directory
                                String decoded = URLDecoder.decode(scanDirValue, "UTF-8");
                                String[] paths = decoded.split(";");
                                StringBuilder validPaths = new StringBuilder();
                                boolean first = true;
                                for (String path : paths) {
                                    if (path.trim().isEmpty()) continue;
                                    File dir = new File(path.trim());
                                    if (!dir.exists() || !dir.isDirectory()) {
                                        p("setfolder-json.fn: invalid path: " + path);
                                        continue;
                                    }
                                    if (!first) validPaths.append(";");
                                    validPaths.append(URLEncoder.encode(path.trim(), "UTF-8").replaceAll("\\+", "%20"));
                                    first = false;
                                }

                                if (validPaths.length() == 0) {
                                    resultMsg = "{\"success\":false,\"error\":\"No valid folder paths provided.\"}";
                                    p("setfolder-json.fn: no valid paths");
                                } else {
                                    // Resolve scan1.txt path from www-rtbackup.properties
                                    File rtbackup = new File(appendage + "../scrubber/config/www-rtbackup.properties");
                                    if (rtbackup.exists()) {
                                        Properties props = new Properties();
                                        InputStream isscan = new BufferedInputStream(new FileInputStream(rtbackup));
                                        props.load(isscan);
                                        isscan.close();
                                        String scanFilePath = props.getProperty("scandir");
                                        p("setfolder-json.fn: scanFilePath = " + scanFilePath);

                                        if (scanFilePath != null && !scanFilePath.isEmpty()) {
                                            File scanFile = new File(appendage + scanFilePath);
                                            if (scanFile.exists()) {
                                                int nRes = UpdateConfig("scandir", validPaths.toString(), appendage + scanFilePath);
                                                p("setfolder-json.fn: UpdateConfig result = " + nRes);
                                                resultMsg = "{\"success\":true}";
                                            } else {
                                                resultMsg = "{\"success\":false,\"error\":\"Scan config file not found: " + scanFilePath + "\"}";
                                            }
                                        } else {
                                            resultMsg = "{\"success\":false,\"error\":\"scandir property not found in rtbackup config.\"}";
                                        }
                                    } else {
                                        resultMsg = "{\"success\":false,\"error\":\"rtbackup config file not found.\"}";
                                    }
                                }
                            } catch (Exception e) {
                                p("setfolder-json.fn error: " + e.getMessage());
                                e.printStackTrace();
                                resultMsg = "{\"success\":false,\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}";
                            }
                        }

                        outFile.write(resultMsg.getBytes("UTF-8"));
                        outFile.close();
                    }

// setfiletypes-json.fn - uiv5 Admin "File types" tab: save selection + add/remove admin-added types (admin only)
// GET (the 8081 POST path is the legacy upload handler) + required "X-Alt-Request: 1" header as the CSRF guard:
// a cross-site page cannot send a custom header without a CORS preflight, and the header is not allowed.
                    if (epName.equals("setfiletypes-json.fn")) {
                        String ftResultMsg;
                        net.minidev.json.JSONObject ftRes = new net.minidev.json.JSONObject();
                        if (!isRequestAdmin(sAuthUUID, bUserAuthenticated)) {
                            ftRes.put("success", false);
                            ftRes.put("error", "Permission denied. Admin role required.");
                            p("setfiletypes-json.fn: permission denied - not admin");
                        } else if (!bAltRequestHeader) {
                            ftRes.put("success", false);
                            ftRes.put("error", "missing X-Alt-Request header");
                            pw("setfiletypes-json.fn: rejected - missing X-Alt-Request header (possible CSRF)");
                        } else {
                            try {
                                Object ftParsed = net.minidev.json.JSONValue.parse(sFileTypesPayload);
                                if (!(ftParsed instanceof net.minidev.json.JSONObject)) {
                                    throw new utils.FileTypesConfig.SaveException(400, "missing or invalid ftpayload", null);
                                }
                                net.minidev.json.JSONObject ftReq = (net.minidev.json.JSONObject) ftParsed;
                                java.util.List<String> ftSel = new java.util.ArrayList<String>();
                                java.util.List<String> ftRem = new java.util.ArrayList<String>();
                                java.util.List<utils.FileTypesConfig.NewType> ftAdd = new java.util.ArrayList<utils.FileTypesConfig.NewType>();
                                if (ftReq.get("selected") instanceof java.util.List) for (Object ftO : (java.util.List<?>) ftReq.get("selected")) ftSel.add(String.valueOf(ftO));
                                if (ftReq.get("remove") instanceof java.util.List) for (Object ftO : (java.util.List<?>) ftReq.get("remove")) ftRem.add(String.valueOf(ftO));
                                if (ftReq.get("add") instanceof java.util.List) {
                                    for (Object ftO : (java.util.List<?>) ftReq.get("add")) {
                                        if (!(ftO instanceof java.util.Map)) throw new utils.FileTypesConfig.SaveException(400, "invalid add entry", null);
                                        java.util.Map<?,?> ftM = (java.util.Map<?,?>) ftO;
                                        ftAdd.add(new utils.FileTypesConfig.NewType(String.valueOf(ftM.get("ext")),
                                                ftM.get("description") == null ? "" : String.valueOf(ftM.get("description")),
                                                ftM.get("group") == null ? "others" : String.valueOf(ftM.get("group"))));
                                    }
                                }
                                String ftVer = ftReq.get("version") == null ? null : String.valueOf(ftReq.get("version"));
                                UserSession ftUs = uuidmap.get(sAuthUUID);
                                utils.FileTypesConfig ftAfter = utils.FileTypesConfig.save(utils.FileTypesConfig.defaultConfigDir(),
                                        ftSel, ftAdd, ftRem, ftVer, ftUs == null ? "?" : ftUs.getUsername());
                                ftRes = ftAfter.saveResultJson();
                            } catch (utils.FileTypesConfig.SaveException ftEx) {
                                ftRes.put("success", false);
                                ftRes.put("status", ftEx.status);
                                ftRes.put("error", ftEx.getMessage());
                                if (ftEx.currentVersion != null) ftRes.put("version", ftEx.currentVersion);
                                p("setfiletypes-json.fn: rejected " + ftEx.status + " " + ftEx.getMessage());
                            } catch (Exception ftEx) {
                                pw("setfiletypes-json.fn error: " + ftEx);
                                ftRes.put("success", false);
                                ftRes.put("status", 500);
                                ftRes.put("error", String.valueOf(ftEx.getMessage()));
                            }
                        }
                        ftResultMsg = ftRes.toJSONString();
                        outFile.write(ftResultMsg.getBytes("UTF-8"));
                        outFile.close();
                    }

// getfiletypes-json.fn - uiv5 Admin "File types" tab: catalog + selection (admin only)
// See internal/PROJECT_TAB_ADMIN_FILETYPES.md and utils.FileTypesConfig.
                    // #3742 Admin > Activity endpoints (admin only; the work is in secEndpoint, for the 64KB limit)
                    if (SEC_ENDPOINTS.contains(epName) && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate
                        outFile.write(secEndpoint(epName, bAltRequestHeader).getBytes("UTF-8"));
                        outFile.close();
                    }

                    if (epName.equals("getfiletypes-json.fn")) {
                        String ftResultMsg;
                        if (!isRequestAdmin(sAuthUUID, bUserAuthenticated)) {
                            ftResultMsg = "{\"success\":false,\"error\":\"Permission denied. Admin role required.\"}";
                            p("getfiletypes-json.fn: permission denied - not admin");
                        } else {
                            try {
                                ftResultMsg = utils.FileTypesConfig.load().toJson().toJSONString();
                            } catch (Exception ftEx) {
                                pw("getfiletypes-json.fn error: " + ftEx.getMessage());
                                net.minidev.json.JSONObject ftErr = new net.minidev.json.JSONObject();
                                ftErr.put("success", false);
                                ftErr.put("error", String.valueOf(ftEx.getMessage()));
                                ftResultMsg = ftErr.toJSONString();
                            }
                        }
                        outFile.write(ftResultMsg.getBytes("UTF-8"));
                        outFile.close();
                    }

                    if (epName.equals("getfolders.fn")) {
                        if (bUserAuthenticated) {
                        p("   ***   -----getfolders.fn - sFolder: '" + sFolder+ "'");
                        p("   ***   bUserAuthenticated          : " + bUserAuthenticated);
                        p("   ***   bMobile                     : " + bMobile);
                        p("   ***   scanTreeVariant             : " + scanTreeVariant);
                        p("   ***   scanTreeMode                : " + scanTreeMode);


                        sFolder= URLDecoder.decode(sFolder,"UTF-8");
                        // SECURITY (#3137): this legacy listing had no scan-root containment, so any
                        // authenticated user could enumerate any directory on the host. Require the
                        // path to be inside the allowed dirs (scan roots / web root) and readable per
                        // the folder ACL; the volume-root ("units") listing is admin-only.
                        boolean gfAdmin = isRequestAdmin(sAuthUUID, bUserAuthenticated);
                        // admin path bypass is scoped to the folder-picker browse flag (CLAUDE.md:
                        // never unconditional) — without it admins get the normal containment check.
                        boolean gfAdminBrowse = gfAdmin && "browse".equalsIgnoreCase(sFolderSel);
                        boolean gfAllowed;
                        if ("units".equals(sFolder)) {
                            gfAllowed = gfAdmin;
                        } else {
                            UserSession usGf = uuidmap.get(sAuthUUID);
                            String gfUser = (usGf != null) ? usGf.getUsername() : null;
                            gfAllowed = sFolder != null && (gfAdminBrowse || (isPathWithinAllowedDirs(sFolder)
                                        && userCanReadFolder(sFolder, gfUser, gfAdmin)));
                        }
                        if (!gfAllowed) {
                            pw("[getfolders.fn] SECURITY: denied listing " + sFolder);
                            sec(secAuthed ? "acl_denied" : "get_refused", secPath, 403);
                            outFile.write("<ul class='jqueryFileTree' style='display: none;'></ul>".getBytes());
                            outFile.close();
                        } else
                        if(sFolder!=null && !sFolder.equals("units")){
                            String result="<ul class='jqueryFileTree' style='display: none;'>";
                            boolean selParent=sFolderSel!=null && sFolderSel.equalsIgnoreCase("on");
                            File folder = new File(sFolder);
                            boolean notScanned=true;

                            CacheMetadataWeb.getInstance().initAutoScan(sFolder,scanTreeVelocity, scanTreeVariant, scanTreeMode,bWindowsServer);

                            if(folder.isDirectory() && folder.exists() && folder.listFiles()!=null)
                                synchronized(CacheMetadataWeb.getInstance().getScanMap()){
                                    File[] filesRoot=null;
                                    String[] filesRootString=null;
                                    if(scanTreeVariant==1 && scanTreeMode==0){
                                        filesRootString= FolderUtils.GetOSWinFoldersAsStringArray(folder.getAbsolutePath(),false);
                                    }else if(scanTreeVariant==1 && scanTreeMode==2){
                                        filesRootString= FolderUtils.GetOSWinFoldersAsStringArrayFilter(folder.getAbsolutePath(),false);
                                    }else{
                                        filesRoot=folder.listFiles();
                                    }

                                    if(scanTreeVariant==1){
                                        ///
                                        p("scantreevariant 1");
                                        for(String fn:filesRootString) {
                                            try{

                                                int folders=0;
                                                String fileName=replaceSpecialCharacters(fn.substring(fn.lastIndexOf("\\")+1));

                                                //folders= FolderUtils.GetOSWinFoldersAsStringArray(fn,true).length;
                                                String path=fn;
                                                if(!path.endsWith(File.separator)){
                                                    path+=File.separator;
                                                }
                                                String pathDec=path;
                                                path= URLEncoder.encode(path,"UTF-8").replaceAll("\\+","%20");

                                                result+="<script type='text/javascript'>addMetadataObject($.parseJSON('{\"Path\":\""+path+"\",\"Recursive\":\"0\",\"Renderizado\":\"0\",\"Folders\":\""+folders+"\",\"Metadatos\":[] }'));</script>";


                                                result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory subfolderscollapsed'>" ;

                                                result+= "<input type='checkbox' style='display: inline;' onmouseover='displayMetadata(this);' onmouseout='disposeMetadata();' pathParent='"+URLEncoder.encode(sFolder,"UTF-8").replaceAll("\\+","%20")+"' path='"+path+"' ck=10 onchange='clearSelectedPath(this);' "+((selParent && ! blackList.containsKey(pathDec))?"checked":"")+" />"+
                                                        " <a style='display: inline;' onmouseover='displayMetadata(this);' onclick='"+( scanTreeMode==2? "InitScan(\""+path+"\");":"")+"' onmouseout='disposeMetadata(this);' path='"+path+"'  id='a"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"'  href='#' rel='"+path+"'>"+
                                                        fileName +"</a>"+(CacheMetadataWeb.getInstance().isCheckScanMode(sFolder,scanTreeMode,bWindows) ? "<img id='sc"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' src='ajax-loader.gif' style='display:inline-block;'/>":"");
                                         /*if(selParent && ! blackList.containsKey(pathDec)){
                                            //Padre seleccionado para scan e hijo no está en blacklist, ej: folder nuevo
                                             result+="<script type='text/javascript'>"
                                                     + "if(blMap.indexOf('"+path+"')==-1)dirMap.push('"+path+"');</script>";
                                        }//Demas casos en los que está en blacklist ya esta considerado al inicializar la lista de blacklist
                                        */
                                                result+="</li>";



                                            }catch(Throwable th){
                                                th.printStackTrace();
                                            }
                                        }
                                    } else {
                                        p("scantreevariant - other");

                                        for(File fn: filesRoot){
                                            //Caso unix y linux se filtran los directorios Vomunes(Mac) y media(Unix) para que no se pueda seleccionar
                                            //en dos unidades distintas porque el / es una unidad y lus subdirectorios de Volumes y Medios son otras unidades
                                            if(scanTreeVariant==1 ||(fn.listFiles()!=null && fn.isDirectory() && !fn.getAbsolutePath().equalsIgnoreCase("/Volumes") && !fn.getAbsolutePath().equalsIgnoreCase("/media"))){
                                                String pathEnc=fn.getAbsolutePath();
                                                if(!pathEnc.endsWith(File.separator)){
                                                    pathEnc+=File.separator;
                                                }
                                                pathEnc =URLEncoder.encode(pathEnc, "UTF-8").replaceAll("\\+","%20");


                                                if(CacheMetadataWeb.getInstance().getScanMap().containsKey(pathEnc)){
                                                    notScanned=false;

                                                    FolderMetaData meta=CacheMetadataWeb.getInstance().getScanMap().get(pathEnc);
                                                    int folders= meta.getFolders();
                                                    String path=fn.getAbsolutePath();
                                                    if(!path.endsWith(File.separator)){
                                                        path+=File.separator;
                                                    }
                                                    String pathDec=path;
                                                    path= URLEncoder.encode(path,"UTF-8").replaceAll("\\+","%20");

                                                    File fileExt=new File(appendage + "../scrubber/config/FileExtensions_All.txt");
                                                    BufferedReader reader=new BufferedReader(new FileReader(fileExt));
                                                    String s=reader.readLine();
                                                    StringBuilder objectMetadata=new StringBuilder("");
                                                    boolean br=false;
                                                    boolean br2=false;

                                                    result+="<script type='text/javascript'>addMetadataObjectR($.parseJSON('{\"Path\":\""+path+"\",\"Recursive\":\"1\",\"Renderizado\":\"1\",\"Folders\":\""+folders+"\",\"Metadatos\":[] }'));</script>";
                                                    int fileSec=0;
                                                    int secWithFiles=0;
                                                    String secTxt="";
                                                    String secAux="";
                                                    while( s!=null && s.split(",").length>0)
                                                    {
                                                        if(s.split(",")[0].equals("@")){
                                                            if(br) objectMetadata.append("]}'));  ");
                                                            objectMetadata.append("addMetadata('"+path+"',$.parseJSON('{\"Sec\":\""+s.split(",")[1]+"\",\"Exts\":[");
                                                            br2=false;
                                                            if(fileSec>0){
                                                                ++secWithFiles;
                                                                secTxt=secAux;
                                                            }
                                                            secAux=s.split(",")[2];
                                                            fileSec=0;
                                                        }else if(s.split(",").length>1){
                                                            int countFiles=0;
                                                            String ext=s.split(",")[0];
                                                            if(meta.getMetadata().containsKey(ext)){
                                                                countFiles+=meta.getMetadata().get(ext).getCount();
                                                            }else{
                                                                String g="";
                                                            }
                                                            fileSec+=countFiles;
                                                            if(br2)objectMetadata.append(",");
                                                            br2=true;
                                                            objectMetadata.append("{\"Ext\":\""+s.split(",")[0]+"\",\"Dsc\":\""+s.split(",")[1]+"\",\"Count\":\""+countFiles+"\"}");
                                                        }




                                                        br=true;
                                                        s=reader.readLine();

                                                    }
                                                    reader.close();
                                                    objectMetadata.append("]}'));");

                                                    result+= "<script>"+objectMetadata.toString()+"</script>";
                                                    if(fileSec>0){
                                                        ++secWithFiles;
                                                        secTxt=secAux;
                                                    }
                                                    if(secWithFiles>1){
                                                        secTxt="varios";
                                                    }

                                                    if(secWithFiles>0){
                                                        result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory subfolderscollapsed"+secTxt+(folders>0?"":"_ss")+"'>" ;
                                                    } else
                                                    if(folders==0){
                                                        result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory collapsed'>" ;
                                                    }else{
                                                        result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory subfolderscollapsed'>" ;
                                                    }
                                                    result+= "<input type='checkbox' style='display: inline;' onmouseover='displayMetadata(this);' onmouseout='disposeMetadata();' pathParent='"+URLEncoder.encode(sFolder,"UTF-8").replaceAll("\\+","%20")+"' path='"+path+"' ck=10 onchange='clearSelectedPath(this);' "+((selParent && ! blackList.containsKey(pathDec))?"checked":"")+" />"+
                                                            " <a id='a"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' style='display: inline;' onmouseover='displayMetadata(this);' onmouseout='disposeMetadata(this);' path='"+path+"' href='#' rel='"+path+"'>"+
                                                            replaceSpecialCharacters(fn.getName()) +"</a>";
                                               /*if(selParent && ! blackList.containsKey(pathDec)){
                                                   //Padre seleccionado para scan e hijo no está en blacklist, ej: folder nuevo
                                                    result+="<script type='text/javascript'>"
                                                            + "if(blMap.indexOf('"+path+"')==-1)dirMap.push('"+path+"');</script>";
                                               }//Demas casos en los que está en blacklist ya esta considerado al inicializar la lista de blacklist
                                               */
                                                    result+="</li>";
                                                }
                                                else{
                                                    try{



                                                        if(scanTreeVariant==1||( fn.isDirectory() && !fn.getAbsolutePath().equalsIgnoreCase("/Volumes") && !fn.getAbsolutePath().equalsIgnoreCase("/media"))){
                                                            p("   ***   entered here...");
                                                            int folders=0;
                                                            try{
                                                                File[] files=null;

                                                                if(scanTreeVariant==1 && scanTreeMode==0){
                                                                    folders= FolderUtils.GetOSWinFoldersAsStringArray(fn.getAbsolutePath(),true).length;
                                                                }else if(scanTreeVariant==1 && scanTreeMode==0){
                                                                    folders= FolderUtils.GetOSWinFoldersAsStringArrayFilter(fn.getAbsolutePath(),true).length;
                                                                }else{
                                                                    files=fn.listFiles();
                                                                }

                                                                if(scanTreeVariant==0){
                                                                    for(File fol:files){
                                                                        if(fol.isDirectory()){
                                                                            folders++;
                                                                            if(scanTreeMode==0 ){
                                                                                break;
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                            }catch(Throwable th){
                                                                th.printStackTrace();
                                                            }
                                                            String path=fn.getAbsolutePath();
                                                            if(!path.endsWith(File.separator)){
                                                                path+=File.separator;
                                                            }
                                                            String pathDec=path;
                                                            path= URLEncoder.encode(path,"UTF-8").replaceAll("\\+","%20");
                                                            boolean br=false;
                                                            boolean br2=false;
                                                            int fileSec=0;
                                                            int secWithFiles=0;
                                                            String secTxt="";
                                                            String secAux="";
                                                            result+="<script type='text/javascript'>addMetadataObject($.parseJSON('{\"Path\":\""+path+"\",\"Recursive\":\"0\",\"Renderizado\":\"0\",\"Folders\":\""+folders+"\",\"Metadatos\":[] }'));</script>";

                                                            //Si no está apagado el scan o está en modo inteligente
                                                            if(scanTreeMode!=0 && scanTreeMode!=2){
                                                                File fileExt=new File(appendage + "../scrubber/config/FileExtensions_All.txt");
                                                                BufferedReader reader=new BufferedReader(new FileReader(fileExt));
                                                                String s=reader.readLine();
                                                                StringBuilder objectMetadata=new StringBuilder("");


                                                                while( s!=null && s.split(",").length>0)
                                                                {
                                                                    if(s.split(",")[0].equals("@")){
                                                                        if(br) objectMetadata.append("]}'));  ");
                                                                        objectMetadata.append("addMetadata('"+path+"',$.parseJSON('{\"Sec\":\""+s.split(",")[1]+"\",\"Exts\":[");
                                                                        br2=false;
                                                                        if(fileSec>0){
                                                                            ++secWithFiles;
                                                                            secTxt=secAux;
                                                                        }
                                                                        secAux=s.split(",")[2];
                                                                        fileSec=0;
                                                                    }else if(s.split(",").length>1){
                                                                        int countFiles=0;
                                                                        final String ext=s.split(",")[0];
                                                                        try{
                                                                            for(File fnIn:fn.listFiles()){
                                                                                if( fnIn.getName().toLowerCase().endsWith(ext) ){
                                                                                    countFiles++;
                                                                                }

                                                                            }
                                                                            fileSec+=countFiles;
                                                                        }catch(Throwable th){
                                                                            th.printStackTrace();
                                                                        }
                                                                        if(br2)objectMetadata.append(",");
                                                                        br2=true;
                                                                        objectMetadata.append("{\"Ext\":\""+s.split(",")[0]+"\",\"Dsc\":\""+s.split(",")[1]+"\",\"Count\":\""+countFiles+"\"}");
                                                                    }




                                                                    br=true;
                                                                    s=reader.readLine();

                                                                }
                                                                reader.close();
                                                                objectMetadata.append("]}'));");

                                                                result+= "<script>"+objectMetadata.toString()+"</script>";
                                                            }
                                                            if(fileSec>0){
                                                                ++secWithFiles;
                                                                secTxt=secAux;
                                                            }
                                                            if(secWithFiles>1){
                                                                secTxt="varios";
                                                            }

                                                            if(secWithFiles>0){
                                                                result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory subfolderscollapsed"+secTxt+(folders>0?"":"_ss")+"'>" ;
                                                            } else
                                                            if(folders==0){
                                                                result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory collapsed'>" ;
                                                            }else{
                                                                result+="<li id='li"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' class='directory subfolderscollapsed'>" ;
                                                            }
                                                            result+= "<input type='checkbox' style='display: inline;' onmouseover='displayMetadata(this);' onmouseout='disposeMetadata();' pathParent='"+URLEncoder.encode(sFolder,"UTF-8").replaceAll("\\+","%20")+"' path='"+path+"' ck=10 onchange='clearSelectedPath(this);' "+((selParent && ! blackList.containsKey(pathDec))?"checked":"")+" />"+
                                                                    " <a style='display: inline;' onmouseover='displayMetadata(this);' onclick='"+( scanTreeMode==2? "InitScan(\""+path+"\");":"")+"' onmouseout='disposeMetadata(this);' path='"+path+"'  id='a"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"'  href='#' rel='"+path+"'>"+
                                                                    replaceSpecialCharacters(fn.getName()) +"</a>"+(CacheMetadataWeb.getInstance().isCheckScanMode(sFolder,scanTreeMode,bWindows) ? "<img id='sc"+path.replaceAll("%", "_").replaceAll("\\+", "_")+"' src='ajax-loader.gif' style='display:inline-block;'/>":"");
                                                       /*if(selParent && ! blackList.containsKey(pathDec)){
                                                           //Padre seleccionado para scan e hijo no está en blacklist, ej: folder nuevo
                                                            result+="<script type='text/javascript'>"
                                                                    + "if(blMap.indexOf('"+path+"')==-1)dirMap.push('"+path+"');</script>";
                                                       }//Demas casos en los que está en blacklist ya esta considerado al inicializar la lista de blacklist
                                                       */
                                                            result+="</li>";
                                                        }


                                                    }catch(Throwable th){
                                                        th.printStackTrace();
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    result = result +  "</ul>";
                                    outFile.write(result.getBytes());


                                }
                            p("FIN getfolders.fn: "+result);
                        } else{
                            //Retorna unidades
                            //Cargo lista black list
                            blackList.clear();
                            BufferedReader reader=new BufferedReader(new FileReader(appendage + "../scrubber/config/blacklist.txt"));
                            String s=reader.readLine();
                            while(s!=null){
                                blackList.put(s,s);
                                s=reader.readLine();
                            }
                            reader.close();
                            String  result="[";
                            if(bWindowsServer){

                                boolean coma=false;

                                for(File f:File.listRoots()){
                                    if(coma) result+=",";
                                    result+="\""+f.getAbsolutePath()+"\\\"";
                                    coma=true;
                                }

                            }else{
                                //Linux Unix root /
                                //result+="\"/\"";
                                boolean firstDrive = true;
                                File volumes=new File("/Volumes/");
                                if(volumes.exists()){
                                    for(File f:volumes.listFiles()){
                                        if(f.isDirectory()){
                                            result+= (firstDrive ? "\"" : ",\"")+f.getAbsolutePath()+"\"";
                                            if (firstDrive) { firstDrive = false; }
                                        }
                                    }
                                }

                                File media=new File("/media/");
                                if(media.exists()){
                                    for(File f:media.listFiles()){
                                        if(f.isDirectory()){
                                            result+=(firstDrive ? "\"" : ",\"")+f.getAbsolutePath()+"\"";
                                            if (firstDrive) { firstDrive = false; }
                                        }
                                    }
                                }
                            }

                            result+="]";
                            outFile.write(result.getBytes());
                            p("FIN getfolders.fn: "+result);
                        }
                        outFile.close();
                        } // end bUserAuthenticated getfolders
                    }


// ***************************************************
// openfolder.htm
// ***************************************************
                    if (epName.equals("openfolder.htm") || epName.equals("openfolder.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3728): legacy, leaks LAN IP + path; admin only
                        if (sFoo2.equals("")) {
                            sFoo2 = sFileType;
                            p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                        }


                        try {
                            String ClientIP = s.getInetAddress().getHostAddress();
                            p("@@@ClientIP=" + ClientIP);
                            p("LocalIP1=" + LocalIP);
                            if (ClientIP == null) {
                                InetAddress clientIP = NetUtils.getLocalAddressNonLoopback(Integer.toString(port));
                                String LocalIP = "127.0.0.1";
                                if (clientIP != null) {
                                    LocalIP = clientIP.getHostAddress();
                                }
                                p("LocalIP2=" + LocalIP);
                            }
                            p("INICIO REDIR a openfolder, sNamer="+sNamer+",sFileName="+sFileName);

                            bRedirectBulker = true;
                            sRedirectBulkerURL = wf.echoOpenFolderh2(sNamer, sFileName, sFoo2, LocalIP, Integer.toString(port), bCloudHosted, ClientIP, dbmode);
                            if(sRedirectBulkerURL==null || sRedirectBulkerURL.trim().length()==0 || sRedirectBulkerURL.endsWith("ERROR")){
                                sRedirectBulkerURL="msg_filenotfound.html";
                            }
                            p("FIN REDIR a openfolder: "+sRedirectBulkerURL);
                            outFile.close();
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        //get server IP address
                        } // end bUserAuthenticated openfolder
                    }


// ***************************************************
// sendfile.htm
// ***************************************************
                    if (epName.equals("sendfile.htm") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (#3130); admin only (#3728)
                        if (sFoo2.equals("")) {
                            sFoo2 = sFileType;
                            p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                        }

                        String ClientIP = s.getInetAddress().getHostAddress();
                        p("ClientIP=" + ClientIP);
                        p("LocalIP1=" + LocalIP);

                        //get server IP address
                        InetAddress clientIP = NetUtils.getLocalAddressNonLoopback(Integer.toString(port));
                        String LocalIP = "127.0.0.1";
                        if (clientIP != null) {
                            LocalIP = clientIP.getHostAddress();
                        }
                        p("LocalIP2=" + LocalIP);

                        p("INICIO REDIR a sendfile.htm, sNamer="+sNamer+",sFileName="+sFileName);

                        bRedirectBulker = true;
                        sRedirectBulkerURL = wf.echoSendh2(sNamer, sFileName, sFoo2, LocalIP, Integer.toString(port), bCloudHosted, ClientIP);
                        if(sRedirectBulkerURL==null || sRedirectBulkerURL.trim().length()==0 || sRedirectBulkerURL.endsWith("ERROR")){
                            sRedirectBulkerURL="msg_filenotfound.html";
                        }
                        p("FIN REDIR a sendfile.htm: "+sRedirectBulkerURL);
                    }


// ***************************************************
// openfile.fn
// ***************************************************
                    if (epName.equals("openfile.fn")) {
                        // SECURITY (#3724): this launches `open`/`explorer` on the server host for an
                        // indexed file — on Windows that is RCE via an uploaded .exe. Not used by uiv5.
                        // Require admin + X-Alt-Request so a session alone (or a CSRF GET) cannot trigger it.
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated) && bAltRequestHeader){
                            if (sFoo2.equals("")) {
                                sFoo2 = sFileType;
                                p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                            }

                            try {
                                String ClientIP = s.getInetAddress().getHostAddress();
                                p("ClientIP=" + ClientIP);
                                p("LocalIP1=" + LocalIP);

                                if (ClientIP == null) {
                                    //get server IP address
                                    InetAddress clientIP = NetUtils.getLocalAddressNonLoopback(Integer.toString(port));
                                    String LocalIP = "127.0.0.1";
                                    if (clientIP != null) {
                                        LocalIP = clientIP.getHostAddress();
                                    }
                                    p("LocalIP2=" + LocalIP);
                                }

                                p("INICIO openfile.fn, sNamer="+sNamer+" sFileName="+sFileName + " sFileType=" + sFileType);
                                String sPath = wf.openfile_mobile(sNamer, sFileName, sMD5, LocalIP, sPort, bCloudHosted, ClientIP, dbmode);

                                if (sPath.length() > 0) {
                                    p("Local copy found in Server!");
                                } else {
                                    p("Local copy NOT found in Server. Retrieving file...");
                                    String urlgetfile = wf.getfile_mobile(sNamer, sFileName, sFoo2, LocalIP, Integer.toString(port), bCloudHosted, ClientIP, dbmode);
                                    if (!urlgetfile.equals("ERROR")) {
                                        String sTmpFileName = "tmp/" + sNamer + "." + sFileType;
                                        File fh = new File("tmp/");
                                        fh.mkdirs();

                                        int gf = NetUtils.getfile(urlgetfile, sTmpFileName, 3, 500, 10000);
                                        p("res getfile = " + gf);
                                        File fh2 = new File(sTmpFileName);
                                        sPath = fh2.getCanonicalPath();
                                    }
                                }
                                p("openfile.fn, sPath= '"+sPath + "'");
                                boolean bres = openFile(sPath, bWindows, "1", bLinux);
                                outFile.write("openfile.fn".getBytes());
                                outFile.close();

                            } catch (Exception e) {
                                e.printStackTrace();
                            }

                        }
                    }
// ***************************************************
// openfile.htm
// ***************************************************
                    if (epName.equals("openfile.htm") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (#3130); admin only (#3728)
                        if (sFoo2.equals("")) {
                            sFoo2 = sFileType;
                            p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                        }

                        String ClientIP = s.getInetAddress().getHostAddress();
                        p("ClientIP=" + ClientIP);
                        p("LocalIP1=" + LocalIP);

                        //get server IP address
                        InetAddress clientIP = NetUtils.getLocalAddressNonLoopback(Integer.toString(port));
                        String LocalIP = "127.0.0.1";
                        if (clientIP != null) {
                            LocalIP = clientIP.getHostAddress();
                        }
                        p("LocalIP2=" + LocalIP);

                        p("INICIO REDIR a openfile.htm, sNamer="+sNamer+",sFileName="+sFileName);

                        bRedirectBulker = true;
                        sRedirectBulkerURL = wf.echoOpenh2(sNamer, sFileName, sFoo2, LocalIP, Integer.toString(port), bCloudHosted, ClientIP, dbmode);
                        if(sRedirectBulkerURL==null || sRedirectBulkerURL.trim().length()==0 || sRedirectBulkerURL.endsWith("ERROR")){
                            sRedirectBulkerURL="msg_filenotfound.html";
                        }
                        p("FIN REDIR a openfile.htm: "+sRedirectBulkerURL);
                        sRedirectBulkerURL = sRedirectBulkerURL.replaceAll("0:0:0:0:0:0:0:1%0", "localhost");
                        p("FIN REDIR a openfile.htm2: "+ sRedirectBulkerURL);

                        outFile.close();
                    }


// ***************************************************
// viewimg2.htm
// ***************************************************
                    if ((epName.equals("viewimg2.htm") || epName.equals("sendimg2.htm")) && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (#3130); admin only (#3728): handed out ACL-bypass URLs
                        UserSession us = uuidmap.get(sAuthUUID);
                        if(us != null && us.isRemote()){
                            sRedirectBulkerURL = "viewimg.htm?md5=" + sNamer;
                            bRedirectBulker = true;
                        }else{

                            if (sFoo2.equals("")) {
                                sFoo2 = sFileType;
                                p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                            }

                            String ClientIP = s.getInetAddress().getHostAddress();
                            p("ClientIP=" + ClientIP);
                            p("LocalIP1=" + LocalIP);

                            //get server IP address
                            InetAddress clientIP = NetUtils.getLocalAddressNonLoopback(Integer.toString(port));
                            String LocalIP = "127.0.0.1";
                            if (clientIP != null) {
                                LocalIP = clientIP.getHostAddress();
                            }
                            p("LocalIP2=" + LocalIP);

                            p("INICIO REDIR a Viewimg.htm, sNamer="+sNamer+",sFileName="+sFileName);

                            bRedirectBulker = true;
                            String sRes = wf.echoViewh2(sNamer, sFileName, sFoo2, LocalIP, Integer.toString(port), bCloudHosted, ClientIP, dbmode);
                            sRedirectBulkerURL = sRes;
                            p("echoViewh2 = " + sRes);
                            if(sRes==null || sRes.trim().length()==0 || sRes.endsWith("ERROR")){
                                sRedirectBulkerURL="msg_error.html";
                            }
                            if (sRes.equals("FILENOTFOUND")) {
                                sRedirectBulkerURL="msg_filenotfound.html";
                            }
                            if (sRes.equals("TIMEOUT")) {
                                sRedirectBulkerURL="msg_nodenotavailable.html";
                            }
                            p("REDIR Viewimg.htm: "+sRedirectBulkerURL);
                            if (epName.equals("sendimg2.htm")) { // #3730: was fname.contains("send")
                                sRedirectBulkerURL = sRedirectBulkerURL.replace("viewimg", "sendform");
                                p("REDIR sendimg.htm: "+sRedirectBulkerURL);

                            }
                        }
                        outFile.close();
                    }

// ***************************************************
// getemailandgroups.fn
// ***************************************************
                    if (epName.equals("getemailandgroups.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): mailer address book, admin only
                        String res = "";

                        String sendMailProp = GetConfig("sendmail", "config/www-mailer.properties");  //props.getProperty("sendmail");
                        if (sendMailProp != null && sendMailProp.equals("on")){
                            res = LoadGroupsWithAccounts();
                            res += LoadAccountsInArray();
                        }

                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();
                        } // end bUserAuthenticated getemailandgroups
                    }
// ***************************************************
// about.htm
// ***************************************************
                    if (epName.equals("about.htm")) {

                        File f = new File (root + File.separator + "cass/about_static.htm");
                        String sBuffer = loadFileStr(f);
                        String sBuild = getVersion();
                        String sBuffer2 = sBuffer.replace("***REP***", sBuild);

                        byte[] kk = sBuffer2.getBytes();
                        outFile.write(kk);
                        outFile.close();

                    }

// ***************************************************
// welcome.htm
// ***************************************************

                    if (epName.equals("welcome.htm")) {
                        is = new FileInputStream(root + File.separator + "cass/welcome_header.htm");
                        try {
                            int n;
                            while ((n = is.read(buf)) > 0) {
                                outFile.write(buf, 0, n);
                            }
                        } finally {
                            is.close();
                        }

                        String res2 = "";
                        if (bUserAuthenticated) {

                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }

                            res2 += "<div style=\"position: absolute;top: 90px;width: 100%\">";
                            res2 += Home.getWelcomeDiv(sUser, uuidmap.size(), wf.echobackup(sFoo2, dbmode));
                            //res2 += Home.getAlertsDiv();
                            //res2 += Home.getNetworkUsersDiv();
                            res2 += Home.getFileScanIndexDiv();
                            //res2 += PrintStateInfo();
                            res2 += "</div>";


                            if(us == null || !us.isRemote()){

                                String result = wf.getTagsLeftNavBar(sUser, false, false,false);

                                res2 += "<script type='text/javascript'>\n";
                                res2 += "$('#loop_tags', window.parent.SIDEBAR.document).html('xxx');\n";
                                res2 += "$('#tags_all', window.parent.SIDEBAR.document).html('" + result + "');\n";
                                res2 += "setTimeout('updateTags()', 3000);";
                                res2 += "</script>";

                                //res2 += "<script type='text/javascript'>setTimeout('updateTags()', 5000);</script>";


                            }else{

                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());
                                res2 += HtmlFromJSON.getTagsRemote(ra.remoteGetTags());
                            }



                        } else {
                            File f = new File (root + File.separator + "cass/login_static.htm");
                            res2 = "";
                            if (f.exists()) {
                                res2 = loadFileStr(f);
                            }
                            res2 += "<br><br><br><p>" + "Please login! </p>";
                        }

                        byte[] kk = res2.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

// ***************************************************
// auth.htm deprecated
// ***************************************************

//                    if (epName.equals("auth.htm")) {
//
//
//                       is = new FileInputStream(root + File.separator + "cass/welcome_header.htm");
//                       try {
//                            int n;
//
//                            while ((n = is.read(buf)) > 0) {
//                                outFile.write(buf, 0, n);
//                            }
//
//
//                       } finally {
//                            is.close();
//                       }
//
//
//                          //String res2 = "User:" + sBoxUser;
//                          //res2 += "Password:" + sBoxPassword;
//                       String res2 = "";
//
//                          //authenticate here
//                        UserCollection userCollection = new UserCollection();
//
//                          if (userCollection.isUserPasswordValid(sBoxUser, sBoxPassword) &&
//                                  (userCollection.getUserAdmin().getUsername().equals(sBoxUser) ||
//                                      GetConfig("allowotherusers", "config/www-server.properties").equals("true"))){
//
//                              bAuth = true;
//                              res2 = "<p>" + "Welcome back, " + sBoxUser + ".<br><br>";
//
//                               //Solicitan una busqueda desde plugin entonces pedimos que se haga la
//                              // busqueda search
//                              if(sFoo2!=null && sFoo2.trim().length()>0){
//                                  res2+= "<h1>" + "Wait for query result... </h1><br><br>";
//
//
//                                    res2+="<script type='text/javascript'>\n"+
//                                              "    window.parent.SIDEBAR.searchclick();" +
//                                              "</script>";
//                               }
//
//                              res2 += PrintStateInfo();
//
//                          } else {
//                              res2 = "<p>" + "Password invalid.";
//                          }
//
//
//
//                          byte[] kk = res2.getBytes();
//                          outFile.write(kk);
//                    }



                    if ((epName.equals("cass7.php")
                            || epName.equals("echoClient5.php")
                            || epName.equals("test4.php")
                            || (epName.equals("echoClient5.htm") ))
                    ) {
                        if (bPasswordValid && bUserAuthenticated) {
                            is = new FileInputStream(root + File.separator + "cass/query3.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }
                        } else {
                            String res2 = "";
                            res2 += "Login required(1).</p>";

                            //Si solicitaron una consulta desde el plugin
                            //Se tienen que validar entonces les saco la ruedita
                            //Y quito el Loading...
                            if(sFoo2!=null && sFoo2.trim().length()>0){
                                res2 += "<script type=\"text/javascript\" src=\"jquery.min.js\"></script>"+
                                        "<script>  $('#plw', window.parent.SIDEBAR.document).css('background','lightgrey');\n"+
                                        "$('#plw', window.parent.SIDEBAR.document).css('color', 'lightgrey');\n"+
                                        "$('*', window.parent.parent.NAVBAR.document).css('cursor', 'auto');\n"+
                                        "$('*', window.parent.SIDEBAR.document).css('cursor', 'auto');\n"+
                                        "$('*', window.parent.MAIN.document).css('cursor', 'auto');\n"+
                                        "$('*', window.parent.parent.MAIN1.document).css('cursor', 'auto');\n"+
                                        "</script>\n";
                            }

                            byte[] kk = res2.getBytes();
                            outFile.write(kk);
                        }
                    }

// ***************************************************
// getconfig.htm
// ***************************************************

                    if (epName.equals("getconfig.htm") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)

                        String res2 = "";

                        String sPathRT = "";
                        String sPathScrub = "";
                        String sInstance = "";
                        if (fname.contains("inst=1")) {
                            sInstance = "1";
                            sPathRT = "./";
                            sPathScrub = "../";
                        }

                        if (fname.contains("inst=2")) {
                            sInstance = "2";
                            sPathRT = "../../client2/rtserver/";
                            sPathScrub = "../../client2/";
                        }

                        if (fname.contains("inst=3")) {
                            sInstance = "3";
                            sPathRT = "../../client3/rtserver/";
                            sPathScrub = "../../client3/";
                        }

                        if (fname.contains("inst=4")) {
                            sInstance = "4";
                            sPathRT = "../../client4/rtserver/";
                            sPathScrub = "../../client4/";
                        }
                        if (fname.contains("inst=5")) {
                            sInstance = "5";
                            sPathRT = "../../projects/rtserver/";
                            sPathScrub = "../../projects/";
                        }


                        res2 += "<b>Configuration for node : " + LocalIP + "</b><br><br>";

                        res2 += "<b>rtserver</b><br>";
                        res2 += read_config(sPathRT + "config/www-server.properties","rtserver", sInstance);

                        res2 += "<b>scanner</b><br>";
                        res2 += read_config(sPathScrub + "scrubber/config/www-rtbackup.properties", "rtbackup", sInstance);

                        res2 += "<b>mailer</b><br>";
                        res2 += read_config(sPathRT + "config/www-mailer.properties", "mailer", sInstance);

                        byte[] kk = res2.getBytes();
                        outFile.write(kk);

                    }

                    if (fname.contains("navbar2")) {
                        p("navbar");
                        File f = new File (root + File.separator + "cass/navbar2_bs_static.htm");
                        String sBuffer = loadFileStr(f);

                        UserSession us = uuidmap.get(sAuthUUID);
                        String sUser;
                        if(us != null){
                            sUser = us.getUsername();
                        }else{
                            sUser = null;
                        }

                        String res = getNavbarMenu(bUserAuthenticated, sUser, sBoxPassword, false, false);

                        sBuffer = sBuffer.replace("***REP1***",res);

                        sBuffer = sBuffer.replace("***REP2***",cluster);

                        byte[] kk = sBuffer.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    if (epName.equals("logout.fn")) {
                        p("call logout.fn");
                        String result = "";
                        if (sAuthUUID.length() > 0) {
                            // If targetUuid is provided, admin is removing another user's token
                            if (sTargetUuid.length() > 0) {
                                if (isUserAdmin(sAuthUUID)) {
                                    UserSession usTarget = uuidmap.get(sTargetUuid);
                                    if (usTarget != null) {
                                        uuidmap.remove(sTargetUuid);
                                        result = "{\"status\":\"ok\"}";
                                    } else {
                                        result = "{\"status\":\"invalid\"}";
                                    }
                                } else {
                                    result = "{\"status\":\"unauthorized\"}";
                                }
                            } else {
                                // Normal logout: remove caller's own token
                                UserSession us = uuidmap.get(sAuthUUID);
                                if (us != null) {
                                    uuidmap.remove(sAuthUUID);
                                    result = "{\"status\":\"ok\"}";
                                } else {
                                    result = "{\"status\":\"invalid\"}";
                                }
                            }
                        } else {
                            result = "{\"status\":\"error-nouuid\"}";
                        }
                        outFile.write(result.getBytes());
                    }

                    if (epName.equals("getlogins.fn")) {
                        p("call getlogins.fn");
                        String result = "";
                        if (isUserAdmin(sAuthUUID)) {
                            StringBuilder sb = new StringBuilder();
                            sb.append("[");
                            boolean first = true;
                            java.util.Enumeration<String> keys = uuidmap.keys();
                            while (keys.hasMoreElements()) {
                                String key = keys.nextElement();
                                UserSession usEntry = uuidmap.get(key);
                                if (usEntry != null) {
                                    if (!first) sb.append(",");
                                    first = false;
                                    String usernameEscaped = usEntry.getUsername().replace("\\", "\\\\").replace("\"", "\\\"");
                                    sb.append("{");
                                    sb.append("\"username\":\"" + usernameEscaped + "\",");
                                    sb.append("\"uuid\":\"" + key + "\",");
                                    sb.append("\"loginTime\":" + usEntry.getLoginTime() + ",");
                                    sb.append("\"isRemote\":" + usEntry.isRemote());
                                    sb.append("}");
                                }
                            }
                            sb.append("]");
                            result = sb.toString();
                        } else {
                            result = "{\"error\":\"unauthorized\"}";
                        }
                        outFile.write(result.getBytes());
                    }

                    if (epName.equals("integritycheck.fn")) {
                        p("call integritycheck.fn  check=" + sIntegrityCheck + " action=" + sIntegrityAction + " jobid=" + sIntegrityJob);
                        String result;
                        if (!isUserAdmin(sAuthUUID)) {
                            result = "{\"error\":\"unauthorized\"}";
                        } else if (sIntegrityAction.equals("start")) {
                            final String checkId = sIntegrityCheck;
                            if (!checkId.equals("paths") && !checkId.equals("coverage")
                                    && !checkId.equals("downloadbtn") && !checkId.equals("streaming")
                                    && !checkId.equals("duplicates")) {
                                result = "{\"error\":\"unknown or unsupported check: " + jsonEsc(checkId) + "\"}";
                            } else {
                                final String jobId = UUID.randomUUID().toString();
                                final utils.IntegrityChecker.Result job = new utils.IntegrityChecker.Result();
                                job.check = checkId;
                                integrityJobs.put(jobId, job);
                                // prune old finished jobs to avoid unbounded growth (keep it simple)
                                if (integrityJobs.size() > 20) {
                                    for (String k : new java.util.ArrayList<String>(integrityJobs.keySet())) {
                                        utils.IntegrityChecker.Result j = integrityJobs.get(k);
                                        if (j != null && j != job && j.scanned >= j.totalToScan && j.totalToScan > 0) {
                                            integrityJobs.remove(k);
                                        }
                                    }
                                }
                                UserSession usStart = uuidmap.get(sAuthUUID);
                                String startUser = (usStart != null) ? usStart.getUsername() : "?";
                                pw("[INTEGRITY] start check=" + checkId + " jobId=" + jobId + " by=" + startUser);
                                final long startMs = System.currentTimeMillis();
                                new Thread(new Runnable() {
                                    public void run() {
                                        try {
                                            if (checkId.equals("coverage")) utils.IntegrityChecker.checkCoverage(job);
                                            else if (checkId.equals("downloadbtn")) utils.IntegrityChecker.checkDownloadBtn(job);
                                            else if (checkId.equals("streaming")) utils.IntegrityChecker.checkStreaming(job);
                                            else if (checkId.equals("duplicates")) utils.IntegrityChecker.checkDuplicates(job);
                                            else utils.IntegrityChecker.checkPaths(job);
                                        } catch (Throwable t) {
                                            t.printStackTrace(); job.error = "exception: " + t.getMessage();
                                        } finally {
                                            job.done = true;   // always mark complete so status polling can finish
                                            try { utils.IntegrityChecker.logSummary(job, System.currentTimeMillis() - startMs); }
                                            catch (Throwable ignore) {}
                                        }
                                    }
                                }, "integrity-" + checkId + "-" + jobId).start();
                                result = "{\"jobId\":\"" + jobId + "\",\"check\":\"" + jsonEsc(checkId) + "\"}";
                            }
                        } else if (sIntegrityAction.equals("status")) {
                            utils.IntegrityChecker.Result job = integrityJobs.get(sIntegrityJob);
                            if (job == null) {
                                result = "{\"error\":\"job not found\"}";
                            } else {
                                // key off the explicit done flag (set in the job thread's finally), NOT a
                                // count comparison — some items are skipped without bumping scanned (e.g.
                                // non-directory entries under streaming/), which would otherwise hang the poll.
                                boolean done = job.done || (job.error != null);
                                StringBuilder sb = new StringBuilder();
                                sb.append("{\"status\":\"").append(job.error != null ? "error" : (done ? "done" : "running")).append("\"")
                                  .append(",\"check\":\"").append(jsonEsc(job.check)).append("\"")
                                  .append(",\"scanned\":").append(job.scanned).append(",\"total\":").append(job.totalToScan);
                                if (job.check.equals("coverage")) {
                                    sb.append(",\"indexed\":").append(job.indexed).append(",\"missing\":").append(job.missing)
                                      .append(",\"skipped\":").append(job.skipped);
                                } else if (job.check.equals("downloadbtn")) {
                                    sb.append(",\"dlOk\":").append(job.dlOk).append(",\"dlNotIndexed\":").append(job.dlNotIndexed)
                                      .append(",\"dlBug\":").append(job.dlBug).append(",\"dlAmbiguous\":").append(job.dlAmbiguous);
                                } else if (job.check.equals("streaming")) {
                                    sb.append(",\"folders\":").append(job.strFolders)
                                      .append(",\"thumbMiss\":").append(job.strThumbMiss)
                                      .append(",\"hlsMiss\":").append(job.strHlsMiss)
                                      .append(",\"trMiss\":").append(job.strTrMiss);
                                } else if (job.check.equals("duplicates")) {
                                    sb.append(",\"dupMd5\":").append(job.dupMd5)
                                      .append(",\"dupCopies\":").append(job.dupCopies);
                                } else {
                                    sb.append(",\"ok\":").append(job.ok).append(",\"orphan\":").append(job.orphan)
                                      .append(",\"unmounted\":").append(job.unmounted).append(",\"deleted\":").append(job.deleted)
                                      .append(",\"emptymd5\":").append(job.emptymd5);
                                }
                                if (job.error != null) sb.append(",\"error\":\"").append(jsonEsc(job.error)).append("\"");
                                sb.append("}");
                                result = sb.toString();
                            }
                        } else if (sIntegrityAction.equals("result")) {
                            utils.IntegrityChecker.Result job = integrityJobs.get(sIntegrityJob);
                            if (job == null) {
                                result = "{\"error\":\"job not found\"}";
                            } else {
                                // issuesOnly flag rides on the `check` param at result time (UI passes check=issues)
                                boolean issuesOnly = "1".equals(sIntegrityCheck) || "issues".equalsIgnoreCase(sIntegrityCheck);
                                boolean streamingDone = false;   // streaming branch emits its own rows + closes the JSON
                                StringBuilder sb = new StringBuilder();
                                sb.append("{\"check\":\"").append(jsonEsc(job.check)).append("\"");
                                if (job.check.equals("coverage")) {
                                    sb.append(",\"filesOnDisk\":").append(job.filesOnDisk)
                                      .append(",\"indexedPathSet\":").append(job.indexedPathSet)
                                      .append(",\"indexed\":").append(job.indexed)
                                      .append(",\"missing\":").append(job.missing)
                                      .append(",\"skipped\":").append(job.skipped)
                                      .append(",\"indexOnly\":").append(job.indexOnly);
                                    sb.append(",\"scanRoots\":[");
                                    for (int vi = 0; vi < job.scanRoots.size(); vi++) {
                                        if (vi > 0) sb.append(",");
                                        sb.append("\"").append(jsonEsc(job.scanRoots.get(vi))).append("\"");
                                    }
                                    sb.append("],\"missingRoots\":[");
                                    for (int vi = 0; vi < job.missingRoots.size(); vi++) {
                                        if (vi > 0) sb.append(",");
                                        sb.append("\"").append(jsonEsc(job.missingRoots.get(vi))).append("\"");
                                    }
                                    sb.append("]");
                                } else if (job.check.equals("downloadbtn")) {
                                    sb.append(",\"filesOnDisk\":").append(job.filesOnDisk)
                                      .append(",\"dlOk\":").append(job.dlOk)
                                      .append(",\"dlNotIndexed\":").append(job.dlNotIndexed)
                                      .append(",\"dlBug\":").append(job.dlBug)
                                      .append(",\"dlAmbiguous\":").append(job.dlAmbiguous);
                                    sb.append(",\"missingRoots\":[");
                                    for (int vi = 0; vi < job.missingRoots.size(); vi++) {
                                        if (vi > 0) sb.append(",");
                                        sb.append("\"").append(jsonEsc(job.missingRoots.get(vi))).append("\"");
                                    }
                                    sb.append("]");
                                } else if (job.check.equals("streaming")) {
                                    sb.append(",\"folders\":").append(job.strFolders)
                                      .append(",\"thumbOk\":").append(job.strThumbOk).append(",\"thumbMiss\":").append(job.strThumbMiss)
                                      .append(",\"hlsOk\":").append(job.strHlsOk).append(",\"hlsMiss\":").append(job.strHlsMiss)
                                      .append(",\"trOk\":").append(job.strTrOk).append(",\"trMiss\":").append(job.strTrMiss)
                                      .append(",\"empty\":").append(job.strEmpty).append(",\"incomplete\":").append(job.strIncomplete)
                                      .append(",\"thumbReasons\":{\"SHORT\":").append(job.tfShort)
                                        .append(",\"CORRUPT-OPEN\":").append(job.tfCorruptOpen)
                                        .append(",\"CORRUPT-ENC\":").append(job.tfCorruptEnc)
                                        .append(",\"NOFRAME\":").append(job.tfNoframe)
                                        .append(",\"NOLOG\":").append(job.tfNolog)
                                        .append(",\"UNKNOWN\":").append(job.tfUnknown).append("}")
                                      .append(",\"hlsReasons\":{\"CORRUPT-OPEN\":").append(job.hfCorruptOpen)
                                        .append(",\"CORRUPT-ENC\":").append(job.hfCorruptEnc)
                                        .append(",\"NOFRAME\":").append(job.hfNoframe)
                                        .append(",\"NOLOG\":").append(job.hfNolog)
                                        .append(",\"UNKNOWN\":").append(job.hfUnknown).append("}")
                                      .append(",\"trReasons\":{\"CORRUPT-OPEN\":").append(job.xfCorruptOpen)
                                        .append(",\"NO-AUDIO\":").append(job.xfNoAudio)
                                        .append(",\"WHISPER-FAIL\":").append(job.xfWhisper)
                                        .append(",\"NOLOG\":").append(job.xfNolog)
                                        .append(",\"UNKNOWN\":").append(job.xfUnknown).append("}");
                                    // streaming rows (already non-OK only): per-category status + reason
                                    sb.append(",\"rows\":[");
                                    boolean sfirst = true;
                                    for (utils.IntegrityChecker.StreamRow sr : job.streamRows) {
                                        if (!sfirst) sb.append(",");
                                        sfirst = false;
                                        sb.append("{\"md5\":\"").append(jsonEsc(sr.md5)).append("\"")
                                          .append(",\"path\":\"").append(jsonEsc(sr.path)).append("\"")
                                          .append(",\"status\":\"").append(jsonEsc(sr.status)).append("\"")
                                          .append(",\"thumbnail\":\"").append(jsonEsc(sr.thumb)).append("\"")
                                          .append(",\"hls\":\"").append(jsonEsc(sr.hls)).append("\"")
                                          .append(",\"transcription\":\"").append(jsonEsc(sr.transcript)).append("\"")
                                          .append(",\"thumbReason\":\"").append(jsonEsc(sr.thumbReason)).append("\"")
                                          .append(",\"hlsReason\":\"").append(jsonEsc(sr.hlsReason)).append("\"")
                                          .append(",\"trReason\":\"").append(jsonEsc(sr.trReason)).append("\"}");
                                    }
                                    sb.append("]}");
                                    streamingDone = true;   // streaming emitted its own rows; skip shared loop
                                } else if (job.check.equals("duplicates")) {
                                    sb.append(",\"dupMd5Files\":").append(job.dupMd5Files)
                                      .append(",\"dupMd5\":").append(job.dupMd5)
                                      .append(",\"dupCopies\":").append(job.dupCopies)
                                      .append(",\"dupUnverifiable\":").append(job.dupUnverifiable)
                                      .append(",\"dupRedundantBytes\":").append(job.dupRedundantBytes);
                                    // one row per duplicate md5: { md5, copies, bytes, paths:[...] }
                                    sb.append(",\"rows\":[");
                                    boolean dfirst = true;
                                    for (utils.IntegrityChecker.DupRow dr : job.dupRows) {
                                        if (!dfirst) sb.append(",");
                                        dfirst = false;
                                        sb.append("{\"md5\":\"").append(jsonEsc(dr.md5)).append("\"")
                                          .append(",\"copies\":").append(dr.copies)
                                          .append(",\"bytes\":").append(dr.bytes)
                                          .append(",\"paths\":[");
                                        for (int pi = 0; pi < dr.paths.size(); pi++) {
                                            if (pi > 0) sb.append(",");
                                            sb.append("\"").append(jsonEsc(dr.paths.get(pi))).append("\"");
                                        }
                                        sb.append("]}");
                                    }
                                    sb.append("]}");
                                    streamingDone = true;   // duplicates emitted its own rows; skip shared loop
                                } else {
                                    sb.append(",\"md5Files\":").append(job.md5Files)
                                      .append(",\"pathEntries\":").append(job.pathEntries)
                                      .append(",\"ok\":").append(job.ok).append(",\"orphan\":").append(job.orphan)
                                      .append(",\"unmounted\":").append(job.unmounted).append(",\"deleted\":").append(job.deleted)
                                      .append(",\"emptymd5\":").append(job.emptymd5);
                                    sb.append(",\"unmountedVols\":[");
                                    for (int vi = 0; vi < job.unmountedVols.size(); vi++) {
                                        if (vi > 0) sb.append(",");
                                        sb.append("\"").append(jsonEsc(job.unmountedVols.get(vi))).append("\"");
                                    }
                                    sb.append("]");
                                }
                                if (!streamingDone) {
                                    // rows (coverage rows are already MISSING-only; paths rows include OK unless issuesOnly)
                                    sb.append(",\"rows\":[");
                                    boolean first = true;
                                    for (utils.IntegrityChecker.Row row : job.rows) {
                                        if (issuesOnly && "OK".equals(row.status)) continue;
                                        if (!first) sb.append(",");
                                        first = false;
                                        sb.append("{\"md5\":\"").append(jsonEsc(row.md5)).append("\"")
                                          .append(",\"path\":\"").append(jsonEsc(row.path)).append("\"")
                                          .append(",\"status\":\"").append(jsonEsc(row.status)).append("\"}");
                                    }
                                    sb.append("]}");
                                }
                                result = sb.toString();
                            }
                        } else {
                            result = "{\"error\":\"unknown action (use start|status|result)\"}";
                        }
                        outFile.write(result.getBytes("UTF-8"));
                    }

                    if (epName.equals("gen_public.fn")) {
                        p("call gen_public.fn");
                        String result = "";
                        if (isUserAdmin(sAuthUUID)) {
                            // sBoxUser param contains the target username
                            if (sBoxUser != null && !sBoxUser.isEmpty()) {
                                User targetUser = UserCollection.getInstance().getUsersByName(sBoxUser);
                                if (targetUser != null && !targetUser.getRole().equals("admin")) {
                                    // Generate a new UUID token for this user
                                    String publicUuid = UUID.randomUUID().toString();
                                    // SECURITY (#3142): mark as a file-serving-only capability
                                    UserSession publicSession = new UserSession(sBoxUser, publicUuid, "", "",false, 128);
                                    publicSession.setPublicLink(true);
                                    uuidmap.put(publicUuid, publicSession);
                                    String usernameEscaped = sBoxUser.replace("\\", "\\\\").replace("\"", "\\\"");
                                    result = "{\"uuid\":\"" + publicUuid + "\",\"username\":\"" + usernameEscaped + "\"}";
                                    p("Generated public token for user: " + sBoxUser + " uuid: " + publicUuid);
                                } else if (targetUser != null && targetUser.getRole().equals("admin")) {
                                    result = "{\"error\":\"Cannot generate public token for admin user\"}";
                                } else {
                                    result = "{\"error\":\"User not found\"}";
                                }
                            } else {
                                result = "{\"error\":\"Missing username parameter\"}";
                            }
                        } else {
                            result = "{\"error\":\"unauthorized\"}";
                        }
                        outFile.write(result.getBytes());
                    }

                    if (epName.equals("getsession.fn")) {
                        String version =  getVersion();

                        RSACrypto rc = new RSACrypto();
                        String publickey = rc.getPublicKey();
                        String aesencrypt = aesEncryptConfig();
//                        String aessizeString = GetConfig("aessize", "config/www-server.properties");
                        String aessizeString = "128";
//                        if(aessizeString == null || aessizeString.isEmpty()){
//                            aessizeString = "128";
//                            UpdateConfig("aessize", aessizeString, "config/www-server.properties");
//
//                        }


                        String returningJson = "{\"publickey\": \"" + publickey.replace("\n", "").replace("\r", "") +  "\", "
                                + "\"aesencrypt\":\"" + aesencrypt +  "\", "
                                + "\"aessize\":\"" + aessizeString +  "\", "
                                + "\"version\":\"" + version + "\""
                                + "}";
                        byte[] kk = returningJson.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    if (epName.equals("login.fn")) {

                        // Rate limiting check
                        // SECURITY (#3127): key the limiter on the real client IP (CF-Connecting-IP
                        // when the peer is the tunnel), not the shared loopback peer.
                        String loginClientIP = rateLimitKey(s.getInetAddress().getHostAddress(), text);
                        if (isLoginRateLimited(loginClientIP)) {
                            log("Login rate limited for IP: " + loginClientIP, 0);
                            sec("login_rate_limited", "/cass/login.fn", 429);
                            String rateLimitMsg = getNavbarMenu(false, "", "", true, false);
                            rateLimitMsg += "<!-- rate_limited -->";
                            outFile.write(rateLimitMsg.getBytes());
                            outFile.close();
                        } else {

                        String aesencrypt = aesEncryptConfig();
                        boolean AES = (aesencrypt != null && aesencrypt.equals("true"));
                        boolean RSA = (sEncData != null && !sEncData.isEmpty());

                        p("bMobile   :" + bMobile);
                        p("AES       :" + AES);
                        p("RSA       :" + RSA);

                        if(bMobile || !bMobile || (AES && RSA) || !AES) {
                            //                       if(!bMobile || (AES && RSA) || !AES) {
                            if(RSA){
                                RSACrypto rc = new RSACrypto();
                                String decryptedText = rc.decrypt(sEncData);

                                String[] tokens = decryptedText.split("&");
                                Map<String, String> map = new HashMap<String, String>();
                                for (String param : tokens)
                                {
                                    int n = param.split("=").length;
                                    p("#tokens -> " + n);
                                    String name = param.split("=")[0];
                                    p("name -> " + name);
                                    String value = "";
                                    if (n > 2) {
                                        value = param.split("=")[1] + "=";
                                    } else {
                                        value = param.split("=")[1];
                                    }
                                    p("adding map '" + name + "' value '" + value + "'");
                                    map.put(name, value);
                                }

                                sBoxUser = map.get("user");
                                sBoxUser = URLDecoder.decode(sBoxUser,"UTF-8");

                                sBoxPassword = map.get("pass");
                                sBoxPassword = URLDecoder.decode(sBoxPassword,"UTF-8");

                                sKeyPassword = map.get("key");
                                sIV = map.get("iv");

                            }


                            //authenticate here
                            UserCollection userCollection = UserCollection.getInstance();
                            String res = "";

                            if (bLogUserPw) log("Login attempt for user: '" + sBoxUser + "'", 0);


                            boolean loggedIn;
                            boolean isUserAdmin = false;

                            p("cluster = " + cluster);

                            if(!cluster.isEmpty()){
                                p("cluster not empty = " + cluster);

                                RemoteAccess ra = new RemoteAccess(cluster);//"c2acf0de-2406-4528-9b48-52afd57eabef"
                                String returned = ra.remoteSession();

                                JSONObject jtoken = (JSONObject)JSONValue.parse(returned);
                                String publicKey = jtoken.get("publickey").toString();
                                if(jtoken.get("aesencrypt") != null && jtoken.get("aessize") != null){
                                    aesEncryptSession = Boolean.parseBoolean(jtoken.get("aesencrypt").toString());
                                    aesSizeSession = Integer.parseInt(jtoken.get("aessize").toString());
                                }

                                RSACrypto rc = new RSACrypto();

                                sKeyPassword = "";
                                String chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXTZabcdefghiklmnopqrstuvwxyz";
                                int strlength2 = 16;
                                for (int i2=0; i2<strlength2; i2++) {
                                    int randomNumber = (int) Math.floor(Math.random() * chars.length());
                                    sKeyPassword += chars.substring(randomNumber,randomNumber+1);
                                }
                                p("***** Gen sKeySPassword = " + sKeyPassword);

                                //sIV = rc.generateRandomIV();

                                sIV = "";
                                chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXTZabcdefghiklmnopqrstuvwxyz";
                                strlength2 = 16;
                                for (int i2=0; i2<strlength2; i2++) {
                                    int randomNumber = (int) Math.floor(Math.random() * chars.length());
                                    sIV += chars.substring(randomNumber,randomNumber+1);
                                }

                                p("***** Gen sKeySPassword = " + sKeyPassword);

                                loggedIn = ra.remoteLogin(sBoxUser, sBoxPassword, publicKey, sKeyPassword, sIV);
                                uuid = ra.getUuid();
                                //Se guarda el ra para saber en el Manager que tiene que pedir y guardar los properties al nodo remoto
                                MultiClusterManager.getInstance().setRa(sBoxUser,ra);
                                //Se guardan temporalmente para usarlos si el usuario decide guardar
                                //el cluster
                                sAuxBoxUser=sBoxUser;
                                sAuxBoxPassword=sBoxPassword;
                                sAuxCluster=cluster;

                            }else{
                                p("case cluster empty");
                                p("**** before decode= "  + sBoxPassword);
                                try {
                                    sBoxPassword = URLDecoder.decode(sBoxPassword, "UTF-8");
                                } catch (Exception e) {
                                    p("password contains actual % , skipping decode..."  + sBoxPassword);
                                }
                                p("**** after try decode ="  + sBoxPassword);

                                final boolean userPasswordValid = userCollection.isUserPasswordValid(sBoxUser, sBoxPassword);
                                isUserAdmin = userCollection.getUserAdmin().getUsername().equalsIgnoreCase(sBoxUser);
                                final boolean allowOthersUsers = GetConfig("allowotherusers", appendage + "config/www-server.properties").equals("true");


                                p("[1] pwvalid = " + userPasswordValid);
                                p("[2] isadmin = " + isUserAdmin);
                                p("[3] allowotherusers = " + allowOthersUsers);

                                loggedIn = (userPasswordValid && (isUserAdmin ||allowOthersUsers));

                            }

                            if(loggedIn){
                                clearFailedLogins(loginClientIP);
                                p("login-fn: CASE AUTH OK");
                                bAuth = true;

                                MultiClusterManager.getInstance().saveUserAndPassword(sBoxUser,sBoxPassword);

                                // SECURITY (#3131): always mint a server-side session id; never honor a
                                // client-supplied uuid= (session fixation). The fresh id is still passed
                                // to printHeaders via `uuid = sessionUuid` below, preserving the login
                                // de-duplication fix.
                                String sessionUuid = UUID.randomUUID().toString();

                                // Store session in uuidmap
                                int aessize = 128; // Default AES key size
                                boolean aesencryptBool = (aesencrypt != null && aesencrypt.equals("true"));
                                UserSession us = new UserSession(sBoxUser, sessionUuid, sKeyPassword, sIV, aesencryptBool, aessize);
                                if(!cluster.isEmpty())
                                    us.setRemoteCluster(cluster);
                                uuidmap.put(sessionUuid, us);
                                uuid = sessionUuid; // Pass to printHeaders so it doesn't create a duplicate session
                                secLogin(true, sBoxUser, sessionUuid, loginClientIP);   // #3740
                                p("Stored session for user: " + sBoxUser + " with UUID: " + sessionUuid);

                                if(bMobile){
                                    res+= isUserAdmin;
                                    Date utcDate=DateUtil.getUTCDate();
                                    chats.addMessage(utcDate.getTime(), "EVENT", sBoxUser, "{'#'play'#':false,'#'msg'#':'#'Logged In'#'}");
                                }else{
                                    res = getNavbarMenu(true, sBoxUser, sBoxPassword, false, !cluster.isEmpty());
                                    Date utcDate=DateUtil.getUTCDate();
                                    chats.addMessage(utcDate.getTime(), "EVENT", sBoxUser, "{'#'play'#':false,'#'msg'#':'#'Logged In'#'}");
                                    // Add UUID as hidden field for React app to extract
                                    res+= "<input type='hidden' id='session-uuid' value='" + sessionUuid + "'/>";
                                    res+= "<script type='name/javascript'>startAjaxCallTags();</script>";
                                }
                            } else{
                                recordFailedLogin(loginClientIP);
                                secLogin(false, sBoxUser, null, loginClientIP);   // #3740
                                p("login-fn: CASE ELSE");
                                res = getNavbarMenu(false, sBoxUser, sBoxPassword, true, !cluster.isEmpty());
                            }
                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }
                        } // end rate limit else
                    } //end login.fn

// ***************************************************
// eula.htm
// ***************************************************
                    if (epName.equals("eula.htm")) {
                        File f = new File (root + File.separator + "cass/eula_static.htm");
                        String sBuffer = loadFileStr(f);

                        File f2 = new File (root + File.separator + "cass/eula.txt");
                        String sEULABuffer = loadFileStr(f2);

                        String sBuffer3 = sBuffer.replace("***REP***", sEULABuffer);

                        byte[] kk = sBuffer3.getBytes();
                        outFile.write(kk);
                    }

// ***************************************************
// setup.htm
// ***************************************************

                    if (epName.equals("setup.htm")) {

                        String sState = GetConfig("state", "../rtserver/config/www-setup.properties");
                        boolean bServeStatic = true;
                        boolean isAdmin = false;
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }
                            UserCollection uc = UserCollection.getInstance();
                            User user = uc.getUsersByName(sUser);
                            if(user.getRole().equals("admin")){
                                isAdmin = true;
                            }
                        }
                        if (sState.equals("NEW") || isAdmin) {

                            p("backupmode[c]: " + sBackupMode1);
                            p("backupmode[c]: " + sBackupMode2);
                            p("backupmode[c]: " + sBackupMode3);
                            p("backupmode[c]: " + sBackupMode4);
                            String res2 = "";

                            p("Setup Page1 is: " + sSetupPage);
                            p("EULA: " + bAgreeEULA);

                            if (sState.equals("NEW")) {
                                if (sSetupPage.equals("0b")) {
                                    //Agreed to EULA, Show page 1.
                                    sSetupPage = "7";
                                    bAgreeEULA = true;
                                }
                                if (sSetupPage.equals("7") && !bAgreeEULA) {
                                    //Requesting page 1, but hasn't agreed to EULA. Show EULA.
                                    sSetupPage = "0";
                                }
                            } else {
                                if (sSetupPage.equals("0")) {
                                    //wizard has already run at least once, show page 1.
                                    sSetupPage = "7";
                                }
                            }

                            Boolean bForcedSetup = false;
                            if (cSetupPage == null || cSetupPage.isEmpty()) {
                                if (sSetupPage.equals("10")) {
                                    cSetupPage = "10";
                                }
                                bForcedSetup = true;
                            }

                            //Thread.sleep(10000);
                            // SECURITY (#3726): storing a setup page rewrites admin creds / users / config.
                            // On an already-configured install this is an admin action and CSRF-sensitive
                            // (plain GET + SameSite=Lax), so require X-Alt-Request. The one-time NEW first-run
                            // wizard runs locally with no admin session yet and is exempt.
                            boolean setupStoreAllowed = sState.equals("NEW") || bAltRequestHeader;
                            if (cSetupPage != null && !cSetupPage.isEmpty() && !setupStoreAllowed) {
                                pw("setup.htm: store refused for cpage=" + cSetupPage + " (need X-Alt-Request on a configured install)");
                            }
                            if(cSetupPage != null && !cSetupPage.isEmpty() && setupStoreAllowed) {

                                Integer currentSetupPage = Integer.parseInt(cSetupPage);
                                if (bIsPrevious) {
                                    p("Prevois button ppressed, skipping store");
                                } else {
                                    switch (currentSetupPage) {
                                        case 1: {
                                            updateFromPage1();
                                        } break;
                                        case 7: {

                                            if(bIsExpressSetup){
                                                sMode = "server";
                                                sAllowPeer = "true";
                                                sSignature = getComputerName();
                                                sAllowOtherUsers = "false";
                                                sAllowRemote = "false";
                                                useraccounts = "";

                                                updateFromPage1();


                                                InputStream isscan=null;
                                                File f=null;

                                                int nRes = UpdateConfig("scannode", "on", appendage + "../scrubber/config/" + "www-rtbackup.properties");

                                                f = new File(appendage + "../scrubber/config/www-rtbackup.properties");
                                                if (f.exists() ) {
                                                    Properties props = new Properties();

                                                    isscan =new BufferedInputStream(new FileInputStream(f));
                                                    props.clear();
                                                    props.load(isscan);
                                                    isscan.close();

                                                    String p = props.getProperty("scandir"); //Path al archivo

                                                    String pathUserHome = "";
                                                    if(bWindowsServer){
                                                        pathUserHome = System.getProperty("user.home");
                                                        if(pathUserHome!=null && !pathUserHome.isEmpty()){
                                                            char[] stringArray = pathUserHome.toCharArray();
                                                            stringArray[0] = Character.toLowerCase(stringArray[0]);
                                                            pathUserHome = new String(stringArray);
                                                            pathUserHome = pathUserHome + "\\";
                                                            String sPathUserDocuments = pathUserHome + "Documents\\";
                                                            File f2 = new File(sPathUserDocuments);
                                                            if (f2.isDirectory() && f2.exists()) {
                                                                pathUserHome = sPathUserDocuments;
                                                            }
                                                            log("pathUserHome(Win) = '" + pathUserHome + "'",1);
                                                        }
                                                    }else{
                                                        File volumes=new File("/Volumes/");
                                                        for(File volume:volumes.listFiles()){
                                                            if(volume.isDirectory()){
                                                                for (File folder:volume.listFiles()){
                                                                    if (folder.isDirectory()){
                                                                        if (folder.getName().equals("Users")){
                                                                            pathUserHome = folder.getAbsolutePath() + "/";
                                                                            log("pathUserHome(Mac) = '" + pathUserHome + "'",1);
                                                                            log("user.home(Mac) = '" + System.getProperty("user.home") + "'",1);
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    if(pathUserHome!=null && !pathUserHome.isEmpty()){
                                                        nRes = UpdateConfig("scandir", URLEncoder.encode(pathUserHome,"UTF-8").replaceAll("\\+","%20"), p);
                                                    }
                                                }

                                                String sDoBackup = "no";
                                                p("sBackupMode = " + sBackupMode1);
                                                if (sBackupMode1.equals("on")) {
                                                    sDoBackup = "yes";
                                                    nRes = UpdateConfig("backuppath", sBackupDirectory, appendage + "../scrubber/config/" + "www-rtbackup.properties");
                                                    p("nres = " + nRes);
                                                }else{
                                                    nRes = UpdateConfig("backuppath", "", "scrubber/config/" + "www-rtbackup.properties");
                                                    p("nres = " + nRes);
                                                }

                                                nRes = UpdateConfig("backupnode", sDoBackup, appendage + "../scrubber/config/" + "www-rtbackup.properties");
                                                p("nres = " + nRes);

                                            }
                                        } break;
                                        case 2: {
                                            updateFrompage2(sBlacklist);
                                        } break;
                                        case 8: {
                                            updateFrompage8();
                                        } break;
                                        case 3: {
                                            //store settings that came from page 3
                                            int nRes = StoreFileExtensions(fname);
                                            p("nres = ");
                                        } break;

                                        case 10: {
                                            //store setting that came from page 10
                                            p("---------------");
                                            p("---------------bCloudAmazon '" + bCloudAmazon );
                                            p("---------------bDriveAmazonURL '" + bDriveAmazonURL );
                                            p("---------------bForcedSetup '" + bForcedSetup );
                                            p("---------------cloud drive: '" + code + "' " + code.length() );
                                            p("---------------drive amazon: '" + drive_amazon + "' " + drive_amazon.length() );
                                            p("---------------");

//                                    if (bForcedSetup && !bDriveAmazonURL && drive_amazon.length() == 0 && code.length() == 0) {
//                                        String sMode = GetConfig("drive_amazon", "config/www-cloud.properties");
//                                        if (sMode.equals("true")) {
//                                            p("drive_amazon / code not present in URL. setting to config value (true)...");
//                                            drive_amazon = "on";
//                                        } else {
//                                            p("drive_amazon / code not present in URL. setting to config value (false)...");
//                                            drive_amazon = "";
//                                        }
//                                    }

                                            if (drive_amazon.equals("") && bCloudAmazon && !bForcedSetup) {
                                                p("Turning OFF Amazon Cloud.");
                                                bCloudAmazon = false;
                                                String sFalse = "false";
                                                int nRes = NetUtils.UpdateConfig("drive_amazon", sFalse, "config/www-cloud.properties");
                                            }
                                            if (drive_amazon.equals("on") && !bCloudAmazon && !bForcedSetup) {
                                                p("Turning ON Amazon Cloud.");
                                                bCloudAmazon = true;
                                                String sFalse = "true";
                                                int nRes = NetUtils.UpdateConfig("drive_amazon", sFalse, "config/www-cloud.properties");
                                            }

                                            if (code.length() > 0) {
                                                int nRes = NetUtils.UpdateConfig("amazon_code", code, "config/www-cloud.properties");
                                                bCloudAmazon = true;
                                                String sFalse = "true";
                                                nRes = NetUtils.UpdateConfig("drive_amazon", sFalse, "config/www-cloud.properties");
                                                //get a new code, so throw out the old tokens
                                                nRes = NetUtils.UpdateConfig("amazon_token", "", "config/www-cloud.properties");
                                                nRes = NetUtils.UpdateConfig("amazon_token_refresh", "", "config/www-cloud.properties");
                                                //also clear the batch# from previous backupo
                                                nRes = NetUtils.UpdateConfig("amazon_batch", "", "config/www-cloud-batches.properties");
                                            }

                                        } break;

                                        case 9: {
                                            //store setting that came from page 9
                                            p("---------------");
                                            p("---------------analytics: '" + analytics + "' " + analytics.length() );
                                            p("---------------");
                                            if (analytics.equals("") && bAnalyticsGA) {
                                                p("Turning OFF Analytics.");
                                                bAnalyticsGA = false;
                                                String sFalse = "false";
                                                int nRes = UpdateConfig("events_ga", sFalse, "config/www-analytics.properties");
                                            }
                                            if (analytics.equals("on") && !bAnalyticsGA) {
                                                p("Turning ON Analytics.");
                                                bAnalyticsGA = true;
                                                String sFalse = "true";
                                                int nRes = UpdateConfig("events_ga", sFalse, "config/www-analytics.properties");
                                            }

                                        }
                                        case 4: {

                                        } break;
                                        case 5: {
                                            //store setting that came from page 5

                                            int nRes = UpdateConfig("smtphost", sMailHost, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            nRes = UpdateConfig("smtpport", sMailPort, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            nRes = UpdateConfig("pop3user", sMailFrom, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            nRes = UpdateConfig("pop3pw", sMailFromPassword, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            nRes = UpdateConfig("pop3host", sMailHostPOP, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            nRes = UpdateConfig("pop3port", sMailPortPOP, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            nRes = UpdateConfig("allowmail", sMailAllowMail, "config/www-mailer.properties");
                                            p("nres = " + nRes);
                                            nRes = UpdateConfig("sendmail", sMailSendMail, "config/www-mailer.properties");
                                            p("nres = " + nRes);
                                            nRes = UpdateConfig("scanmail", sMailScanMail, "config/www-mailer.properties");
                                            p("nres = " + nRes);
                                            nRes = UpdateConfig("notifymail", sMailNotify, "config/www-mailer.properties");
                                            p("nres = " + nRes);

                                            if (sMailScanMail.equals("on")) {
                                                int res = AddInbox("");
                                                p("res ADD INBOX: " + res);
                                            }

                                            BufferedWriter writer=new BufferedWriter(new FileWriter("../rtserver/config/allow.txt"));
                                            for(String account : qAccounts.split(";")){
                                                if(!account.isEmpty()){
                                                    p("Setup[5] Allow:"+account);
                                                    writer.write(account.startsWith("=")?account.substring(1):account);
                                                    writer.newLine();
                                                }
                                            }
                                            writer.close();

                                            writer=new BufferedWriter(new FileWriter("../mailer/config/sendaccounts.txt"));
                                            for(String account : sendAccounts.split(";")){
                                                if(!account.isEmpty()){
                                                    p("Setup[5] Send:"+account);
                                                    writer.write(account.startsWith("=")?account.substring(1):account);
                                                    writer.newLine();
                                                }
                                            }
                                            writer.close();

                                            writer=new BufferedWriter(new FileWriter("../mailer/config/mailgroups.txt"));
                                            for(String account : mailGroups.split(";")){
                                                if(!account.isEmpty()){
                                                    p("Setup[5] Mail group:"+account);
                                                    writer.write(account.startsWith("=")?account.substring(1):account);
                                                    writer.newLine();
                                                }
                                            }
                                            writer.close();
                                        }break;
                                    }
                                }
                            } else {
                                pw("WARNING: cSetupPage is empty.");
                            }

                            if(!sSetupPage.isEmpty()){
                                Integer nSetupPage = Integer.parseInt(sSetupPage);
                                p("Setup Page2 is: " + nSetupPage);

                                switch (nSetupPage) {

                                    case 0: {
                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");
                                        String sBuffer = loadFileStr(f);

                                        File f2 = new File (root + File.separator + "cass/eula.txt");
                                        String sEULABuffer = loadFileStr(f2);

                                        String sBuffer3 = sBuffer.replace("***REP***", sEULABuffer);

                                        byte[] kk = sBuffer3.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;
                                    } break;

                                    case 7: {
                                        UserCollection userCollection = UserCollection.getInstance();
                                        User admin = userCollection.getUserAdmin();

                                        String token = admin.getUsername();
                                        String res = "<div class=\"controls controls-row\"><span class=\"span2\">Username:</span><input class=\"span2\" id=\"adminuser\" name=\"adminuser\" type=\"text\" value=\"" + token + "\"></div>";

                                        res += "<div id=\"passdiv\">";
                                        res += "<div class=\"controls controls-row\"><span class=\"span2\">Password:</span><input class=\"span2\" id=\"adminpw1\" name=\"adminpw1\" type=\"password\" ></div>";
                                        res += "<div class=\"controls controls-row\"><span class=\"span2\">Confirm Password:</span> <input class=\"span2\" id=\"adminpw2\" name=\"adminpw2\" type=\"password\" ></div>";
                                        //                                            passdiv += "&nbsp;<a id=\"linktodispw\" href=\"javascript:toggleDisplayPassword();\">Display</a>";
                                        res += "</div>";

                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");

                                        String sBuffer = loadFileStr(f);
                                        sBuffer = sBuffer.replace("***REP6A***", res);
                                        byte[] kk = sBuffer.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;

                                    }break;

                                    case 1: {
                                        String sMode = GetConfig("mode", appendage + "../scrubber/config/" + "www-rtbackup.properties");
                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");

                                        String sBuffer = loadFileStr(f);
                                        String newChar1a = "";
                                        String newChar1b = "";
                                        if (sMode.equals("server")) {
                                            //server mode
                                            newChar1a = "selected";
                                        } else {
                                            //client mode
                                            newChar1b = "selected";
                                        }
                                        sBuffer = sBuffer.replace("***REP1A***", newChar1a);
                                        sBuffer = sBuffer.replace("***REP1B***", newChar1b);

                                        String sSignature = GetConfig("signature", appendage + "../scrubber/config/www-rtbackup.properties");

                                        String sAllow = GetConfig("allowpeer", appendage + "config/www-server.properties");
                                        String newChar2a = "";
                                        String newChar2b = "";
                                        String newChar2c = "";
                                        if (sAllow.equals("true")) {
                                            newChar2a = "selected";
                                        }
                                        if (sAllow.equals("false")) {
                                            newChar2b = "selected";
                                        }
                                        if (sAllow.equals("ask")) {
                                            newChar2c = "selected";
                                        }

                                        sBuffer = sBuffer.replace("***REP2A***", newChar2a);
                                        sBuffer = sBuffer.replace("***REP2B***", newChar2b);
                                        //String sBuffer6 = sBuffer5.replace("***REP2C***", newChar2c);

                                        String computername = getComputerName();


                                        if(sState.equals("NEW")){
                                            sBuffer = sBuffer.replace("***REP3***", computername);
                                        }else{
                                            sBuffer = sBuffer.replace("***REP3***", sSignature);
                                        }

                                        sBuffer = sBuffer.replace("***REP4***", sState);


                                        sBuffer = sBuffer.replace("***REP5***", computername);

                                        //                                            String serversJS = "";
                                        //                                            if(sState.equals("NEW")){
                                        //                                                serversJS = getAlteranteServers();
                                        //                                            }
                                        //                                            sBuffer = sBuffer.replace("***REP5***", serversJS);

                                        UserCollection userCollection = UserCollection.getInstance();
                                        User admin = userCollection.getUserAdmin();

                                        String token = admin.getUsername();
                                        String res;
                                        if(sState.equals("NEW")){
                                            res = "<div class=\"controls controls-row\"><span class=\"span2\">Username:</span><input class=\"span2\" id=\"adminuser\" name=\"adminuser\" type=\"text\" value=\"" + token + "\"></div>";
                                        }else{
                                            res = "<div class=\"controls controls-row\"><span class=\"span2\">Username:</span> <input class=\"span2\" style=\"display:none\" id=\"adminuser\" name=\"adminuser\" type=\"text\" value=\"" + token + "\"><span id=\"adminuserlabel\" class=\"span1\">  "
                                                    + token + "</span>&nbsp;&nbsp;&nbsp;<a id='linktoshowuser' href='#' onclick='showUsername();return false;'>Change admin username</a></div>";
                                        }

                                        token = admin.getPassword();
                                        String passdiv = "<div class=\"controls controls-row\"><span class=\"span2\">Password:</span><input class=\"span2\" id=\"adminpw1\" name=\"adminpw1\" type=\"password\" ></div>";
                                        passdiv += "<div class=\"controls controls-row\"><span class=\"span2\">Confirm Password:</span> <input class=\"span2\" id=\"adminpw2\" name=\"adminpw2\" type=\"password\" ></div>";
                                        //                                            passdiv += "&nbsp;<a id=\"linktodispw\" href=\"javascript:toggleDisplayPassword();\">Display</a>";
                                        if(sState.equals("NEW")){
                                            res += "<div id=\"passdiv\">";
                                        }else if (token != null && !token.isEmpty()) {
                                            res += "&nbsp;&nbsp;&nbsp;<a id=\"linktoshowpw\" href=\"javascript:showPassword();\">Change admin password</a>";
                                            res += "<div id=\"passdiv\" style=\"display:none\">";
                                            passdiv += "&nbsp;&nbsp;&nbsp;<a id=\"linktohidepw\"  href=\"javascript:hidePassword();\">Cancel change password</a>";
                                        }else{
                                            res += "<div id=\"passdiv\">";
                                        }
                                        res += passdiv;
                                        res += "</div>";

                                        sBuffer = sBuffer.replace("***REP6A***", res);

                                        ArrayList<User> users = userCollection.getUsersByRole("user");
                                        String re = "";
                                        String rejs = "";
                                        for (User user : users) {
                                            re+="<option value='"+user.getUsername()+"'>"+user.getUsername()+"</option>" ;
                                            rejs+="userPass['"+user.getUsername()+"'] = '';";
                                        }

                                        sBuffer = sBuffer.replace("***REP8A***", re);

                                        sBuffer = sBuffer.replace("***REP8B***", rejs);

                                        String allowotherusers = GetConfig("allowotherusers", "config/www-server.properties");
                                        if(allowotherusers.isEmpty()){
                                            allowotherusers = "false";
                                        }
                                        sBuffer = sBuffer.replace("***REP7***", allowotherusers);


                                        String allowremote = GetConfig("allowremote", "config/www-server.properties");
                                        String newChar9a = "";
                                        String newChar9b = "";
                                        String newChar10 = "";
                                        if (allowremote.equals("true")) {
                                            newChar9a = "selected";
                                            String sLink = "https://web.alterante.com/cass/index.htm?cluster=" + getClusterID();
                                            newChar10 = "<br>" + "Use this link to access this computer remotely:" + "<br>" +
                                                    "<a target=\"blank\" href=\"" + sLink + "\">" + sLink + "</a>" + "<br><br>" +
                                                    "<button id=\"getmodalbutton\" type=\"button\" class=\"btn\" onclick=\"getmodal();\">Share All Files on this Computer</button>";
                                        }else{
                                            newChar9b = "selected";
                                        }

                                        sBuffer = sBuffer.replace("***REP9A***", newChar9a);
                                        sBuffer = sBuffer.replace("***REP9B***", newChar9b);

                                        sBuffer = sBuffer.replace("***REP10***", newChar10);

                                        File f2 = new File (root + File.separator + "cass/remoteeula.txt");
                                        String sEULABuffer = loadFileStr(f2);

                                        sBuffer = sBuffer.replace("***REPEULA***", sEULABuffer);


                                        byte[] kk = sBuffer.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;

                                    }break;


                                    case 2:
                                    case 8: {


                                        String sMD5BlacklistTMP = NetUtils.calcMD5(appendage + "../scrubber/config/blacklist.txt");
                                        if (!sMD5BlacklistTMP.equals("ERROR")) {
                                            sMD5Blacklist = sMD5BlacklistTMP;
                                            p("MD5 = " + sMD5Blacklist);
                                            sBlackListOld = NetUtils.readFileIntoString(appendage + "../scrubber/config/blacklist.txt");
                                        }

                                        //generate page 2 dynamically

                                        String sRepFactor = GetConfig("rfactor", appendage + "../scrubber/config/www-rtbackup.properties");
                                        if (sRepFactor.length() == 0) {
                                            sRepFactor = "3"; //set default if param not available
                                        }

                                        String sScanNode = GetConfig("scannode", appendage + "../scrubber/config/www-rtbackup.properties");
                                        String sScanNode1Checked = "";
                                        p("scannode from file = " + sScanNode);
                                        if (sScanNode.equals("on")) {
                                            sScanNode1Checked="checked";
                                        }

                                        String sScanNode2 = GetConfig("scannode", appendage + "../scrubber/config/www-rtbackup2.properties");
                                        String sScanNode2Checked = "";
                                        p("scannode2 from file = " + sScanNode2);
                                        if (sScanNode2.equals("on")) {
                                            sScanNode2Checked="checked";
                                        }

                                        String sScanNode3 = GetConfig("scannode", appendage + "../scrubber/config/www-rtbackup3.properties");
                                        String sScanNode3Checked = "";
                                        p("scannode3 from file = " + sScanNode3);
                                        if (sScanNode3.equals("on")) {
                                            sScanNode3Checked="checked";
                                        }

                                        String sScanNode4 = GetConfig("scannode", appendage + "../scrubber/config/www-rtbackup4.properties");
                                        String sScanNode4Checked = "";
                                        p("scannode4 from file = " + sScanNode4);
                                        if (sScanNode4.equals("on")) {
                                            sScanNode4Checked="checked";
                                        }

                                        String sBackupMode1 = GetConfig("backupnode", appendage + "../scrubber/config/www-rtbackup.properties");
                                        String sBackup1Checked = "";
                                        p("sBackupMode from file = " + sBackupMode1);
                                        if (sBackupMode1.equals("yes")) {
                                            sBackup1Checked="checked";
                                        }

                                        String sBackupMode2 = GetConfig("backupnode", appendage + "../scrubber/config/www-rtbackup2.properties");
                                        String sBackup2Checked = "";
                                        p("sBackupMode2 from file = " + sBackupMode2);
                                        if (sBackupMode2.equals("yes")) {
                                            sBackup2Checked="checked";
                                        }

                                        String sBackupMode3 = GetConfig("backupnode", appendage + "../scrubber/config/www-rtbackup3.properties");
                                        String sBackup3Checked = "";
                                        p("sBackupMode3 from file = " + sBackupMode3);
                                        if (sBackupMode3.equals("yes")) {
                                            sBackup3Checked="checked";
                                        }

                                        String sBackupMode4 = GetConfig("backupnode", appendage + "../scrubber/config/www-rtbackup4.properties");
                                        String sBackup4Checked = "";
                                        p("sBackupMode4 from file = " + sBackupMode4);
                                        if (sBackupMode4.equals("yes")) {
                                            sBackup4Checked="checked";
                                        }

                                        String sSyncMode1 = GetConfig("syncnode", appendage + "../scrubber/config/www-rtbackup.properties");
                                        String sSync1Checked = "";
                                        p("sSyncMode from file = " + sSyncMode1);
                                        if (sSyncMode1.equals("yes")) {
                                            sSync1Checked="checked";
                                        }

                                        String syncRules1 = LoadSyncRules(appendage + "../scrubber/config/router1.txt", "1");


                                        String sSyncMode2 = GetConfig("syncnode", appendage + "../scrubber/config/www-rtbackup2.properties");
                                        String sSync2Checked = "";
                                        p("sSyncMode from file = " + sSyncMode2);
                                        if (sSyncMode2.equals("yes")) {
                                            sSync2Checked="checked";
                                        }

                                        String syncRules2 = LoadSyncRules(appendage + "../scrubber/config/router2.txt", "2");

                                        String sSyncMode3 = GetConfig("syncnode", appendage + "../scrubber/config/www-rtbackup3.properties");
                                        String sSync3Checked = "";
                                        p("sSyncMode from file = " + sSyncMode3);
                                        if (sSyncMode3.equals("yes")) {
                                            sSync3Checked="checked";
                                        }

                                        String syncRules3 = LoadSyncRules(appendage + "../scrubber/config/router3.txt", "3");

                                        String sSyncMode4 = GetConfig("syncnode", appendage + "../scrubber/config/www-rtbackup4.properties");
                                        String sSync4Checked = "";
                                        p("sSyncMode from file = " + sSyncMode4);
                                        if (sSyncMode4.equals("yes")) {
                                            sSync4Checked="checked";
                                        }

                                        String syncRules4 = LoadSyncRules(appendage + "../scrubber/config/router4.txt", "4");



                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");

                                        String sBuffer = loadFileStr(f);
                                        //                                    BufferedReader reader = new BufferedReader(new FileReader(f));
                                        //                                    StringBuilder result = new StringBuilder();
                                        //                                    try {
                                        //                                        char[]buf = new char[1024];
                                        //                                        int x = 0;
                                        //                                        while ((x = reader.read(buf)) != -1) {
                                        //                                            result.append(buf,0,x);
                                        //                                        }
                                        //                                    } finally {
                                        //                                        reader.close();
                                        //                                    }
                                        //
                                        //                                    String sBuffer = result.toString();
                                        //                                    p("String length = " + sBuffer.length());

                                        String sScanDir1 = GetScanDirectories("");
                                        String sScanDir2 = GetScanDirectories("2");
                                        String sScanDir3 = GetScanDirectories("3");
                                        String sScanDir4 = GetScanDirectories("4");

                                        String sBackupDir1 = GetBackupDirectories("");
                                        String sBackupDir2 = GetBackupDirectories("2");
                                        String sBackupDir3 = GetBackupDirectories("3");
                                        String sBackupDir4 = GetBackupDirectories("4");

                                        String sSyncDir1 = GetSyncDirectories("");
                                        String sSyncDir2 = GetSyncDirectories("2");
                                        String sSyncDir3 = GetSyncDirectories("3");
                                        String sSyncDir4 = GetSyncDirectories("4");

                                        String sBlackList1 = GetBlackList("");


                                        //unit 1 (scan)
                                        String sBuffer2 = sBuffer.replace("***REP***", sScanDir1);
                                        String sBuffer3 = sBuffer2.replace("***REP2***", sScanNode1Checked);

                                        String sMode = GetConfig("mode", appendage + "../scrubber/config/" + "www-rtbackup.properties");
                                        String slider = "";
                                        if (sMode.equals("server")) {
                                            slider =   "<span class=\"help-block\" >Please select how many copies of your files you would like stored accross your storage pool. </span>\n" +
                                                    "<input type=\"text\" class=\"span2\" value=\""+ sRepFactor +"\" name=\"rfactor\" id=\"slsvelocidad\" style='margin:0 auto auto 50px;' />\n" +
                                                    "<span id='speedtxt' class='active'>"+ sRepFactor +" copies</span><br>";
                                        }

                                        String sBuffer4 = sBuffer3.replace("***REP3***", slider);

                                        //unit 2 (scan)
                                        String sBuffer5 = sBuffer4.replace("***REPb***", sScanDir2);
                                        String sBuffer6 = sBuffer5.replace("***REP2b***", sScanNode2Checked);

                                        //unit 3 (scan)
                                        String sBuffer7 = sBuffer6.replace("***REPc***", sScanDir3);
                                        String sBuffer8 = sBuffer7.replace("***REP2c***", sScanNode3Checked);

                                        //unit 4 (scan)
                                        String sBuffer9 = sBuffer8.replace("***REPd***", sScanDir4);
                                        String sBuffer10 = sBuffer9.replace("***REP2d***", sScanNode4Checked);

                                        //unit 1 (backup)
                                        String sBuffer11 = sBuffer10.replace("***BAK***", sBackupDir1);
                                        String sBuffer12 = sBuffer11.replace("***BAK2***", sBackup1Checked);

                                        //unit 2 (backup)
                                        String sBuffer13 = sBuffer12.replace("***BAKb***", sBackupDir2);
                                        String sBuffer14 = sBuffer13.replace("***BAK2b***", sBackup2Checked);

                                        //unit 3 (backup)
                                        String sBuffer15 = sBuffer14.replace("***BAKc***", sBackupDir3);
                                        String sBuffer16 = sBuffer15.replace("***BAK2c***", sBackup3Checked);

                                        //unit 4 (backup)
                                        String sBuffer17 = sBuffer16.replace("***BAKd***", sBackupDir4);
                                        String sBuffer18 = sBuffer17.replace("***BAK2d***", sBackup4Checked);

                                        //unit 1 (sync)
                                        String sBuffer19 = sBuffer18.replace("***SNC***", sSyncDir1);
                                        String sBuffer20 = sBuffer19.replace("***SNC2***", sSync1Checked);
                                        sBuffer20 = sBuffer20.replace("***SNC3***", syncRules1);
                                        if(syncRules1.isEmpty()){
                                            sBuffer20 = sBuffer20.replace("***SNC4***", "style=\"display: none\"");
                                        }else{
                                            sBuffer20 = sBuffer20.replace("***SNC4***", "");
                                        }

                                        //unit 2 (sync)
                                        String sBuffer21 = sBuffer20.replace("***SNCb***", sSyncDir2);
                                        String sBuffer22 = sBuffer21.replace("***SNC2b***", sSync2Checked);
                                        sBuffer22 = sBuffer22.replace("***SNC3b***", syncRules2);
                                        if(syncRules2.isEmpty()){
                                            sBuffer22 = sBuffer22.replace("***SNC4b***", "style=\"display: none\"");
                                        }else{
                                            sBuffer22 = sBuffer22.replace("***SNC4b***", "");
                                        }

                                        //unit 3 (sync)
                                        String sBuffer23 = sBuffer22.replace("***SNCc***", sSyncDir3);
                                        String sBuffer24 = sBuffer23.replace("***SNC2c***", sSync3Checked);
                                        sBuffer24 = sBuffer24.replace("***SNC3c***", syncRules3);
                                        if(syncRules3.isEmpty()){
                                            sBuffer24 = sBuffer24.replace("***SNC4c***", "style=\"display: none\"");
                                        }else{
                                            sBuffer24 = sBuffer24.replace("***SNC4C***", "");
                                        }

                                        //unit 4 (sync)
                                        String sBuffer25 = sBuffer24.replace("***SNCd***", sSyncDir4);
                                        String sBuffer26 = sBuffer25.replace("***SNC2d***", sSync4Checked);
                                        sBuffer26 = sBuffer26.replace("***SNC3d***", syncRules4);
                                        if(syncRules4.isEmpty()){
                                            sBuffer26 = sBuffer26.replace("***SNC4d***", "style=\"display: none\"");
                                        }else{
                                            sBuffer26 = sBuffer26.replace("***SNC4d***", "");
                                        }

                                        //Blacklist
                                        String sBuffer27 = sBuffer26.replace("***BL1***", sBlackList1);

                                        sBuffer27 = sBuffer27.replace("***REPSTATE***", sState);



                                        String recommend = GetConfig("recommend", "config/www-server.properties");

                                        String recomendhtml = "";
                                        if(recommend.equals("true")){
                                            recomendhtml = "<legend>Wizard options</legend>\n" +
                                                    "<label class=\"checkbox\"><input id='ckstm' type=\"checkbox\" name=\"scantreemode\" onclick=\"scanTreeModeStartStop(this);\"  >Scan folders automatically and make recommendations for me</label>\n" +
                                                    "<br><br>";
                                        }

                                        sBuffer27 = sBuffer27.replace("***REPRECOM***", recomendhtml);

                                        String ndrives = GetConfig("ndrives", "config/www-server.properties");

                                        if(ndrives.isEmpty()){
                                            ndrives = "2";
                                        }

                                        sBuffer27 = sBuffer27.replace("***REPNDRIVES***", ndrives);


                                        String optionnodes = "";
                                        if(sMode.equals("client")){
                                            String sSignature = GetConfig("signature", appendage + "../scrubber/config/www-rtbackup.properties");
                                            String urlgetnodes = "/cass/getnodes.fn";
                                            String urlserver  = getAlteranteServerURL(sSignature);
                                            urlgetnodes = urlserver + urlgetnodes;
                                            NetUtils.getfile(urlgetnodes, "getnodesext.fn", 3, 500, 10000);
                                            optionnodes = loadFileStr(new File("getnodesext.fn"));
                                        }else{
                                            optionnodes = getnodesfn();
                                        }

                                        sBuffer27 = sBuffer27.replace("***SNCNODES***", optionnodes);

                                        FileInputStream fileExtensions = new FileInputStream(appendage + "../scrubber/config/FileExtensions_All.txt");
                                        Scanner objScanner = new Scanner(fileExtensions);
                                        String res = "";

                                        while (objScanner.hasNext()) {
                                            String line = objScanner.nextLine();


                                            StringTokenizer stl = new StringTokenizer(line.trim(), ",", true);

                                            String key = stl.nextToken();

                                            if (!key.equals("@")) {
                                                res+=" <option value=\""+key+"\">"+key+"</option>";
                                            }
                                        }

                                        sBuffer27 = sBuffer27.replace("***SNCFILEEXT***", res);

                                        byte[] kk = sBuffer27.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;


                                    } break;
                                    case 3: {
                                        //generate page 3 dynamically
                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");
                                        String sBuffer = loadFileStr(f);

                                        String newChar = GetFileExtensions();
                                        String sBuffer2 = sBuffer.replace("***REP***", newChar);

                                        sBuffer2 = sBuffer2.replace("***REPSTATE***", sState);

                                        byte[] kk = sBuffer2.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;

                                    }  break;

                                    case 10: {
                                        //generate page 10 dynamically (cloud drive)

                                        String sMode = NetUtils.getConfig("drive_amazon", "config/www-cloud.properties");
                                        String sChecked = "";
                                        p("Smode from file = " + sMode);
                                        if (sMode.equals("true")) {
                                            sChecked="checked";
                                        }

                                        String sCode = NetUtils.getConfig("amazon_code", "config/www-cloud.properties");

                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");
                                        String sBuffer = loadFileStr(f);
                                        String sBuffer2 = sBuffer.replace("***REPC***", sChecked);
                                        String sBuffer3 = sBuffer2.replace("***REP1***", sCode);

                                        String sRep = "Save";
                                        if (code.length() > 0) {
                                            sRep = "Home";
                                        }
                                        String sBuffer4 = sBuffer3.replace("***REP2***", sRep);

                                        String sBuffer5 = sBuffer4.replace("***REP3***", Integer.toString(port));

                                        byte[] kk = sBuffer5.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;

                                        break;
                                    }
                                    case 9: {
                                        //generate page 9 dynamically (privacy)

                                        String sMode = GetConfig("events_ga", "config/www-analytics.properties");
                                        String sChecked = "";

                                        p("Smode from file = " + sMode);
                                        if (sMode.equals("true")) {
                                            sChecked="checked";
                                        }

                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");

                                        String sBuffer = loadFileStr(f);

                                        String sBuffer2 = sBuffer.replace("***REPC***", sChecked);

                                        byte[] kk = sBuffer2.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;
                                        break;

                                    }
                                    case 4: {

                                        //generate page 4 dynamically

                                        String sMode = GetConfig("backupnode", appendage + "../scrubber/config/www-rtbackup.properties");
                                        String sChecked = "";

                                        p("Smode from file = " + sMode);
                                        if (sMode.equals("yes")) {
                                            sChecked="checked";
                                        }

                                        sMode = GetConfig("syncnode", appendage + "../scrubber/config/www-rtbackup.properties");
                                        String sChecked2 = "";

                                        p("Syncmode from file = " + sMode);
                                        if (sMode.equals("yes")) {
                                            sChecked2="checked";
                                        }



                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");

                                        String sBuffer = loadFileStr(f);
                                        //                                    BufferedReader reader = new BufferedReader(new FileReader(f));
                                        //                                    StringBuilder result = new StringBuilder();
                                        //                                    try {
                                        //                                        char[]buf = new char[1024];
                                        //                                        int x = 0;
                                        //                                        while ((x = reader.read(buf)) != -1) {
                                        //                                            result.append(buf,0,x);
                                        //                                        }
                                        //                                    } finally {
                                        //                                        reader.close();
                                        //                                    }
                                        //
                                        //                                    String sBuffer = result.toString();
                                        //                                    p("String length = " + sBuffer.length());

                                        String newCharBackup = GetBackupDirectories("");
                                        String newCharSync = GetSyncDirectories();

                                        String sBuffer2 = sBuffer.replace("***REP***", newCharBackup);
                                        String sBuffer3 = sBuffer2.replace("***REP2***", sChecked);
                                        String sBuffer4 = sBuffer3.replace("***REP3***", newCharSync);
                                        String sBuffer5 = sBuffer4.replace("***REP4***", sChecked2);

                                        byte[] kk = sBuffer5.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;
                                    } break;

                                    case 5: {

                                        p(shareKey);
                                        p(shareType);


                                        //generate page 5 dynamically

                                        File f = new File (root + File.separator + "cass/setup" + sSetupPage + ".htm");
                                        String sBuffer = loadFileStr(f);




                                        sBuffer = GetEmailInfo(sBuffer);

                                        sBuffer = GetEmailDomainsInfo(sBuffer);


                                        String newChar = LoadAccounts("../rtserver/config/allow.txt");//GetEmailInfo();
                                        sBuffer = sBuffer.replace("***REPA1***", newChar);

                                        sBuffer = LoadAccountsWithGroups(sBuffer);//GetEmailInfo();

                                        newChar = LoadMailGroups();
                                        sBuffer = sBuffer.replace("***REPB2***", newChar);

                                        sBuffer = sBuffer.replace("***REPSTATE***", sState);

                                        sBuffer = sBuffer.replace("***REPOPENMODAL***", shareOpenmodal);
                                        sBuffer = sBuffer.replace("***REPTYPE***", shareType);
                                        sBuffer = sBuffer.replace("***REPKEY***", shareKey);
                                        if(!shareType.isEmpty() && !shareKey.isEmpty()){
                                            String link = "alterante://access?token=" + ShareController.getInstance().getStoredShareToken(shareKey).getShare_token();
                                            sBuffer = sBuffer.replace("***REPLINK***", link);
                                        }

                                        byte[] kk = sBuffer.getBytes();
                                        outFile.write(kk);

                                        bServeStatic = false;


                                    } break;
                                    case 6: {
                                        //page 6

                                        UpdateConfig("state", "SCAN", "../rtserver/config/www-setup.properties");


                                    } break;

                                }
                            }
                        }else {
                            String res = "<p>" + "Please login! </p>";
                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            bServeStatic = false;

                        }
                        String filename = root + File.separator + "cass/setup" + sSetupPage + ".htm";
                        is = new FileInputStream(filename);

                        if (bServeStatic) {
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }
                        } else {
                            p("Skip Serve static.");
                        }
                        outFile.close();
                    }
// ***************************************************
// testemail.fn
// ***************************************************
                    if (epName.equals("testemail.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)

                        MailerFuncs mf = new MailerFuncs();

                        String res ="";
                        try{

                            mf.justConnectSMTP(sMailHost, sMailPort, sMailFrom,sMailFromPassword);
                            res = "SMTP configuration is OK. ";
                        }catch (MessagingException e) {
                            p("smtp: connection fails");
                            p(e.getMessage());
                            res = "Your SMTP configuration is NOT OK. Please check. ";
                        }


                        try{

                            mf.justConnectPop3(sMailHostPOP, sMailFrom, sMailFromPassword, sMailPortPOP);
                            res += "POP3 configuration is OK.";
                        }catch(Exception e){
                            p("pop3: connection fails");
                            p(e.getMessage());
                            res += "Your POP3 configuration is NOT OK. Please check.";
                        }

                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();

                    }

                    if (epName.equals("getalteranteservers.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        String serversJS = getAlteranteServers();

                        byte[] kk = serversJS.getBytes();
                        outFile.write(kk);
                        outFile.close();

                    }


// ***************************************************
// setconfig.htm
// ***************************************************

                    if (epName.equals("setconfig.htm") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            if (us != null) {
                                User user = UserCollection.getInstance().getUsersByName(us.getUsername());
                                if (user != null && user.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                String res2 = "";
                                res2 += write_config(fname);
                                p(res2);
                                String resp = "Settings have been updated.";
                                byte[] kk = resp.getBytes();
                                outFile.write(kk);
                            }
                        }
                    }

// ***************************************************
// nodestats.htm
// ***************************************************

                    if (epName.equals("nodestats.htm")) {
                        if (bPasswordValid && bUserAuthenticated) {


                            String res = "";
                            String res2 = "";
                            res = wf.echonode("nodes", dbmode);

                            res2 += "<html>";
                            res2 += "<link href=\"bootstrap/css/bootstrap.min.css\" rel=\"stylesheet\">";
                            res2 += "<table class=\"table table-striped\">";

                            res2 += "<tr>" +
                                    "<th>MachineName</th>" +
                                    "<th>UUID</th>" +
                                    "<th>IP Address</th>" +
                                    "<th>IP Port</th>" +
                                    "<th>Netty Port</th>" +
                                    "<th>Free Space (GB)</th>" +
                                    "<th>Backup?</th>" +
                                    "<th>LastBat</th>" +
                                    "<th>LastSeq</th>" +
                                    "<th>LastPing</th>" +
                                    "<th>Sync?</th>" +
                                    "<th>Scan?</th>" +
                                    "<th>Settings</th>" +
                                    "<th>Setup</th>" +
                                    "</tr>";

                            Scanner scan = new Scanner(res);
                            while (scan.hasNextLine()) {
                                String nLine = scan.nextLine();
                                p("processing line '" + nLine + "'");
                                String delimiter = ",";
                                StringTokenizer stl = new StringTokenizer(nLine.trim(), delimiter, true);

                                String sNodeID = "";
                                String sNodeIP = "";
                                String sNodePort = "";
                                String sNodeNettyPort = "";
                                String sNodeBackup = "";
                                String sNodeFree = "";
                                String sNodeSync = "";
                                String sNodeLastBatch = "";
                                String sNodeLastSeq = "";
                                String sNodeLastPing = "";
                                String sNodeScan = "";
                                String sNodeMachine = "";

                                try {
                                    sNodeID = stl.nextToken();
                                    stl.nextToken();
                                    sNodeIP = stl.nextToken();
                                    stl.nextToken();
                                    sNodePort = stl.nextToken();
                                    stl.nextToken();
                                    sNodeNettyPort = stl.nextToken();
                                    stl.nextToken();
                                    sNodeBackup = stl.nextToken();
                                    stl.nextToken();
                                    sNodeFree = stl.nextToken();
                                    stl.nextToken();
                                    sNodeSync = stl.nextToken();
                                    stl.nextToken();
                                    sNodeLastBatch = stl.nextToken();
                                    stl.nextToken();
                                    sNodeLastSeq = stl.nextToken();
                                    stl.nextToken();
                                    sNodeLastPing = stl.nextToken();
                                    stl.nextToken();
                                    sNodeMachine = stl.nextToken();

                                    SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss aaa");
                                    sNodeLastPing = sdf.format(Long.valueOf(sNodeLastPing).longValue());

                                } catch (Exception e) {
                                    e.printStackTrace();
                                }

                                double lFree = 0;
                                DecimalFormat df = new DecimalFormat("###,###.##");
                                try {
                                    lFree = Double.parseDouble(sNodeFree) / 1024 / 1024 / 1024;
                                } catch (Exception e) {
                                    e.printStackTrace();
                                }
                                p("lFree: '" + lFree + "'");

                                String sLink = "http://" + sNodeIP + ":" + sNodePort + "/cass/getconfig.htm?inst=1";
                                String sLink2 = "http://" + sNodeIP + ":" + sNodePort + "/cass/getconfig.htm?inst=2";
                                String sLink3 = "http://" + sNodeIP + ":" + sNodePort + "/cass/getconfig.htm?inst=3";
                                String sLink4 = "http://" + sNodeIP + ":" + sNodePort + "/cass/getconfig.htm?inst=4";
                                String sLink5 = "http://" + sNodeIP + ":" + sNodePort + "/cass/getconfig.htm?inst=5";

                                String sLinkWiz = "http://" + sNodeIP + ":" + sNodePort + "/cass/setup.htm?spage=1";
                                res2 += "<tr>" +
                                        "<td>" + sNodeMachine + "</td>" +
                                        "<td>" + sNodeID + "</td>" +
                                        "<td>" + sNodeIP + "</td>" +
                                        "<td>" + sNodePort + "</td>" +
                                        "<td>" + sNodeNettyPort + "</td>" +
                                        "<td>" + df.format(lFree) + "</td>" +
                                        "<td>" + sNodeBackup + "</td>" +
                                        "<td>" + sNodeLastBatch + "</td>" +
                                        "<td>" + sNodeLastSeq + "</td>" +
                                        "<td>" + sNodeLastPing + "</td>" +
                                        "<td>" + sNodeSync + "</td>" +
                                        "<td>" + sNodeScan + "</td>" +
                                        "<td>" + "<a href=" + "\"" + sLink + "\"" + ">Config</a>" + "&nbsp" +
                                        "<a href=" + "\"" + sLink2 + "\"" + ">Client2</a>" + "&nbsp" +
                                        "<a href=" + "\"" + sLink3 + "\"" + ">Client3</a>" + "&nbsp" +
                                        "<a href=" + "\"" + sLink4 + "\"" + ">Client4</a>" + "&nbsp" +
                                        "<a href=" + "\"" + sLink5 + "\"" + ">Server</a>" + "</td>" +
                                        "<td>" + "<a href=" + "\"" + sLinkWiz + "\"" + ">Config</a>" + "</td>" +
                                        "</tr>";

                            }

                            res2 += "</table>";
                            res2 += "<html>";
                            byte[] kk = res2.getBytes();
                            outFile.write(kk);
                        } else {
                            String res2 = "";
                            res2 += "Login required(nodestats).</p>";
                            byte[] kk = res2.getBytes();
                            outFile.write(kk);
                        }
                        outFile.close();
                    }


                    if (epName.equals("nodeinfo.fn")) {
                        if (bUserAuthenticated) {
                            p("Processing NodeInfo()");
                            String res2 = getNodeInfo();
                            p("res2 len = " + res2.length());
                            byte[] kk = res2.getBytes();
                            outFile.write(kk);
                        }
                    }

                    if (epName.equals("getnodes.fn")) {
                        if (bUserAuthenticated) {
                        String res2 = getnodesfn();
                        byte[] kk = res2.getBytes();
                        outFile.write(kk);
                        } // end bUserAuthenticated getnodes
                    }

                    if (epName.equals("getextensions.fn")) {
                        if (bUserAuthenticated) {
                        String res2 = getExtensions();
                        byte[] kk = res2.getBytes();
                        outFile.write(kk);
                        } // end bUserAuthenticated getextensions
                    }

                    if (epName.equals("getfileextensions.fn")) {
                        if (bUserAuthenticated) {
                        FileInputStream fileExtensions = new FileInputStream(appendage + "../scrubber/config/FileExtensions_All.txt");
                        Scanner objScanner = new Scanner(fileExtensions);
                        String res = "";

                        while (objScanner.hasNext()) {
                            String line = objScanner.nextLine();


                            StringTokenizer stl = new StringTokenizer(line.trim(), ",", true);

                            String key = stl.nextToken();

                            if (!key.equals("@")) {
                                res += "extensions.push('" + key + "');";
                            }
                        }
                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        } // end bUserAuthenticated getfileextensions
                    }
// ***************************************************
// Batch stats (cass7.php)
// ***************************************************

                    // Batch stats
                    if (epName.equals("cass7.php")) {
                        if (bPasswordValid && bUserAuthenticated) {

                            String res = "";
                            //Date ts_start = Calendar.getInstance().getTime();
                            for (i=0;i<8;i++) {
                                Calendar cal = Calendar.getInstance();
                                cal.add(Calendar.DATE, -i);
                                SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd");
                                String sDate = sdf.format(cal.getTime());
                                //p("***id sDate #: " + sDate);

                                boolean bRetry = true;
                                res = "";
                                while (bRetry) {
                                    res = "<b>" + sDate + "</b><br>";
                                    res += wf.getbatches(sDate, sPassword, sView, sFileType, sDaysBack, sNumCol, sNumObj, dbmode, sScreenSize);
                                    res += "<br>";
                                    if (!res.contains("ERROR_")) {
                                        bRetry = false;
                                    } else {
                                        //error;
                                        pw(res + " SLEEPING BEFORE RETRY");
                                        long lSleep = 100;
                                        try {
                                            Thread.sleep(lSleep);
                                        } catch (Exception ex) {

                                        }
                                    }
                                }
                                byte[] kk = res.getBytes();
                                outFile.write(kk);
                            }

                            String sEnd  = "\n</body></html>\n";
                            outFile.write(sEnd.getBytes());

                            outFile.close();
                        } else {
                            String res2 = "";
                            res2 += "Login required(batchstats).</p>";
                            byte[] kk = res2.getBytes();
                            outFile.write(kk);
                        }
                    }

                    //query.fn (mobile device)
                    if (epName.equals("query.fn")) {
                        UserSession us = uuidmap.get(sAuthUUID);

                        if (bUserAuthenticated && (us == null || !us.isRemote())){
                            InetAddress clientIP = NetUtils.getLocalAddressNonLoopback2();
                            String LocalIP = "127.0.0.1";
                            if (clientIP != null) {
                                LocalIP = clientIP.getHostAddress();
                            }

                            //UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }
                            String ClientIP = s.getInetAddress().getHostAddress();
                            boolean bOrderAsc = true;
                            p("sSortOrder[2]: '" + sSortOrder + "'");
                            if (sSortOrder.equalsIgnoreCase("desc")) bOrderAsc = false;
                            p("bOrderAsc[2]: " + bOrderAsc);

                            String res = wf.echoh2mobile(sFoo2,
                                    root.toString(),
                                    sNumObj,
                                    sFileType,
                                    sNumCol,
                                    sPassword,
                                    sDaysBack,
                                    sDateStart,
                                    LocalIP,
                                    Integer.toString(port),
                                    bCloudHosted,
                                    bAWSHosted,
                                    ClientIP,
                                    dbmode,
                                    sUser,
                                    bWritePerfLog,
                                    bBase64Pic,
                                    10,
                                    sScreenSize,
                                    bOrderAsc);

                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }else{

                            //try to see if a remote session
                            if (us != null && us.isRemote()) {
                                p("@@@@@******* REMOTE QUERY.FN!!!!");
                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());

                                String returned = ra.remoteQuery(sFileType, sDaysBack, sFoo2, "json", sNumObj, sDateStart);

                                p("@@@@@******* len returned = " + returned.length());

                                byte[] kk = returned.getBytes();
                                outFile.write(kk);
                                outFile.close();

//                                 if(!returned.startsWith("ERROR")){
//                                    StringBuilder sb = HtmlFromJSON.getHTML(returned, sFoo2, sDateStart, sFileType, sDaysBack, sNumObj, sNumCol, password, sView, sScreenSize, us,  Integer.parseInt(sPage), previousDate);
//                                    sb.append(HtmlFromJSON.getTagsRemote(ra.remoteGetTags()));
//
//                                    res = sb.toString();
//                                 } else{
//                                    res = returned;
//                                 }

                            } else {
                                byte[] kk = "".getBytes();
                                outFile.write(kk);
                                outFile.close();
                            }

                        }


                    }

                    //sidebar.fn (mobile device)
                    if (epName.equals("sidebar.fn")) {
                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);
                            if (us != null && us.isRemote()) {
                                p("REMOTE SIDEBAR");
                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());
                                String param = fname.split("sidebar.fn\\?")[1];
                                p("REMOTE SIDEBAR PARAM: '" + param + "'");
                                String json = ra.remoteSidebar();
                                outFile.write(json.getBytes());
                                outFile.close();
                            } else {
                                String sUser;
                                if(us != null){
                                    sUser = us.getUsername();
                                }else{
                                    sUser = null;
                                }
                                String ClientIP = s.getInetAddress().getHostAddress();
                                String res = wf.echoh2mobile(sFoo2,
                                        root.toString(),
                                        sNumObj,
                                        sFileType,
                                        sNumCol,
                                        sPassword,
                                        sDaysBack,
                                        sDateStart,
                                        LocalIP,
                                        Integer.toString(port),
                                        bCloudHosted,
                                        bAWSHosted,
                                        ClientIP,
                                        dbmode,
                                        sUser,
                                        bWritePerfLog,
                                        bBase64Pic,
                                        11,
                                        sScreenSize,
                                        true);
                                byte[] kk = res.getBytes();
                                outFile.write(kk);
                                outFile.close();
                            }

                        }
                    }
                    if (epName.equals("checkuseruuid.fn")) {
                        if (bUserAuthenticated) {
                        // SECURITY (#3722): answer only for the token that authenticated this request. A cookie
                        // session plus ?uuid=<other> used to reveal whose token <other> is. The Netty client check
                        // (?uuid=<token>, no cookie) still works: there sAuthUUID == sUUID.
                        UserSession userSession = (sUUID.isEmpty() || sUUID.equals(sAuthUUID)) ? uuidmap.get(sAuthUUID) : null;
                        if(userSession != null){
                            byte[] kk = userSession.getUsername().getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }
                        } // end bUserAuthenticated checkuseruuid
                    }

                    // getfileinfo.fn - Returns JSON with file metadata for a given MD5
                    if (epName.equals("getfileinfo.fn")) {
                        p("-----------------getfileinfo.fn");
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser = us != null ? us.getUsername() : null;

                            InetAddress clientIP = NetUtils.getLocalAddressNonLoopback2();
                            String LocalIP = "127.0.0.1";
                            if (clientIP != null) {
                                LocalIP = clientIP.getHostAddress();
                            }

                            // sMD5 parameter contains the file hash - validate format
                            if (sMD5 == null || !sMD5.matches("[a-fA-F0-9]+")) {
                                String res = "{\"error\": \"Invalid md5 parameter\"}";
                                byte[] kk = res.getBytes();
                                outFile.write(kk);
                                outFile.close();
                            } else {
                            // Load thumbnail dir if not loaded yet
                            if(THUMBNAIL_OUTPUT_DIR==null || THUMBNAIL_OUTPUT_DIR.trim().length()==0){
                                loadPropsProcessor();
                            }
                            String res = wf.getFileInfo(sMD5, sUser, LocalIP, Integer.toString(port), dbmode, THUMBNAIL_OUTPUT_DIR);
                            byte[] kk = res.getBytes("UTF-8");
                            outFile.write(kk);
                            outFile.close();
                            } // end md5 valid
                        } else {
                            String res = "{\"error\": \"Authentication required\"}";
                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }
                    }

                    if (epName.equals("getfile.fn") || epName.equals("getfilepart.fn")) {
                        p("-----------------getfile.fn");
                        long chunk_size = filechunk_size;
                        long chunk_offset = filechunk_offset;
                        boolean file_partial = false;
                        if ((epName.equals("getfilepart.fn")) || (epName.equals("getfile.fn") && chunk_size > 0)) {
                            file_partial = true;
                        }

                        if (bUserAuthenticated){

                            UserSession us = uuidmap.get(sAuthUUID);
                            if(us != null && (us.isRemote() || isValidMultiClusterID(sMultiClusterID))){
                                p("@@@@!!!! REMOTE GET FILE");
                                RemoteAccess ra =null;
                                if(isValidMultiClusterID(sMultiClusterID)){
                                    ra=MultiClusterManager.getInstance().getRA(us.getUsername(), sMultiClusterID);
                                }else{
                                    ra=new RemoteAccess(us.getRemoteCluster());
                                    ra.setUuid(us.getUuid());
                                }

                                String sRemoteFile = "";
                                if (file_partial) {
                                    sRemoteFile = sNamer + "&filechunk_size=" + filechunk_size + "&filechunk_offset=" + filechunk_offset;
                                } else {
                                    sRemoteFile = sNamer;
                                }
                                p(">>>>>>>> Remote GetFile sNamer = '" + sNamer + "'");
                                byte[] sMessage = ra.remoteFile(sRemoteFile);
                                if (sFileExt.length() > 0) {
                                    sGetFileExt = "." + sFileExt;
                                    sGetFileName = sFileName;
                                } else {
                                    sGetFileExt = ".jpeg";
                                }
                                p("Extension = " + sGetFileExt);
                                p("isAesEncrypt = " + us.isAesecrypt());
                                p("sMessage len = " + sMessage.length);
                                if(isValidMultiClusterID(sMultiClusterID)){
                                    FileOutputStream encFile = new FileOutputStream("tmp/enc" + sNamer, false);
                                    encFile.write(sMessage);
                                    encFile.close();


                                    CryptLib _crypt = new CryptLib(ra.getAssize());
                                    //String key = CryptLib.SHA256(ra.getKeyPassword(), ra.getAssize());
                                    String key = ra.getKeyPassword();

                                    _crypt.decryptFile("tmp/enc" + sNamer, "tmp/dec" + sNamer, key, ra.getIv()); //decrypt

                                    FileInputStream decFile = new FileInputStream("tmp/dec" + sNamer);
                                    decFile.read(sMessage);
                                }else
                                if(us.isAesecrypt()){
                                    FileOutputStream encFile = new FileOutputStream("tmp/enc" + sNamer, false);
                                    encFile.write(sMessage);
                                    encFile.close();


                                    CryptLib _crypt = new CryptLib(us.getAessize());

                                    //String key = CryptLib.SHA256(us.getPasswordkey(), us.getAessize());
                                    String key = us.getPasswordkey();

                                    p("passwordkey = '" + us.getPasswordkey() + "' " + us.getPasswordkey().length());
                                    p("aesize      = '" + us.getAessize());
                                    p("key         = '" + key + "' " + key.length());


                                    _crypt.decryptFile("tmp/enc" + sNamer, "tmp/dec" + sNamer, key, us.getIv()); //decrypt

                                    FileInputStream decFile = new FileInputStream("tmp/dec" + sNamer);
                                    decFile.read(sMessage);

                                }
                                p("Len file = " + sMessage.length);

                                outFile.write(sMessage);
                                outFile.close();

                            }else{

                                p("@@@@@@@@@@@@ --- !!!! LOCAL GET FILE");

                                String ClientIP = s.getInetAddress().getHostAddress();
                                //String res = wf.echoh2mobileac(sFoo2, dbmode, ClientIP, sFileType, sNumObj, LocalIP, Integer.toString(port));

                                p(" **** sNamer       : " + sNamer);
                                p(" **** sFileName    : " + sFileName);
                                p(" **** sFoo2        : " + sFoo2);
                                p(" **** LocalIP      : " + LocalIP);
                                p(" **** port         : " + port);
                                p(" **** bCloudHosted :" + bCloudHosted);
                                p(" **** ClientIP     :" + ClientIP);
                                p(" **** dbMode       :" + dbmode);


                                // FIX #1 (2026-06-11): serve a locally-present file straight from disk,
                                // BEFORE consulting the node-IP resolver. getfile_mobile round-trips through
                                // isNodeAvailable()/fileexist over HTTP to a registered node IP; a stale or
                                // unreachable IP (network change, ghost-owner UUID) made it return TIMEOUT,
                                // which skipped the local-serve shortcut below and returned the 33-byte md5
                                // fallback for a file sitting on this very disk. A local file needs no node
                                // IP at all. See internal/INVESTIGATION_260611.md.
                                // FIX #1b (2026-06-11): prefer the FIRST Super2/paths entry that actually
                                // exists on disk, so a MOVED file (stale old entry + current entry, in any
                                // order) serves straight from disk. Falls back to the legacy last-entry
                                // path for the resolver/logging when nothing local exists.
                                String pathgetfile = "";
                                boolean bServeLocal = false;
                                try {
                                    pathgetfile = wf.getlocalfilepath_existing(sNamer);   // "" if no entry exists on disk
                                    bServeLocal = (pathgetfile != null && pathgetfile.length() > 0);
                                } catch (Exception exLocal) { }
                                if (!bServeLocal) {
                                    pathgetfile = wf.getlocalfilepath(sNamer);            // legacy last-entry path
                                }

                                // SECURITY (#3111): enforce the folder ACL for the session user on the
                                // resolved local path (open by default; denied only when a governing ACL
                                // excludes the user). Admins bypass. On denial, route into the existing
                                // not-found handling below by leaving pathgetfile empty + urlgetfile set.
                                boolean aclDenyGetfile = false;
                                if (!isRequestAdmin(sAuthUUID, bUserAuthenticated)
                                        && pathgetfile != null && !pathgetfile.isEmpty()) {
                                    String aclFolder = new File(pathgetfile).getParent();
                                    String aclUser = (us != null) ? us.getUsername() : null;
                                    if (aclFolder != null && !userCanReadFolder(aclFolder, aclUser, false)) {
                                        pw("[acl] getfile.fn denied by folder ACL user=" + aclUser + " md5=" + sNamer + " folder=" + aclFolder);
                                        sec("acl_denied", secPath, 403);
                                        aclDenyGetfile = true;
                                    }
                                }

                                String urlgetfile;
                                if (aclDenyGetfile) {
                                    urlgetfile = "FILENOTFOUND";   // reuse existing not-found path = empty serve
                                    pathgetfile = "";
                                } else if (bServeLocal) {
                                    urlgetfile = "LOCAL";   // sentinel: bypass the IP resolver entirely
                                    log("[getfile.fn] FIX#1 served from local disk (no node-IP probe) md5=" + sNamer + " path=" + pathgetfile, 0);
                                } else {
                                    urlgetfile = wf.getfile_mobile(sNamer, sFileName, sFoo2, LocalIP, Integer.toString(port), bCloudHosted, ClientIP, dbmode);
                                    log("[getfile.fn] not local; node-IP resolver returned '" + urlgetfile + "' md5=" + sNamer + " LocalIP=" + LocalIP, 0);
                                }

                                p("url getfile = " + urlgetfile);

                                if (!urlgetfile.equals("ERROR") && !urlgetfile.equals("FILENOTFOUND") && !urlgetfile.equals("TIMEOUT")) {
                                    String sTmpFileName = "tmp/" + sNamer;
                                    File fh = new File("tmp/");
                                    fh.mkdirs();

                                    p("********pathgetfile**********:" + pathgetfile);

                                    int gf = 1;
                                    File f = new File(pathgetfile);
                                    if (f.exists()) {
                                        //if local file exists, use it as the temp file instead of remote http get
                                        p("file exists locally... skipping http/get");
                                        sTmpFileName = pathgetfile;
                                    } else {
                                        p("local file not exist. doing get....");
                                        gf = NetUtils.getfile(urlgetfile, sTmpFileName, 3, 500, 10000);
                                        p("res getfile = " + gf);
                                    }

                                    // sGetFileExt: when serving local (urlgetfile=="LOCAL") there is no URL
                                    // to parse — derive the extension from the sFileExt URL param, falling
                                    // back to the local path, then a safe default. (Parsing "LOCAL" with
                                    // lastIndexOf('.') would throw StringIndexOutOfBounds.)
                                    if (urlgetfile.lastIndexOf(".") < 0) {
                                        if (sFileExt != null && sFileExt.length() > 0) {
                                            sGetFileExt = "." + sFileExt;
                                        } else {
                                            String cleanPath = pathgetfile;
                                            while (cleanPath.endsWith("/")) cleanPath = cleanPath.substring(0, cleanPath.length() - 1);
                                            if (cleanPath.lastIndexOf(".") >= 0) {
                                                sGetFileExt = cleanPath.substring(cleanPath.lastIndexOf("."));
                                            } else {
                                                sGetFileExt = ".jpeg";
                                            }
                                        }
                                    } else {
                                        sGetFileExt = urlgetfile.substring(urlgetfile.lastIndexOf("."), urlgetfile.length());
                                    }
                                    p("sGetFileExt = " + sGetFileExt);

                                    String aesencrypt = aesEncryptConfig();

                                    p("@@@@@@@@@@@@ ---- aesencrypt : " + aesencrypt);
                                    p("@@@@@@@@@@@@ ---- bMobile    : " + bMobile);
                                    p("@@@@@@@@@@@@ ---- aes pwLength    : " + us.getPasswordkey().length());

                                    if (us.getPasswordkey().length() == 0) aesencrypt = "false";
                                    if (!bMobile) aesencrypt = "false";

                                    p("@@@@@@@@@@@@ ---- aencrypt   : " + aesencrypt);

                                    //                            String aessizeString = GetConfig("aessize", "config/www-server.properties");
                                    //                            int aessize = -1;
                                    //                            if(aessizeString != null && !aessizeString.isEmpty())
                                    //                                aessize = new Integer(aessizeString);
                                    int aessize = 128;

                                    if(aesencrypt != null && aesencrypt.equals("true") && aessize > -1){

                                        try {
                                            p("encrypt file ");
                                            p("@@@@@@@@@@@@ ---- bMobile   : " + bMobile);
                                            p("@@@@@@@@@@@@ ---- key size:     : " + aessize);
                                            p("@@@@@@@@@@@@ ---- password key  : '" + us.getPasswordkey() + "'");

                                            CryptLib _crypt = new CryptLib(aessize);
                                            if(us != null){

                                                //String key = CryptLib.SHA256(us.getPasswordkey(), aessize);
                                                String key = us.getPasswordkey();


                                                String iv = us.getIv();
                                                p("key = '" + key + "'");
                                                p("iv  = '" + iv + "'");

                                                String sTmpFileNameEnc = "tmp/enc" + sNamer + "." + us.getUuid();
                                                File fe = new File(sTmpFileNameEnc);
                                                if (fe.exists()) {
                                                    p("File Enc exists. skipping enc: " + sTmpFileNameEnc);
                                                } else {
                                                    p("start enc");
                                                    Stopwatch sw = new Stopwatch();
                                                    sw.start();
                                                    _crypt.encryptFile(sTmpFileName, sTmpFileNameEnc, key, iv); //encrypt
                                                    sw.stop();
                                                    p("end enc: "+ sw.getElapsedTime());
                                                }

                                                sTmpFileName = sTmpFileNameEnc;
                                                sNamer = "enc" + sNamer + "." + us.getUuid();
                                            }

                                        } catch (Exception e) {
                                            e.printStackTrace();
                                        }
                                    }
                                    p("sTmpFileName: " + sTmpFileName);
                                    File fh2 = new File (sTmpFileName);
                                    p("Exists      : " + fh2.exists());

                                    if (gf >=0 && fh2.exists()) {

                                        p("[getfile.fn] filechunk_size: " + chunk_size);
                                        p("[getfile.fn] filechunk_offset: " + chunk_offset);

                                        if (file_partial) {
                                            p("********************* PARTIAL FILE CASE ***************************");
                                            p("[getfilepart.fn] partial file case. chunk size = " + chunk_size);

                                            // Use RandomAccessFile for efficient seeking to large offsets
                                            RandomAccessFile raf = null;
                                            try {
                                                raf = new RandomAccessFile(sTmpFileName, "r");

                                                // Seek to the chunk offset (much faster than skip!)
                                                if (chunk_offset > 0) {
                                                    p("[getfile.fn] seeking to offset: " + chunk_offset);
                                                    raf.seek(chunk_offset);
                                                }

                                                // Read the chunk in smaller blocks to avoid large buffer allocation
                                                byte[] buffer = new byte[8192]; // 8KB buffer (reusable)
                                                int bytesReadTotal = 0;
                                                int bytesToRead;
                                                int bytesRead;
                                                MessageDigest chunkDigest = MessageDigest.getInstance("MD5");

                                                while (bytesReadTotal < chunk_size) {
                                                    bytesToRead = (int)Math.min(buffer.length, chunk_size - bytesReadTotal);
                                                    bytesRead = raf.read(buffer, 0, bytesToRead);

                                                    if (bytesRead == -1) {
                                                        break; // EOF reached
                                                    }

                                                    bytesReadTotal += bytesRead;
                                                    outFile.write(buffer, 0, bytesRead);
                                                    chunkDigest.update(buffer, 0, bytesRead);
                                                    p("[getfile.fn] bytesRead: " + bytesRead + " totalread: " + bytesReadTotal);
                                                }

                                                // Compute chunk MD5 for F6 integrity verification
                                                byte[] md5Bytes = chunkDigest.digest();
                                                StringBuilder sb = new StringBuilder();
                                                for (byte b : md5Bytes) {
                                                    sb.append(String.format("%02x", b));
                                                }
                                                sChunkMD5 = sb.toString();
                                                p("[getfile.fn] Chunk MD5: " + sChunkMD5);

                                                p("[getfile.fn] Chunk complete. Total bytes read: " + bytesReadTotal);
                                            } finally {
                                                if (raf != null) {
                                                    raf.close();
                                                }
                                            }
                                        } else {
                                            p("[getfile.fn] FULL FILE CASE — zero-copy");
                                            // Previously: read source → write to response tmp file (162MB copy)
                                            // → read tmp → write to socket. That's 2× disk I/O per request and
                                            // serializes downloads under concurrent load (jstack showed all 10
                                            // workers RUNNABLE in FileOutputStream.writeBytes).
                                            //
                                            // Zero-copy approach: repoint `targ` at the source file, skip the
                                            // intermediate write entirely. printHeaders() reads targ.length()
                                            // for Content-Length, and sendFile() streams the source directly
                                            // to the socket. Net: 1× disk read, 0× disk write.
                                            outFile.close();
                                            File srcFile = new File(sTmpFileName);
                                            if (srcFile.exists()) {
                                                targ = srcFile;
                                                genFile = false;  // don't delete the source afterwards
                                            } else {
                                                // Fallback to the old copy path if the source isn't directly readable.
                                                outFile = new FileOutputStream(sFileNew, false);
                                                is = new FileInputStream(sTmpFileName);
                                                try {
                                                    int n;
                                                    while ((n = is.read(buf)) > 0) {
                                                        outFile.write(buf, 0, n);
                                                    }
                                                } finally {
                                                    is.close();
                                                }
                                            }
                                        }

                                        outFile.close();

                                        //dispose tmp file after using it
                                        //fh2.delete();
                                    } else {
                                        String sMessage = sNamer + "\n";
                                        byte[] kk = sMessage.getBytes();
                                        outFile.write(kk);
                                        outFile.close();
                                    }
                                } else {
                                    String sMessage = sNamer + "\n";
                                    byte[] kk = sMessage.getBytes();
                                    outFile.write(kk);
                                    outFile.close();
                                }

                            }


                        }

                    }

                    if (epName.equals("suggest.fn")) {
                        if (bUserAuthenticated){
                            String res = "";
                            UserSession us = uuidmap.get(sAuthUUID);

                            if (us != null && us.isRemote()) {
                                p("REMOTE SUGGEST");
                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());
                                String param = fname.split("suggest.fn\\?")[1];
                                p("REMOTE SUGGEST PARAM: '" + param + "'");
                                //public String remoteSuggest(String filetype, String days, String foo, String numobj){
                                String json = ra.remoteSuggest(sFileType, sDaysBack, sFoo2, sNumObj);
                                outFile.write(json.getBytes());
                                outFile.close();
                            } else {
                                String sUser;
                                if(us != null){
                                    sUser = us.getUsername();
                                }else{
                                    sUser = null;
                                }
                                String ClientIP = s.getInetAddress().getHostAddress();
                                if (dbmode.equals("cass") || dbmode.equals("both")) {
                                    res = wf.echoh2mobile(sFoo2,
                                            root.toString(),
                                            sNumObj,
                                            sFileType,
                                            sNumCol,
                                            sPassword,
                                            sDaysBack,
                                            sDateStart,
                                            LocalIP,
                                            Integer.toString(port),
                                            bCloudHosted,
                                            bAWSHosted,
                                            ClientIP,
                                            dbmode,
                                            sUser,
                                            bWritePerfLog,
                                            bBase64Pic,
                                            10,
                                            sScreenSize,
                                            true);
                                } else {
                                    res = wf.echoh2mobileac(sFoo2, dbmode, ClientIP, sFileType, sNumObj, LocalIP, Integer.toString(port), sDaysBack, bCloudHosted, bAWSHosted, sUser);
                                }

                                byte[] kk = res.getBytes();
                                outFile.write(kk);
                                outFile.close();
                            }

                        }
                    }

                    //getts.fn
                    if ((epName.equals("getts.fn"))) {

                        p("------------getts.fn");
                        p("   sAuthUUID: " + sAuthUUID);
                        p("   sMultiClusterID: " + sMultiClusterID);
                        p("   uuid: " + uuid);
                        p("  sUUID: " + sUUID);

                        UserSession us = uuidmap.get(sAuthUUID);
                        if(us != null && (us.isRemote() || (isValidMultiClusterID(sMultiClusterID)))){
                            //remote getts

                            String auxSAuthUUID=sAuthUUID;
                            if(isValidMultiClusterID(sMultiClusterID)){
                                auxSAuthUUID= MultiClusterManager.getInstance().getRA(us.getUsername(), sMultiClusterID).getUuid();
                            } else {
                                pw("WARNING: isValidMultiClusterID invalid for cluster: " + sMultiClusterID);
                            }

                            if (auxSAuthUUID == null) {
                                p("  Fixing null sAuthUUID to :" + sAuthUUID);
                                auxSAuthUUID = sAuthUUID;
                            }

                            //remote getvideo
                            String sTmpFileName = "tmp/" + sMD5 + "." + sTS;
                            File fh = new File("tmp/");
                            fh.mkdirs();
                            String urlgetfile = "https://abc.alterante.com/cass/getts.fn?md5=" + sMD5 + "&ts=" + sTS + "&uuid=" + auxSAuthUUID;

                            p("   url getts: " + urlgetfile);
                            int connectionTimeout = 30000;
                            int socketTimeout = 180000;

                            // Configure timeouts
                            RequestConfig requestConfig = RequestConfig.custom()
                                .setConnectionRequestTimeout(Timeout.ofMilliseconds(connectionTimeout))
                                .setResponseTimeout(Timeout.ofMilliseconds(socketTimeout))
                                .build();
                            //GetMethod getFile = new GetMethod(urlgetfile);
                            //HttpClient httpclient = new HttpClient();
                            HttpGet httpGet = new HttpGet(urlgetfile);
                            httpGet.setConfig(requestConfig);

                            if(uuid != null){
                                //getFile.setRequestHeader("Cookie", "uuid=" + uuid);
                                httpGet.setHeader("Cookie", "uuid=" + uuid);
                            }
                            try (CloseableHttpClient httpclient = HttpClients.createDefault();
                                    CloseableHttpResponse response = httpclient.execute(httpGet)) {
                                int statusCode = response.getCode();
                                if (statusCode == 200) {
                                        Object resp = null;
                                        HttpEntity entity = response.getEntity();
                                        byte[] bytes = EntityUtils.toByteArray(entity);
                                        outFile.write(bytes);
                                        log("getts.fn REMOTE-OK: md5=" + sMD5 + " ts=" + sTS + " bytes=" + bytes.length, 1);
                                } else {
                                    log("getts.fn REMOTE-FAIL: md5=" + sMD5 + " ts=" + sTS
                                            + " status=" + statusCode, 1);
                                }
                            } catch (Exception ex) {
                                log("getts.fn REMOTE-EXC: md5=" + sMD5 + " ts=" + sTS
                                        + " err=" + ex.getClass().getSimpleName() + ": " + ex.getMessage(), 1);
                            }

                        } else {
                            //local getts
                            if (isUUIDValid(sUUID)) {
                                String sTmpFileName = appendage + "../rtserver/streaming/" + sMD5 + "/" + sTS;

                                p("Looking for TS file: " + sTmpFileName);
                                File fh2 = new File(sTmpFileName);
                                if (fh2.exists()) {
                                    // Zero-copy (2026-04-19): same pattern as getfile.fn full-file.
                                    // Previously this block read the .ts source file into the
                                    // response tmp file via a 1MB-buffer read/write loop. Under
                                    // concurrent HLS load (128u rerun showed 94% fail on
                                    // video_stream), the tmp-file pattern has multiple races:
                                    //   - birthday-paradox on the 6-digit random tmp suffix
                                    //   - truncate-while-serving if two threads pick the same roll
                                    //   - delete-before-sendFile when the outer handler cleans up
                                    // Fix: repoint `targ` at the .ts source file and set
                                    // genFile=false so sendFile streams directly via
                                    // FileChannel.transferTo (kernel sendfile).
                                    p("Found TS file: " + fh2.getCanonicalPath());
                                    outFile.close();
                                    targ = fh2;
                                    genFile = false;
                                    log("getts.fn OK: md5=" + sMD5 + " ts=" + sTS + " bytes=" + fh2.length(), 1);
                                } else {
                                    log("getts.fn FAIL-NOTFOUND: md5=" + sMD5 + " ts=" + sTS
                                            + " path=" + sTmpFileName, 1);
                                }
                            } else {
                                log("getts.fn FAIL-NOAUTH: md5=" + sMD5 + " ts=" + sTS
                                        + " sUUID=" + (sUUID == null ? "null" : (sUUID.isEmpty() ? "empty" : sUUID)), 1);
                            }
                        }
                    }

                    //getvideo.fn
                    if ((epName.equals("getvideo.m3u8"))) {

                        p("------------getvideo.m3u8");
                        p("   sAuthUUID: " + sAuthUUID);
                        p("   sMultiClusterID: " + sMultiClusterID);
                        p("   uuid: " + uuid);

                        UserSession us = uuidmap.get(sAuthUUID);
                        if(us != null && (us.isRemote() || isValidMultiClusterID(sMultiClusterID))){
                            //remote getvideo
                            String auxSAuthUUID=sAuthUUID;
                            if(isValidMultiClusterID(sMultiClusterID)){
                                auxSAuthUUID= MultiClusterManager.getInstance().getRA(us.getUsername(), sMultiClusterID).getUuid();
                            }
                            String sTmpFileName = "tmp/" + sMD5;
                            File fh = new File("tmp/");
                            fh.mkdirs();
                            String urlgetfile = "https://abc.alterante.com/cass/getvideo.m3u8?md5=" + sMD5 + "&uuid=" + auxSAuthUUID;

                            p("   url getvideo: " + urlgetfile);


                                                        int connectionTimeout = 30000;
                            int socketTimeout = 180000;

                            // Configure timeouts
                            RequestConfig requestConfig = RequestConfig.custom()
                                .setConnectionRequestTimeout(Timeout.ofMilliseconds(connectionTimeout))
                                .setResponseTimeout(Timeout.ofMilliseconds(socketTimeout))
                                .build();
                            //GetMethod getFile = new GetMethod(urlgetfile);
                            //HttpClient httpclient = new HttpClient();
                            HttpGet httpGet = new HttpGet(urlgetfile);
                            httpGet.setConfig(requestConfig);

                            if(uuid != null){
                                //getFile.setRequestHeader("Cookie", "uuid=" + uuid);
                                httpGet.setHeader("Cookie", "uuid=" + uuid);
                            }
                            try (CloseableHttpClient httpclient = HttpClients.createDefault();
                                    CloseableHttpResponse response = httpclient.execute(httpGet)) {
                                int statusCode = response.getCode();
                                if (statusCode == 200) {
                                        Object resp = null;
                                        HttpEntity entity = response.getEntity();
                                        byte[] bytes = EntityUtils.toByteArray(entity);
                                        outFile.write(bytes);
                                        log("getvideo.m3u8 REMOTE-OK: md5=" + sMD5 + " bytes=" + bytes.length, 1);
                                } else {
                                    log("getvideo.m3u8 REMOTE-FAIL: md5=" + sMD5 + " status=" + statusCode, 1);
                                }
                            } catch (Exception ex) {
                                log("getvideo.m3u8 REMOTE-EXC: md5=" + sMD5 + " err="
                                        + ex.getClass().getSimpleName() + ": " + ex.getMessage(), 1);
                            }

                            //TODO - Remove Old Commons code.
                            //GetMethod getFile = new GetMethod(urlgetfile);
                            //HttpClient httpclient = new HttpClient();

                            //if(uuid != null){
                            //    getFile.setRequestHeader("Cookie", "uuid=" + uuid);
                            //}
                            //int re = httpclient.executeMethod(getFile);

                            //p("res remote getvideo = " + re);
                            //if (re == 200) outFile.write(getFile.getResponseBody());

                        } else {
                            //local getvideo
                            if (isUUIDValid(sUUID)) {
                                String sTmpFileName = appendage + "../rtserver/streaming/" + sMD5 + "/" + "OUTPUT.m3u8";

                                p("Looking for M3u8 file: " + sTmpFileName);
                                File fh2 = new File(sTmpFileName);
                                if (fh2.exists()) {
                                    p("Found M3u8 file: " + fh2.getCanonicalPath());

                                    try {
                                        byte[] encoded = Files.readAllBytes(Paths.get(fh2.getCanonicalPath()));
                                        String body = new String(encoded, "UTF-8");

                                        body = body.replaceAll("\\.ts", ".ts&uuid=" + sUUID);
                                        body = body.replaceAll("\\/getts.fn", "/cass/getts.fn");

                                        byte[] kk = body.getBytes();
                                        outFile.write(kk);
                                        outFile.close();
                                        log("getvideo.m3u8 OK: md5=" + sMD5 + " bytes=" + kk.length, 1);
                                    } catch (IOException ioe) {
                                        log("getvideo.m3u8 IO-FAIL: md5=" + sMD5 + " err="
                                                + ioe.getClass().getSimpleName() + ": " + ioe.getMessage(), 1);
                                    }

                                } else {
                                    log("getvideo.m3u8 FAIL-NOTFOUND: md5=" + sMD5
                                            + " path=" + sTmpFileName, 1);
                                }
                            } else {
                                log("getvideo.m3u8 FAIL-NOAUTH: md5=" + sMD5
                                        + " sUUID=" + (sUUID == null ? "null" : (sUUID.isEmpty() ? "empty" : sUUID)), 1);
                            }
                        }
                    }

                    //echoclient5 (main page)
                    if ((epName.equals("echoClient5.php") || epName.equals("echoClient5.htm") || epName.equals("echoClient4.php")) && bPasswordValid && bUserAuthenticated) {
                        //p("sfoo_encoded = '" + sFoo2 + "'");
                        sFoo2 = URLDecoder.decode(sFoo2, "UTF-8");
                        //p("sfoo_decoded = '" + sFoo2 + "'");

                        String ClientIP = s.getInetAddress().getHostAddress();

                        if (sView.equals("") || sView.equals("detail")) {
                            if(sFileType.equals("")) {
                                sFileType = ".all";
                            }
                            if (sFoo2.equals("")) {
                                sFoo2 = sFileType;
                                p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                            }
                            String res = "";

                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }

                            boolean bRetry = true;
                            while (bRetry) {
                                res = wf.echoh2l(sFoo2,
                                        root.toString(),
                                        sNumObj,
                                        sFileType,
                                        sNumCol,
                                        sPassword,
                                        sDaysBack,
                                        sDateStart,
                                        LocalIP,
                                        Integer.toString(port),
                                        bCloudHosted,
                                        bAWSHosted,
                                        ClientIP,
                                        dbmode,
                                        sUser,
                                        bWritePerfLog,
                                        bBase64Pic,
                                        sScreenSize);
                                if (!res.contains("ERROR_")) {
                                    bRetry = false;
                                } else {
                                    //error;
                                    pw(res + " SLEEPING BEFORE RETRY");
                                    long lSleep = 100;
                                    try {
                                        Thread.sleep(lSleep);
                                    } catch (Exception ex) {

                                    }
                                }
                            }


                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }
                        if (sView.equals("tile")) {
                            if (sFoo2.equals("")) {
                                sFoo2 = sFileType;
                                p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                            }
                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }

                            String res;
                            if(us != null && us.isRemote()){
                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());

                                String returned = ra.remoteQuery(sFileType, sDaysBack, sFoo2, "json", sNumObj, sDateStart);

                                if(!returned.startsWith("ERROR")){
                                    int pageNum = 0;
                                    try { pageNum = Integer.parseInt(sPage); } catch (NumberFormatException e) { /* default to 0 */ }
                                    StringBuilder sb = HtmlFromJSON.getHTML(returned, sFoo2, sDateStart, sFileType, sDaysBack, sNumObj, sNumCol, password, sView, sScreenSize, us,  pageNum, previousDate);
                                    sb.append(HtmlFromJSON.getTagsRemote(ra.remoteGetTags()));

                                    res = sb.toString();
                                }else{
                                    res = returned;
                                }

                            }else{

                                res = wf.echoh2(bButtonModelNew, sFoo2,
                                        root.toString(),
                                        sNumObj,
                                        sFileType,
                                        sNumCol,
                                        sPassword,
                                        sDaysBack,
                                        sDateStart,
                                        LocalIP,
                                        Integer.toString(port),
                                        bCloudHosted,
                                        bAWSHosted,
                                        ClientIP,
                                        sUser,
                                        bWritePerfLog,
                                        bBase64Pic,
                                        sScreenSize);

                            }
                            res += "</div></body></html>";
                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }

                        if (sView.equals("polar")) {
                            is = new FileInputStream(root + File.separator + "cass/polaroid.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            String res = wf.echoh2p(sFoo2, root.toString(), sNumObj, sPassword);
                            byte[] kk = res.getBytes();
                            outFile.write(kk);

                            String sEnd  = "\n</body></html>\n";
                            outFile.write(sEnd.getBytes());

                            outFile.close();
                        }

                        if (sView.equals("show")) {
                            is = new FileInputStream(root + File.separator + "cass/h5slideshow1.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            if (sFoo2.equals("")) {
                                sFoo2 = sFileType;
                                p("Foo blank. Replacing with filetype...: '" + sFoo2 + "'");
                            }

                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }

                            String res = wf.echoh2s2(sFoo2,
                                    root.toString(),
                                    sNumObj,
                                    sPassword,
                                    sPID,
                                    sDaysBack,
                                    dbmode,
                                    sUser,
                                    sScreenSize);

                            byte[] kk = res.getBytes();
                            outFile.write(kk);

                            is = new FileInputStream(root + File.separator + "cass/h5slideshow2.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            String sEnd  = "\n</body></html>\n";
                            outFile.write(sEnd.getBytes());

                            outFile.close();
                        }

                        if (sView.equals("show2")) {
                            is = new FileInputStream(root + File.separator + "cass/slideshow1.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            UserSession us = uuidmap.get(sAuthUUID);
                            String sUser;
                            if(us != null){
                                sUser = us.getUsername();
                            }else{
                                sUser = null;
                            }
                            String res = wf.echoh2s(sFoo2, root.toString(), sNumObj, sPassword, sPID,sUser);
                            byte[] kk = res.getBytes();
                            outFile.write(kk);

                            is = new FileInputStream(root + File.separator + "cass/slideshow2.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            String sEnd  = "\n</body></html>\n";
                            outFile.write(sEnd.getBytes());

                            outFile.close();
                        }

                        if (sView.equals("caro")) {
                            is = new FileInputStream(root + File.separator + "cass/carousel.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            String res = wf.echoh2c(sFoo2, root.toString(), sNumObj, sPassword);
                            byte[] kk = res.getBytes();
                            outFile.write(kk);


                            is = new FileInputStream(root + File.separator + "cass/carousel2.htm");
                            try {
                                int n;
                                while ((n = is.read(buf)) > 0) {
                                    outFile.write(buf, 0, n);
                                }
                            } finally {
                                is.close();
                            }

                            //String res = utils.WebFuncs.echoh2(sFoo2, root.toString());
                            //byte[] kk = res.getBytes();
                            //outFile.write(kk);
                            //outFile.close();
                            outFile.close();


                        }
                    }

                    //echo client 6
                    if (epName.equals("echoClient6.php") && bPasswordValid && bUserAuthenticated) {

                        is = new FileInputStream(root + File.separator + "cass/carousel.htm");
                        try {
                            int n;
                            while ((n = is.read(buf)) > 0) {
                                outFile.write(buf, 0, n);
                            }
                        } finally {
                            is.close();
                        }

                        String res = wf.echoh2c(sFoo2, root.toString(), sNumObj, sPassword);
                        byte[] kk = res.getBytes();
                        outFile.write(kk);


                        is = new FileInputStream(root + File.separator + "cass/carousel2.htm");
                        try {
                            int n;
                            while ((n = is.read(buf)) > 0) {
                                outFile.write(buf, 0, n);
                            }
                        } finally {
                            is.close();
                        }

                        //String res = utils.WebFuncs.echoh2(sFoo2, root.toString());
                        //byte[] kk = res.getBytes();
                        //outFile.write(kk);
                        //outFile.close();
                        outFile.close();
                    }

                    //echo client 7
                    if (epName.equals("echoClient7.php") && bPasswordValid && bUserAuthenticated) {

                        is = new FileInputStream(root + File.separator + "cass/polaroid.htm");
                        try {
                            int n;
                            while ((n = is.read(buf)) > 0) {
                                outFile.write(buf, 0, n);
                            }
                        } finally {
                            is.close();
                        }

                        String res = wf.echoh2p(sFoo2, root.toString(), sNumObj, sPassword);
                        byte[] kk = res.getBytes();
                        outFile.write(kk);

                        String sEnd  = "\n</body></html>\n";
                        outFile.write(sEnd.getBytes());

                        outFile.close();
                    }

                    //test4
                    if (epName.equals("test4.php") && bPasswordValid && bUserAuthenticated) {
                        p("[Processing test4.php]");
                        String res = "";
                        String res2 = "";
                        if (sHash2.length() > 0) {
                            sHash2 = sHash2.toLowerCase();
                            sHash2 = URLDecoder.decode(sHash2, "UTF-8");
                            p("inserting hash <" + keyspace + "," + sFoo2 + "," + sHash2 + ">");
                            String sDateModified = wf.get_row_attribute(keyspace, "Standard1", sFoo2, "date_modified", dbmode);
                            p("date modified <" + sDateModified + ">");
                            res = wf.insert_hash(keyspace, sFoo2, sHash2, true, sDateModified, dbmode);
                        }
                        res = wf.echoh3(sFoo2, dbmode);
                        res2 += res;


                        String sClientIP = s.getInetAddress().getHostAddress();

                        //get the automated hashes
                        res = wf.geth(sFoo2,"hashes", sPassword, sClientIP, sView, sDaysBack, sNumCol, sNumObj, sFileType, dbmode);
                        res2 += res;
                        //get the hashes that were added manually
                        res = wf.geth(sFoo2,"hashesm", sPassword, sClientIP, sView, sDaysBack, sNumCol, sNumObj, sFileType, dbmode);
                        res2 += "<font style=\"background-color: yellow\">" + res + "</font>";

                        String sClient = s.getInetAddress().getHostAddress();
                        res = wf.getp(sFoo2,"paths", sPassword, sClient, dbmode);
                        res2 += res;
                        byte[] kk = res2.getBytes();
                        outFile.write(kk);

                        res2 = "";
                        res2 += "<FORM ACTION=\"test4.php\" METHOD=GET>";
                        res2 += "<INPUT TYPE=\"hidden\" NAME=\"foo\" VALUE=\"" + sFoo2 + "\">";
                        res2 += "<INPUT TYPE=\"hidden\" NAME=\"pw\" VALUE=\"" + sPassword + "\">";
                        res2 += "<INPUT TYPE=\"text\" NAME=\"hash\">";
                        res2 += "</FORM>";
                        kk = res2.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    //Update number of copies
//                   if (epName.equals("updatenumcopies.fn")) {
//                       LocalFuncs.update_occurences_copies(sBatchID);
//                   }

                    //set node
                    if (epName.equals("setnode.php") && !isValidInternalSecret(sISecret)) {
                        // SECURITY (#3068): setnode.php writes NodeInfo (node IP/port) and can
                        // overwrite LocalIP. It was unauthenticated, so any internet client behind
                        // the tunnel could poison the node resolver. The legitimate caller is the
                        // node registering itself over loopback (ClientService), which now carries
                        // the per-install internal secret. Reject anything else.
                        pw("[setnode.php] SECURITY: blocked registration without valid internal secret from "
                            + s.getInetAddress().getHostAddress() + " uuid=" + sUUID);
                        outFile.write("forbidden".getBytes());
                        outFile.close();
                    } else
                    if (epName.equals("setnode.php")) {
                        p("---[Processing setnode.php]");
                        p("sUUID = " + sUUID);
                        p("sIPAddress = " + sIPAddress);
                        p("sPort = " + sPort);
                        p("sBackup = " + sBackup);
                        p("sFree = " + sFree);
                        p("sSync = " + sSync);
                        p("sLastBatch = " + sLastBatch);
                        p("sLastSeq = " + sLastSeq);
                        p("sMachine = " + sMachine);
                        p("clientNettyPort = " + clientNettyPort);

                        int res = 0;
                        res += wf.insert_node_attribute(sUUID, "ipaddress", sIPAddress, dbmode, false);
                        res += wf.insert_node_attribute(sUUID, "port", sPort, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "backup", sBackup, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "free", sFree, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "sync", sSync, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "lastbat", sLastBatch, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "lastseq", sLastSeq, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "lastping", String.valueOf(System.currentTimeMillis()), dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "machine", sMachine, dbmode, true);
                        res += wf.insert_node_attribute(sUUID, "nettyport", clientNettyPort, dbmode, true);

                        // FIX #2b (2026-06-11): when OUR OWN node re-registers (ClientService after an
                        // IP/network change), update the in-memory WebServer.LocalIP that getfile.fn uses
                        // — event-driven and exactly the IP just registered, so a network change is picked
                        // up the moment registration lands (not on the next 10s poll). The poller in main()
                        // stays as a fallback. Remote nodes need no equivalent: their ipaddress is written
                        // to NodeInfo above and read FRESH from NodeInfo on every resolution
                        // (LocalFuncs.read_view_link). See internal/INVESTIGATION_260611.md.
                        try {
                            String ownUUID = NetUtils.getUUID(appendage + "../scrubber/data/.uuid");
                            if (ownUUID != null && ownUUID.equals(sUUID)
                                    && sIPAddress != null && sIPAddress.length() > 0 && !sIPAddress.equals(LocalIP)) {
                                log("[setnode.php] own node re-registered; LocalIP " + LocalIP + " -> " + sIPAddress, 0);
                                LocalIP = sIPAddress;
                            }
                        } catch (Exception exLip) { }

                        if (dbmode.equals("cass")) {
                            //only store the node UUID in the nodes column for cassandra case
                            res += wf.insert_node_attribute("nodes", sUUID, sUUID, dbmode, true);
                        }

                        p("setnode.php res = " + res);
                        outFile.write("setnode.php".getBytes());
                        outFile.close();
                    }

                    //systeminfo.fn
                    if (epName.equals("systeminfo.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        p("---[Processing ssysteminfo]");
                        String res = "";

                        Date ts_start = Calendar.getInstance().getTime();
                        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
                        res = sdf.format(ts_start) + "<br>";

                        int n = GetNumberofFilesInDir(appendage + "incoming", "");
                        res += "<b>Server</b><br>";
                        res += "incoming files: " + String.valueOf(n) + "<br><br>";

                        n = GetNumberofFilesInDir(appendage + "../rtserver", ".idx");
                        res += "IDX files: " + String.valueOf(n) + "<br><br>";

                        n = GetNumberofFilesInDir(appendage + "../rtserver", ".bad");
                        res += "BAD IDX files: " + String.valueOf(n) + "<br><br>";

                        res += "<b>Local Drives</b><br>";
                        res += "<table border = '1'>";
                        res += "<tr><th>Drive</th><th>outgoing</th><th>backup</th><th>sync</th></tr>";

                        String spath = "";
                        String spathdec = "";
                        for (i=1;i<=4;i++) {

                            String s = "";
                            if (i > 1) {
                                s = String.valueOf(i);
                            }

                            spath = GetConfig("outgoing", appendage + "../scrubber/config/www-rtbackup" + s + ".properties");
                            spathdec = URLDecoder.decode(spath, "UTF-8");
                            n = GetNumberofFilesInDir(spathdec, "");
                            res += "<tr><td>" + String.valueOf(i) + "</td>";
                            res += "<td>" + String.valueOf(n) + " (" + spathdec + ") </td>";
                            spath = GetConfig("backuppath", appendage + "../scrubber/config/www-rtbackup" + s + ".properties");
                            spathdec = URLDecoder.decode(spath, "UTF-8");
                            n = GetNumberofFilesInDir(spathdec, "");
                            res += "<td>" + String.valueOf(n) + " (" + spathdec + ") </td>";
                            spath = GetConfig("syncpath", appendage + "../scrubber/config/www-rtbackup" + s + ".properties");
                            spathdec = URLDecoder.decode(spath, "UTF-8");
                            n = GetNumberofFilesInDir(spathdec, "");
                            res += "<td>" + String.valueOf(n) + " (" + spathdec + ") </td>";
                            res += "</tr>";
                        }

                        res += "</table>";

                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    //systeminfoscan.fn
                    if (epName.equals("systeminfoscan.fn") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        String res = "";

                        int idxfiles = GetNumberofFilesInDir(appendage + "../rtserver", ".idx");
                        int batches = wf.getBatchId(sFoo2, dbmode);
                        ArrayList<Node> nodes = wf.getNodes(sFoo2, dbmode);

                        res += "<div> ";
                        res += Home.getScanIndexInfo(idxfiles,batches,nodes);
                        res += "</div>";

                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    //nodeinfo
                    if (epName.equals("nodeinfo.php") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        p("---[Processing nodeinfo.php]");
                        p("sFoo = " + sFoo2);
                        String res = "";
                        res = wf.echonode(sFoo2, dbmode);
                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }


                    //backupinfo
                    if (epName.equals("backupinfo.php") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        p("---[Processing backupinfo.php]");
                        String res = "";
                        res = wf.echobackup(sFoo2, dbmode) + "\n";
                        p("output = '" + res + "'");

                        if (bCloudAmazon) {
                            String sBatchLast = NetUtils.getConfig("amazon_batch", "../rtserver/config/www-cloud-batches.properties");
                            Float nBatchLast = (float) 0;
                            if (sBatchLast.length() > 0) nBatchLast = Float.valueOf(sBatchLast);
                            if (nBatchLast > 0) {
                                LocalFuncs c8 = new LocalFuncs();
                                float nBatchEnd = Float.parseFloat(c8.get_batch_id("batchid","BatchJobs", "idx"));
                                float perc = nBatchLast / nBatchEnd * 100;
                                res += "<br><b>Amazon Cloud Drive</b><br>" +
                                        "Current: " + String.format("%.0f", nBatchLast)  + "<br>" +
                                        "Total  : " + String.format("%.0f", nBatchEnd) + "<br>" +
                                        String.format("%.1f", perc) + "%";
                                c8 = null;
                            }
                        }


                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    //redir
                    if (epName.equals("redir.php")) {
                        p("---[Processing redir.php]");
                        p("sFoo = " + sFoo2);
                        // SECURITY (#3129): redir.php makes the server run its desktop opener
                        // (open/explorer/eog) on a caller-supplied path. Behind the Cloudflare
                        // tunnel the peer IP is always loopback, so an IP check is no protection.
                        // Require an authenticated admin session; this endpoint is a local
                        // desktop convenience (uiv5 never calls it) and must never be anonymous.
                        if (!isRequestAdmin(sAuthUUID, bUserAuthenticated)) {
                            pw("[redir.php] SECURITY: blocked unauthenticated/non-admin server-side open from "
                                + s.getInetAddress().getHostAddress() + " foo=" + sFoo2);
                            outFile.write("forbidden".getBytes());
                            outFile.close();
                        } else {
                            String res = "hello";
                            byte[] kk = res.getBytes();
                            outFile.write(kk);
                            outFile.close();
                            bRedirect = true;
                            sRedirectURI = sFoo2;
                        }
                    }

                    //send file
                    if (epName.equals("sendfile.php") && isRequestAdmin(sAuthUUID, bUserAuthenticated)) {   // SECURITY: auth gate (Group B)
                        p("---[Processing sendmail.php]");

                        String sPathDec4 = wf.get_file_path(sMailFile);
                        p("sFileDec4 '" + sPathDec4 + "'");

                        String _sMailFile = sPathDec4;


                        String sMailFile2 = URLDecoder.decode(_sMailFile, "UTF-8");
                        p("req_decoded: '" + sMailFile2 + "'");

                        if (!bCloudHosted) {
                            byte[] s2 = Base64.decode(sMailFile2.toCharArray());
                            sPathDec = new String(s2);
                            p("req_decrypted: '" + sPathDec + "'");
                        } else {
                            sPathDec = sMailFile2;
                        }

                        String sPathDec3 = "";
                        try {
                            //sPathDec3 = URLDecoder.decode(sPathDec, "UTF-8");
                            sPathDec3 = sPathDec;
                        } catch (Exception e) {
                            e.printStackTrace();
                            sPathDec3 = sPathDec;
                        }


                        if (!bWindowsServer && !sPathDec3.startsWith("/")) {
                            sPathDec3 = "/" + sPathDec3;
                        }

                        if (bCloudHosted) {
                            sPathDec3 += ".jpg";
                            sPathDec3 = root + File.separator + sPathDec3;
                        }

                        p("sFilePath '" + sPathDec3 + "'");



                        String sMailFrom2 = "";
                        String sMailFromPassword2 = "";

                        try {
                            sMailFrom2 = URLDecoder.decode(sMailFromURL, "UTF-8");
                            sMailFromPassword2 = URLDecoder.decode(sMailFromPasswordURL, "UTF-8");
                        } catch (Exception e) {
                            e.printStackTrace();
                            return;
                        }
                        p("sMailFrom2: '" + sMailFrom2 + "'");
                        p("sMailFrom2len: '" + sMailFrom2.length() + "'");

                        if (sMailFrom2.length() == 0) {
                            p("replacing with sMailFrom: '" + sMailFrom + "'");
                            //if from/pw sent in the request , then we'll use it. otherwise we use properties loaded in config.
                            sMailFrom2 = sMailFrom;
                            sMailFromPassword2 = sMailFromPassword;
                        }

                        p("sMailFrom2: '" + sMailFrom2 + "'");


                        //if (sMailFrom2.contains("hotmail")) {
                        //    sMailHost = "smtp.live.com";
                        //}
                        //if (sMailFrom2.contains("gmail")) {
                        //    sMailHost = "smtp.gmail.com";
                        //}

                        //Mailer mailer = new Mailer();

                        Date ts_start = Calendar.getInstance().getTime();
                        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmssSSS");

                        sFileName = "";
                        if (!bCloudHosted) {
                            String sExt = "";
                            if (sPathDec3.contains(".jpeg")) {
                                sExt = ".jpeg";
                            } else {
                                p("sPathDec3 = " + sPathDec3);
                                int nPos = sPathDec3.lastIndexOf(".");
                                p("npos = " + nPos);
                                sExt = sPathDec3.substring(nPos, nPos + 4);
                                p("sExt = " + sExt);
                            }
                            sFileName = sdf.format(ts_start) + sExt;
                        } else {
                            //thumbnail case
                            sFileName = sdf.format(ts_start) + ".jpg";
                        }

                        p("Attachment filename: " + sFileName);

                        MailerFuncs mf = new MailerFuncs();
                        String res ="";
                        try{

                            mf.send_tls2(sMailTo,
                                    sMailSubject,
                                    sMailMessage,
                                    sPathDec3,
                                    sMailHost,
                                    sMailPort,
                                    sMailFrom2,
                                    sMailFromPassword2,
                                    sFileName,
                                    false
                            );
                            res = "File sent.";
                        }catch (MessagingException e) {
                            res = "Oops, email sending fail. Please check your email settings";
                        }

                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        outFile.close();
                    }

                    //bulker (batch checkbox)
                    if (epName.equals("bulker.php") && bUserAuthenticated) {   // SECURITY: auth gate (Group B)



                        p("Processing bulker.php");
                        p("sFoo = '" + fname + "'");

                        bRedirectBulker = true;
                        sRedirectBulkerURL = "echoClient5.htm?foo=" + sFoo2 +
                                "&view=" + sView +
                                "&ftype=" + sFileType +
                                "&days=" + sDaysBack +
                                "&numcol=" + sNumCol +
                                "&numobj=" + sNumObj +
                                "&dateOld=" + sDateStart +
                                "&date=" + URLDecoder.decode(sDateStart, "UTF-8") +
                                "&screenSize=" + sScreenSize;   // #3265: dead pw= param removed

                        UserSession us = uuidmap.get(sAuthUUID);
                        if(us == null || !us.isRemote()){
                            applytag(fname, wf, sAuthUUID);
                        }else{
                            RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                            ra.setUuid(us.getUuid());
                            String param = fname.split("bulker.php\\?")[1];
                            String json = ra.remoteApplyTag(param);

                        }

                        //byte[] kk = res.getBytes();
                        //outFile.write(kk);
                        outFile.close();
                    }

// ***************************************************
// shares.htm
// ***************************************************

                    if (epName.equals("shares.htm")) {
                        if (bUserAuthenticated) {
                            if (isUserAdmin(sAuthUUID)) {
                                sharepage(sAuthUUID, wf, outFile, debug);
                            } else {
                                String res2 = "";
                                res2 += "Admin required(shares).</p>";
                                byte[] kk = res2.getBytes();
                                outFile.write(kk);
                            }
                        } else {
                            String res2 = "";
                            res2 += "Login required(shares).</p>";
                            byte[] kk = res2.getBytes();
                            outFile.write(kk);
                        }
                        outFile.close();
                    }

                    if (epName.equals("refreshsharetable.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): shares list = ACL state, admin only
                        String res = getSharesTableContent(false);
                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        }
                    }

                    if (epName.equals("removeshare.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): mutates share ACL, admin only
                        String key;
                        ShareTypes shareTy;
                        try { shareTy = ShareTypes.valueOf(shareType); } catch (IllegalArgumentException e) {
                            outFile.write("error".getBytes()); outFile.close(); shareTy = null;
                        }
                        if (shareTy == null) { /* already wrote error */ } else {
                        if(shareTy.equals(ShareTypes.CLUSTER)){
                            key = getClusterID();
                        }else{
                            key = shareKey;
                        }


                        ShareController shareCollection = ShareController.getInstance();
                        ShareToken share = shareCollection.getStoredShareToken(key);
                        if(share != null){
                            shareCollection.removeUsers(key);
                        }

                        String res = getSharesTableContent(false);
                        byte[] kk = res.getBytes();
                        outFile.write(kk);
                        } // end shareTy != null
                        } // end bUserAuthenticated removeshare
                    }

                    if (epName.equals("doshare.fn") || epName.equals("doshare_webapp.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): grants cluster/tag access, admin only
                        boolean bWebApp=false;
                        if(epName.equals("doshare_webapp.fn")){
                            bWebApp=true;
                        }

                        String key;
                        ShareTypes shareTy;
                        try { shareTy = ShareTypes.valueOf(shareType); } catch (IllegalArgumentException e) {
                            outFile.write("error".getBytes()); outFile.close(); shareTy = null;
                        }
                        if (shareTy != null) {
                        if(shareTy.equals(ShareTypes.CLUSTER)){
                            key = getClusterID();
                        }else{
                            key = shareKey;
                        }

                        Collection<User> users = new ArrayList<User>();
                        for(String userstr : shareUsers.split(";")){
                            if(!userstr.isEmpty()){
                                User user = UserCollection.getInstance().getUsersByName(userstr);
                                if(user != null)
                                    users.add(user);
                            }
                        }

                        String allowremote = GetConfig("allowremote", "config/www-server.properties");


                        ShareController shareCollection = ShareController.getInstance();
                        ShareToken share = shareCollection.getStoredShareToken(key);
                        String outputString;
                        if(users.isEmpty() && (bMobile||bWebApp)){
                            if(share != null){
                                shareCollection.removeUsers(key);
                                outputString = "deleted";
                            }else{
                                outputString = "error";
                            }
                        }else{
                            if(share == null || (share.getShare_token().equals("offline") &&  allowremote.equals("true"))){
                                String clusterToken = getClusterToken();
                                String bridgeHost = GetConfig("bridge-host", appendage + "../scrubber/config/www-bridge.properties");
                                String bridgePort = GetConfig("bridge-port", appendage + "../scrubber/config/www-bridge.properties");
                                String bridgeSecure = GetConfig("secure", appendage + "../scrubber/config/www-bridge.properties");

                                p("clusterToken: '" + clusterToken + "'");
                                p("bridgeHost: '" + bridgeHost + "'");
                                p("bridgePort: '" + bridgePort + "'");
                                p("bridgeSecure: '" + bridgeSecure + "'");

                                share = shareCollection.createShare(getClusterID(),
                                        users,
                                        shareTy,
                                        bridgeHost,
                                        bridgePort,
                                        bridgeSecure,
                                        clusterToken,
                                        key,
                                        allowremote);

                            }else{
                                if(users.isEmpty())
                                    shareCollection.setToAll(key);
                                else
                                    shareCollection.updateUsers(key, users);
                            }

                            if(share != null){
                                if(!bMobile && !bWebApp){
                                    loadPropsMailer();
                                    outputString = createInvitationModal(share);
                                }else{//mobile
                                    if(!allowremote.equals("true")){
                                        outputString = "offline";
                                    }else{
                                        outputString = share.getShare_token();
                                    }
                                }
                            }else{
                                outputString = "error";
                            }


                        }
                        p(outputString);
                        byte[] kk = outputString.getBytes();
                        outFile.write(kk);
                        outFile.close();

                        } // end shareTy != null
                        } // end bUserAuthenticated doshare
                    }
                    if (epName.equals("getinvitationmodal.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): leaks share token, admin only
                        ShareController shareCollection = ShareController.getInstance();
                        ShareToken share = shareCollection.getStoredShareToken(shareKey);
                        String outputString = (share != null) ? createInvitationModal(share) : "error"; // #3722: NPE on unknown share
                        byte[] kk = outputString.getBytes();
                        outFile.write(kk);
                        outFile.close();
                        } // end bUserAuthenticated getinvitationmodal
                    }

                    if (epName.equals("getsharesettingstag.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): leaks share users' emails, admin only
                        ShareTypes shareTy;
                        try { shareTy = ShareTypes.valueOf(shareType); } catch (IllegalArgumentException e) {
                            outFile.write("{\"users\":[]}".getBytes()); outFile.close(); shareTy = null;
                        }
                        if (shareTy != null) {
                        String key;
                        String title = "Share ";
                        if(shareTy.equals(ShareTypes.CLUSTER)){
                            key = getClusterID();
                            title += "Computer";
                        }else{
                            key = shareKey;
                            title += shareType + " " + shareKey;
                        }
                        ShareToken share = ShareController.getInstance().getStoredShareToken(key);

                        boolean allusers = true;
                        boolean noone = true;
                        Collection<User> selUsers = null;
                        if(share != null){
                            allusers = ShareController.getInstance().allUsers(key);
                            noone = ShareController.getInstance().noUsers(key);
                            selUsers = ShareController.getInstance().getPermissionUsers(key);
                        }
                        Collection<User> users = UserCollection.getInstance().getUsersByRole("user");
                        String outputString = "";
                        String results = "";
                        results += "{\n";
                        results += "\"users\": [\n";
                        boolean bfirst = true;
                        for (User user : users) {
                            if (selUsers == null) {
                                p("selUsers == null");
                            } else {
                                if (selUsers.contains(user)) {
                                    if (bfirst) {
                                        results += "{\n";
                                        bfirst = false;
                                    } else {
                                        results += ",{\n";
                                    }
                                    results += "\"username\": \"" + user.getUsername() + "\",\n";
                                    results += "\"email\": \"" + user.getEmail() + "\"\n";
                                    results += "}\n";
                                }
                            }
                        }
                        results += "]}\n";
                        byte[] kk = results.getBytes();
                        outFile.write(kk);
                        outFile.close();
                        } // end shareTy != null getsharesettingstag
                        } // end bUserAuthenticated getsharesettingstag
                    }

                    if (epName.equals("getsharesettingsmodal.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): enumerates all users, admin only
                        ShareTypes shareTy;
                        try { shareTy = ShareTypes.valueOf(shareType); } catch (IllegalArgumentException e) {
                            outFile.write("error".getBytes()); outFile.close(); shareTy = null;
                        }
                        if (shareTy != null) {
                        String key;
                        String title = "Share ";
                        if(shareTy.equals(ShareTypes.CLUSTER)){
                            key = getClusterID();
                            title += "Computer";
                        }else{
                            key = shareKey;
                            title += shareType + " " + shareKey;
                        }
                        ShareToken share = ShareController.getInstance().getStoredShareToken(key);

                        boolean allusers = true;
                        boolean noone = true;
                        Collection<User> selUsers = null;
                        if(share != null){
                            allusers = ShareController.getInstance().allUsers(key);
                            noone = ShareController.getInstance().noUsers(key);
                            selUsers = ShareController.getInstance().getPermissionUsers(key);
                        }


                        String outputString =
                                "<div class=\"modal-header\">\n" +
                                        "<h3 id=\"myModalLabel\">" + escapeHtml(title) + "</h3>\n" +
                                        "</div>\n" +
                                        "<div class=\"modal-body\">\n" +
                                        "<h5>Who has access</h3>" +
                                        "<div class=\"radio\">\n" +
                                        "<label>\n" +
                                        "<input type=\"radio\" name=\"optionsRadios\" id=\"optionsRadios\" value=\"option1\" "+ (allusers?"checked":"") +">\n" +
                                        "Any user\n" +
                                        "</label>\n" +
                                        "</div>\n" +
                                        "<div class=\"radio\">\n" +
                                        "<label>\n" +
                                        "<input type=\"radio\" name=\"optionsRadios\" id=\"optionsRadios\" value=\"option2\" "+ (!allusers&&!noone?"checked":"") +">\n" +
                                        "Selected users\n" +
                                        "</label>\n" +
                                        "</div>";
                        outputString += "<div id=\"checkboxes\" "+ (allusers||noone?"style=\"display: none;\"":"") + ">\n";
                        Collection<User> users = UserCollection.getInstance().getUsersByRole("user");
                        for (User user : users) {
                            outputString += "<div class=\"checkbox\" style=\"padding-left: 2em;\">\n" +
                                    "<label>\n" +
                                    "<input class=\"groupuser\" type=\"checkbox\" value=\"" + escapeHtml(user.getUsername()) + "\" " + (selUsers != null && selUsers.contains(user)?"checked":"") +">\n" +   // #3737
                                    escapeHtml(user.getUsername()) +
                                    "</label>\n" +
                                    "</div>";
                        }
                        outputString += "</div>\n";
                        outputString += "<button id=\"adduser\" type=\"button\" class=\"btn btn-primary\" onclick=\"openadduserModal();\" "+ (allusers||noone?"style=\"display: none;\"":"") +">Add user</button>";

                        outputString +=
                                "<script>\n" +
                                        "$('input:radio[name=\"optionsRadios\"]').change(\n" +
                                        "    function(){\n" +
                                        "        if ($(this).is(':checked') && $(this).val() == 'option1') {\n" +
                                        "            $(\"#adduser\").hide();\n" +
                                        "            $(\"#checkboxes\").hide();\n" +
                                        "        }else{\n" +
                                        "		$(\"#adduser\").show();\n" +
                                        "		$(\"#checkboxes\").show();\n" +
                                        "       }\n" +
                                        "    });\n" +
                                        "</script>";


                        outputString +="</div>";

                        outputString +="<div class=\"modal-footer\">\n" +
                                "<input type='hidden' id='shareusers' name='shareusers'/>" +
                                "<input type='hidden' id='typechosen' name='typechosen' value='" + escapeHtml(shareType) + "'/>" +
                                "<input type='hidden' id='keychosen' name='keychosen' value='"+ escapeHtml(shareKey) + "'/>" +
                                "                                <button class=\"btn\" data-dismiss=\"modal\" aria-hidden=\"true\">Cancel</button>\n" +
                                "<button id=\"nextbutton\" type=\"button\" class=\"btn btn-primary\" onclick=\"share();\">"+ (share==null?"Share":"Update")  +"</button>" +
                                "                        </div>";

                        if(!shareHtml){
                            outputString = "<div class=\"modal hide\" id=\"myModal\" tabindex=\"-1\" role=\"dialog\" aria-labelledby=\"myModalLabel\" aria-hidden=\"true\">"
                                    + outputString
                                    + "</div>";
                        }

                        p(outputString);


                        byte[] kk = outputString.getBytes();
                        outFile.write(kk);
                        outFile.close();

                        } // end shareTy != null getsharesettingsmodal
                        } // end bUserAuthenticated getsharesettingsmodal
                    }
                    if (epName.equals("adduser.fn")) {
                        String outputString;
                        if (bUserAuthenticated) {
                            // Admin-only: creating users is an admin operation
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            if (us != null) {
                                User user = UserCollection.getInstance().getUsersByName(us.getUsername());
                                if (user != null && user.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                // Validate inputs server-side. Frontend AddUserModal validates,
                                // but a curl/script bypass could otherwise create rows with
                                // empty username — which corrupts users.txt and renders as
                                // blank rows in the Admin → Users tab. Reject early.
                                if (sBoxUser == null || sBoxUser.trim().isEmpty()
                                        || sBoxPassword == null || sBoxPassword.isEmpty()
                                        || useremail == null || useremail.trim().isEmpty()) {
                                    outputString = "error";
                                } else {
                                    int returnCode = UserCollection.getInstance().addUser(sBoxUser, sBoxPassword, useremail);
                                    if(returnCode==1){
                                        UpdateConfig("allowotherusers", "true", "config/www-server.properties");
                                        outputString = "success";
                                    }else if(returnCode==0){
                                        outputString = "alreadyexists";
                                    }else{
                                        outputString = "error";
                                    }
                                }
                            } else {
                                outputString = "forbidden";
                            }
                            p(outputString);

                            byte[] kk = outputString.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }

                    }

                    if (epName.equals("deluser.fn")) {
                        String outputString;
                        if (bUserAuthenticated) {
                            // Admin-only: deleting users is an admin operation
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            String callerName = null;
                            if (us != null) {
                                callerName = us.getUsername();
                                User caller = UserCollection.getInstance().getUsersByName(callerName);
                                if (caller != null && caller.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                if (sBoxUser == null || sBoxUser.isEmpty()) {
                                    outputString = "error";
                                } else if (callerName != null && callerName.equalsIgnoreCase(sBoxUser)) {
                                    // Admin cannot delete themselves
                                    outputString = "forbidden";
                                } else {
                                    int returnCode = UserCollection.getInstance().deleteUser(sBoxUser);
                                    if (returnCode == 1) {
                                        // Mirror setup-wizard cleanup: remove user's shares
                                        try {
                                            ShareController.getInstance().removeSharesOfUser(sBoxUser);
                                        } catch (Exception ex) {
                                            p("deluser.fn: share cleanup failed for " + sBoxUser + ": " + ex.getMessage());
                                        }
                                        // Invalidate any active sessions for the deleted user
                                        java.util.Iterator<java.util.Map.Entry<String, UserSession>> it = uuidmap.entrySet().iterator();
                                        while (it.hasNext()) {
                                            java.util.Map.Entry<String, UserSession> e = it.next();
                                            if (e.getValue() != null && sBoxUser.equalsIgnoreCase(e.getValue().getUsername())) {
                                                it.remove();
                                            }
                                        }
                                        outputString = "success";
                                    } else if (returnCode == 0) {
                                        outputString = "notfound";
                                    } else if (returnCode == -2) {
                                        outputString = "forbidden";
                                    } else {
                                        outputString = "error";
                                    }
                                }
                            } else {
                                outputString = "forbidden";
                            }
                            p("deluser.fn: " + sBoxUser + " -> " + outputString);

                            byte[] kk = outputString.getBytes();
                            outFile.write(kk);
                            outFile.close();
                        }

                    }

                    // Admin-only: change a non-admin user's password (admin override —
                    // no old-password verification). Mirrors deluser.fn admin gate +
                    // session-invalidation pattern. Per PROJECT_TAB_ADMIN_USERS.md Q5,
                    // existing sessions for the target user are killed so the credential
                    // change actually forces re-login.
                    // Request: ?boxuser=<name>&boxpass=<newPassword>
                    if (epName.equals("setuserpassword.fn")) {
                        String outputString;
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            if (us != null) {
                                User caller = UserCollection.getInstance().getUsersByName(us.getUsername());
                                if (caller != null && caller.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                if (sBoxUser == null || sBoxUser.isEmpty()
                                        || sBoxPassword == null || sBoxPassword.isEmpty()) {
                                    outputString = "error";
                                } else {
                                    int rc = UserCollection.getInstance()
                                            .adminSetPassword(sBoxUser, sBoxPassword);
                                    if (rc == 1) {
                                        // Per Q5: invalidate target user's sessions.
                                        java.util.Iterator<java.util.Map.Entry<String, UserSession>> it = uuidmap.entrySet().iterator();
                                        while (it.hasNext()) {
                                            java.util.Map.Entry<String, UserSession> e = it.next();
                                            if (e.getValue() != null
                                                    && sBoxUser.equalsIgnoreCase(e.getValue().getUsername())) {
                                                it.remove();
                                            }
                                        }
                                        outputString = "success";
                                    } else if (rc == 0) {
                                        outputString = "notfound";
                                    } else if (rc == -2) {
                                        // Caller targeted the admin user — wrong endpoint.
                                        outputString = "forbidden";
                                    } else {
                                        outputString = "error";
                                    }
                                }
                            } else {
                                outputString = "forbidden";
                            }
                            p("setuserpassword.fn: " + sBoxUser + " -> " + outputString);
                            outFile.write(outputString.getBytes());
                            outFile.close();
                        }
                    }

                    // Admin-only: change any user's email (including admin's own).
                    // Email is contact info, not a credential — does NOT invalidate
                    // sessions (per Q6).
                    // Request: ?boxuser=<name>&useremail=<newEmail>
                    if (epName.equals("setuseremail.fn")) {
                        String outputString;
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            if (us != null) {
                                User caller = UserCollection.getInstance().getUsersByName(us.getUsername());
                                if (caller != null && caller.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                if (sBoxUser == null || sBoxUser.isEmpty()
                                        || useremail == null || useremail.isEmpty()) {
                                    outputString = "error";
                                } else {
                                    int rc = UserCollection.getInstance()
                                            .adminSetEmail(sBoxUser, useremail);
                                    if (rc == 1) {
                                        outputString = "success";
                                    } else if (rc == 0) {
                                        outputString = "notfound";
                                    } else {
                                        outputString = "error";
                                    }
                                }
                            } else {
                                outputString = "forbidden";
                            }
                            p("setuseremail.fn: " + sBoxUser + " -> " + outputString);
                            outFile.write(outputString.getBytes());
                            outFile.close();
                        }
                    }

                    // Admin self-service password change. Wraps the existing
                    // changeUserAdmin(username, password) — admin override, no
                    // old-password check (the implicit auth is being already-logged-in
                    // as admin). Per Q5, also invalidates the admin's other sessions
                    // so the credential change forces re-login on stale sessions.
                    // Request: ?boxpass=<newPassword>  (no boxuser — derived from session)
                    if (epName.equals("setadminpassword.fn")) {
                        String outputString;
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            String callerName = null;
                            if (us != null) {
                                callerName = us.getUsername();
                                User caller = UserCollection.getInstance().getUsersByName(callerName);
                                if (caller != null && caller.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (isAdmin) {
                                if (sBoxPassword == null || sBoxPassword.isEmpty()) {
                                    outputString = "error";
                                } else {
                                    // changeUserAdmin's first param is allowed to be empty
                                    // string when caller only wants to change password —
                                    // pass empty so the username isn't touched.
                                    UserCollection.getInstance().changeUserAdmin("", sBoxPassword);
                                    // Invalidate all OTHER admin sessions (not the current
                                    // caller's — they get to keep using the UI). The
                                    // caller's session keeps its uuid; new credentials
                                    // take effect on next login from anywhere.
                                    java.util.Iterator<java.util.Map.Entry<String, UserSession>> it = uuidmap.entrySet().iterator();
                                    while (it.hasNext()) {
                                        java.util.Map.Entry<String, UserSession> e = it.next();
                                        if (e.getValue() != null
                                                && callerName != null
                                                && callerName.equalsIgnoreCase(e.getValue().getUsername())
                                                && !e.getKey().equals(sAuthUUID)) {
                                            it.remove();
                                        }
                                    }
                                    outputString = "success";
                                }
                            } else {
                                outputString = "forbidden";
                            }
                            p("setadminpassword.fn -> " + outputString);
                            outFile.write(outputString.getBytes());
                            outFile.close();
                        }
                    }


                    if (epName.equals("invitation.fn") || epName.equals("invitation_webapp.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3716): sends mail + leaks share token/emails, admin only

                        boolean bWebApp = false;
                        if (epName.equals("invitation_webapp.fn")) {
                            bWebApp = true;
                        }
                        String key;
                        ShareTypes shareTy;
                        try { shareTy = ShareTypes.valueOf(shareType); } catch (IllegalArgumentException e) {
                            outFile.write("error".getBytes()); outFile.close(); shareTy = null;
                        }
                        if (shareTy != null) {
                        String sharedName;
                        if(shareTy.equals(ShareTypes.CLUSTER)){
                            key = getClusterID();
                            sharedName = "the computer '" + GetConfig("signature", appendage + "../scrubber/config/www-rtbackup.properties") + "'";
                        }else{
                            key = shareKey;
                            sharedName = "the tag '" + key + "'";
                        }

                        p("Key = " + key);

                        ShareController sc = ShareController.getInstance();

                        ShareToken share = sc.getStoredShareToken(key);
                        sMailTo = "";


                        Collection<User> users = sc.getPermissionUsersNotNotified(key);


                        if((users != null && !users.isEmpty() || bWebApp)){
                            if (users != null) {
                                p("#users: " + users.size());
                                for (User user : users) {
                                    if(user.getEmail()!=null && !user.getEmail().isEmpty()){
                                        if(!sMailTo.isEmpty())
                                            sMailTo += ",";
                                        sMailTo += user.getEmail();
                                    }
                                }
                            }

                            if(!sMailTo.isEmpty() || bWebApp){

                                sMailSubject = "I've shared " + sharedName + " with you via Alterante";

                                String allowremote = GetConfig("allowremote", "config/www-server.properties");
                                String accessText;
                                if(allowremote.equals("true")){
                                    accessText = "<div>To access, click on this link:<br><br>"
                                            + "Web:<br>https://web.alterante.com/cass/index.htm?cluster=" + getClusterID() + "<br><br>"
                                            + "iPhone/iPad:<br>alterante://access?token=" + (share != null ? share.getShare_token() : "") + "<br><br>" // #3722: NPE on unknown share
                                            + "Android:<br>http://alterante/access?token=" + (share != null ? share.getShare_token() : "") + "<br><br>"
                                            + "-<br>"
                                            + "Having trouble?<br>"
                                            + "If you already installed Alterante app on your device and you cannot access through the previous link, try to copy/paste it on your mobile browser.<br><br>";
                                }else{
                                    accessText = "<div>To access login to Alterante<br><br>";
                                }
                                sMailMessage = "<h3>" + sMailSubject + ". </h3>"
                                        + accessText
                                        + "If you don't have the Alterante app on your mobile, download it from the Apple or Google store:<br><br>"
                                        + "iPhone/iPad: https://itunes.apple.com/us/app/alterante/id785613128?mt=8<br><br>"
                                        + "Android: https://play.google.com/store/apps/details?id=com.alterante.app1a<br><br><br>"
                                        + "</div>";

                                if (epName.equals("invitation_webapp.fn")) {
                                    String results = "";
                                    results += "{\n";
                                    results += "\"invitation\": \n";


                                    String sMailMessage_enc = URLEncoder.encode(sMailMessage, "UTF-8");

                                    sMailMessage_enc = sMailMessage_enc.replaceAll("%3Cbr%3E", "%0A%0D");
                                    sMailMessage_enc = sMailMessage_enc.replaceAll("%3Cdiv%3E", "");
                                    sMailMessage_enc = sMailMessage_enc.replaceAll("%3C%2Fdiv%3E", "");
                                    sMailMessage_enc = sMailMessage_enc.replaceAll("%3Ch3%3E", "");
                                    sMailMessage_enc = sMailMessage_enc.replaceAll("%3C%2Fh3%3E", "");

                                    results += "{\n";
                                    results += "\"email_to\": \"" + URLEncoder.encode(sMailTo, "UTF-8") + "\",\n";
                                    results += "\"email_subject\": \"" + URLEncoder.encode(sMailSubject, "UTF-8") + "\",\n";
                                    results += "\"email_body\": \"" + sMailMessage_enc + "\"\n";
                                    results += "}\n";
                                    results += "}\n";

                                    p("Invitation results: " + results);

                                    byte[] kk = results.getBytes();
                                    outFile.write(kk);
                                    outFile.close();

                                } else {
                                    MailerFuncs mf = new MailerFuncs();

                                    mf.send_tls2(sMailTo,
                                            sMailSubject,
                                            sMailMessage,
                                            null,
                                            sMailHost,
                                            sMailPort,
                                            sMailFrom,
                                            sMailFromPassword,
                                            null,
                                            true
                                    );

                                    sc.markAllAsNotified(key);
                                }
                            } else {
                                p("[***mailto empty ***]");
                            }
                        } else {
                            p("[***users empty ***]");
                        }
                        } // end shareTy != null invitation
                        } // end bUserAuthenticated invitation
                    }




                    //bulker (batch checkbox)
                    if (epName.equals("applytags.fn")) {

                        p("   ***---------------applytags-------------");
                        p("   ***bUserAuthenticated: " + bUserAuthenticated);

                        if (bUserAuthenticated){
                            UserSession us = uuidmap.get(sAuthUUID);

                            p("   ***us.isRemote()     : " + (us != null ? us.isRemote() : "null session"));

                            if (us != null && (us.isRemote() || isValidMultiClusterID(sMultiClusterID))) {
                                p("REMOTE APPLYTAGS");
                                RemoteAccess ra = null;
                                if(isValidMultiClusterID(sMultiClusterID)){
                                    ra=MultiClusterManager.getInstance().getRA(us.getUsername(),sMultiClusterID);
                                }else{
                                    ra=new RemoteAccess(us.getRemoteCluster());
                                    ra.setUuid(us.getUuid());
                                }
                                String param = fname.split("applytags.fn\\?")[1];
                                p("REMOTE APPLYTAGS PARAM: '" + param + "'");
                                String json = ra.remoteApplyTag(param);
                                outFile.write(json.getBytes());
                                outFile.close();
                            } else {
                                p("   ***fname:   : " + fname);
                                p("   ***   wf:   : " + wf);
                                p("   ***sAuthUUID: " + sAuthUUID);

                                applytag(fname, wf, sAuthUUID);
                                String results="true";
                                outFile.write(results.getBytes());
                                outFile.close();
                            }

                        }
                    }
                    if (epName.equals("getusersandemail.fn")) {

                        if (bUserAuthenticated){
                            // Admin-only: returns all user emails
                            UserSession us = uuidmap.get(sAuthUUID);
                            boolean isAdmin = false;
                            if (us != null) {
                                User user = UserCollection.getInstance().getUsersByName(us.getUsername());
                                if (user != null && user.getRole().equals("admin")) {
                                    isAdmin = true;
                                }
                            }
                            if (!isAdmin) {
                                outFile.write("{\"users\":[]}".getBytes());
                                outFile.close();
                            } else {
                            String results = "";
                            Collection<User> users = UserCollection.getInstance().getUsersByRole("user");
                            results += "{\n";
                            results += "\"users\": [\n";
                            boolean bfirst = true;
                            for (User user : users) {
                                if (bfirst) {
                                    results += "{\n";
                                    bfirst = false;
                                } else {
                                    results += ",{\n";
                                }

                                boolean hasPerm = false;
                                if(ShareController.getInstance().getPermissionByUser(shareKey, user.getUsername()) != null){
                                    hasPerm = true;
                                }

                                results += "\"username\": \"" + jsonEsc(user.getUsername()) + "\",\n";   // #3737
                                results += "\"email\": \"" + jsonEsc(user.getEmail()) + "\",\n";
                                results += "\"hasPerm\": \"" + hasPerm + "\"\n";
                                results += "}\n";

                            }

                            results += "]\n";
                            results += "}\n";
                            outFile.write(results.getBytes());
                            outFile.close();
                            } // end isAdmin
                        }
                    }

                    if (epName.equals("getbackupconfig.fn")) {
                        if (bUserAuthenticated) {
                            String sFileBackup = appendage + "../scrubber/config/backupconfig.c";
                            File f = new File(sFileBackup);
                            if (f.exists()) {
                                is = new FileInputStream(sFileBackup);
                                try {
                                    int n;
                                    while ((n = is.read(buf)) > 0) {
                                        outFile.write(buf, 0, n);
                                    }
                                } finally {
                                    is.close();
                                }
                            } else {
                                String results = "[]";
                                outFile.write(results.getBytes());
                            }
                            outFile.close();
                        }
                    }

                    if (epName.equals("chat_pull.fn")) {
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            if (us != null && (us.isRemote() || isValidMultiClusterID(sMultiClusterID))) {
                                p("REMOTE CHAT PULL ");
                                RemoteAccess ra = null;
                                if(isValidMultiClusterID(sMultiClusterID)){
                                    ra=MultiClusterManager.getInstance().getRA(us.getUsername(), sMultiClusterID);
                                }else{
                                    ra=new RemoteAccess(us.getRemoteCluster());
                                    ra.setUuid(us.getUuid());
                                }


                                String param = fname.split("chat_pull.fn\\?")[1];
                                p("REMOTE CHAT PULL PARAM: '" + param + "'");
                                String json = ra.remoteChatPull(param);
                                p("REMOTE CHAT PULL JSON: '" + json + "'");
                                outFile.write(json.getBytes());
                                outFile.close();
                            } else {
                                p("---------- Chat Pull(LOCAL)");
                                p("msg_date: " + msg_date);

                                String results = "";

                                results += "{\n";
                                results += "\"messages\": [\n";
                                boolean bfirst = true;
                                Integer likes=0;
                                ArrayList<UserMessage> msgs = new ArrayList<UserMessage>();
                                if(sMD5==null || sMD5.trim().length()==0){
                                    msgs=chats.getMessagesbyDate(Long.valueOf(msg_date));
                                }else{
                                    msgs=chats.getCommentsbyDate(sMD5,Long.valueOf(msg_date));
                                    likes=chats.getLikes(sMD5);
                                }

                                for (UserMessage msg: msgs) {
                                    p(msg.getTimestamp() + " " + msg.getUsername() + " " + msg.getMessage());
                                    if (bfirst) {
                                        results += "{\n";
                                        bfirst = false;
                                    } else {
                                        results += ",{\n";
                                    }

                                    results += "\"msg_date\": \"" + msg.getTimestamp() + "\",\n";
                                    results += "\"msg_type\": \"" + msg.getMessageType() + "\",\n";
                                    results += "\"msg_user\": \"" + msg.getUsername() + "\",\n";
                                    results += "\"msg_body\": \"" + msg.getMessage() + "\"\n";
                                    results += "}\n";

                                }

                                results += "]\n";
                                results += ",\"likes\":"+likes+"\n";
                                results += "}\n";
                                outFile.write(results.getBytes());
                                outFile.close();

                                p("---------- End Chat Pull");

                            }
                        } else {

                        }
                    }

                    if (epName.equals("chat_clear.fn")) {
                        if (isRequestAdmin(sAuthUUID, bUserAuthenticated)) { // SECURITY (#3722): wipes the GLOBAL chat; admin only (uiv5 documents it as admin-only)
                            UserSession us = uuidmap.get(sAuthUUID);
                            if (us != null && us.isRemote()) {
                                p("REMOTE CHAT CLEAR ");
                                RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                                ra.setUuid(us.getUuid());
                                String param = "";
                                String json = ra.remoteChatClear(param);
                                p("REMOTE CHAT CLEAR JSON: '" + json + "'");
                                outFile.write(json.getBytes());
                                outFile.close();
                            } else {
                                p("---------- Chat Clear(LOCAL)");
                                chats.clearChats();
                                String results = "{\"result\":true}";
                                outFile.write(results.getBytes());
                                outFile.close();

                                p("---------- End Chat Pull");

                            }
                        } else {

                        }
                    }

                    if (epName.equals("chat_push.fn")) {
                        if (bUserAuthenticated) {
                            UserSession us = uuidmap.get(sAuthUUID);
                            if (us != null && (us.isRemote() || isValidMultiClusterID(sMultiClusterID))) {
                                p("REMOTE CHAT PUSH ");
                                RemoteAccess ra = null;
                                if(isValidMultiClusterID(sMultiClusterID)){
                                    ra=MultiClusterManager.getInstance().getRA(us.getUsername(), sMultiClusterID);
                                }else{
                                    ra=new RemoteAccess(us.getRemoteCluster());
                                    ra.setUuid(us.getUuid());
                                }

                                String param = fname.split("chat_push.fn\\?")[1];
                                p("REMOTE CHAT PUSH PARAM: '" + param + "'");
                                String json = ra.remoteChatPush(param);
                                outFile.write(json.getBytes());
                                outFile.close();
                            } else {
                                p("---------- Chat Push");
                                p("msg_date: " + msg_date);
                                p("msg_type: " + msg_body);
                                p("msg_user: " + msg_user);
                                p("msg_body: " + msg_body);
                                if(sMD5!=null){
                                    p("md5: "+sMD5);
                                }


                                int res =0;
                                if(msg_type.equalsIgnoreCase("CHAT") || msg_type.equalsIgnoreCase("EVENT")){
                                    res=chats.addMessage(Long.valueOf(msg_date), msg_type, msg_user, msg_body);
                                }else if(msg_type.equalsIgnoreCase("COMMENT")){
                                    res=chats.addComment(sMD5,Long.valueOf(msg_date), msg_type, msg_user, msg_body);
                                }else if(msg_type.equalsIgnoreCase("LIKE") || msg_type.equalsIgnoreCase("FB")){
                                    if(msg_type.equalsIgnoreCase("LIKE")){
                                        res=chats.addLike(sMD5);
                                    }else{
                                        res=1;
                                    }

                                    Date utcDate=DateUtil.getUTCDate();
                                    sFileName = wf.get_row_attribute(keyspace, "Standard1", sMD5, "name", dbmode);
                                    String file_path_webapp="/cass/getfile.fn?sNamer="+sMD5;
                                    String file_remote_webapp="/cass/openfile.fn?sNamer="+sMD5;
                                    String file_folder_webapp="/cass/openfolder.fn?sNamer="+sMD5;
                                    String ext = sFileName.substring(sFileName.lastIndexOf(".")+1, sFileName.length()).toLowerCase();
                                    String video_url_webapp="/getvideo.m3u8?md5="+sMD5;
                                    String tags=wf.getTagsForFile(sMD5,msg_user);

                                    if(THUMBNAIL_OUTPUT_DIR==null || THUMBNAIL_OUTPUT_DIR.trim().length()==0){
                                        loadPropsProcessor();
                                    }
                                    String sThumbnails=wf.getThumbnails(sMD5,THUMBNAIL_OUTPUT_DIR);
                                    if(sThumbnails.trim().length()==0){
                                        res=chats.addMessage(utcDate.getTime(), "EVENT", msg_user, "{'#'play'#':true,'#'file_tags'#':'#'"+tags+"'#','#'file_thumbnail'#':'#'"+sThumbnails+"'#','#'video_url_webapp'#':'#'"+video_url_webapp+"'#','#'file_ext'#':'#'"+ext+"'#','#'file_group'#':'#'"+wf.getFileGroup(sFileName)+"'#','#'nickname'#':'#'"+sMD5+"'#','#'file_folder_webapp'#':'#'"+file_folder_webapp+"'#','#'file_remote_webapp'#':'#'"+file_remote_webapp+"'#','#'file_path_webapp'#':'#'"+file_path_webapp+"'#', '#'name'#':'#'"+sFileName+"'#','#'msg'#':'#'LIKE "+sFileName+"'#'}");
                                    }else{
                                        String msg="'#'LIKE'#'";
                                        if( msg_type.equalsIgnoreCase("FB")){
                                            msg="'#'Share on Facebook'#'";
                                        }
                                        String likeTemplate="{ '#'play'#':true,'#'file_tags'#':'#'"+tags+"'#', '#'file_thumbnail'#':'#'"+sThumbnails+"'#','#'video_url_webapp'#':'#'"+video_url_webapp+"'#','#'file_ext'#':'#'"+ext+"'#', '#'file_group'#':'#'"+wf.getFileGroup(sFileName)+"'#','#'nickname'#':'#'"+sMD5+"'#','#'file_folder_webapp'#':'#'"+file_folder_webapp+"'#','#'file_remote_webapp'#':'#'"+file_remote_webapp+"'#','#'file_path_webapp'#':'#'"+file_path_webapp+"'#', '#'name'#':'#'"+sFileName+"'#','#'thumbnail'#':'#'"+sThumbnails+"'#','#'msg'#':"+msg+"}";
                                        res=chats.addMessage(utcDate.getTime(), "EVENT", msg_user, likeTemplate);
                                    }



                                }
                                String results = "";
                                results += "{\n";
                                results += "\"res\":" + res + "\n";
                                results += "}\n";

                                outFile.write(results.getBytes());
                                outFile.close();

                                p("---------- End Chat Push");

                            }
                        } else {

                        }

                    }



                }

                if (targ.isDirectory()) {
                    File ind = new File(targ, "index.html");
                    if (ind.exists()) {
                        targ = ind;
                    }
                }
            }

            else {
            }


            //GET HANDLER (VAULT FILE)
            if (doingGet && vaultMode) {
                get_vault_file(31300, sPathDec);

                targ = new File ("vault/" + sPathDec);

                boolean OK = printHeaders(targ, ps, bFull, sFileRange, true, sPathDec, false, sBoxUser, sGetFileExt, false, sKeyPassword, sIV, null, null, false, 0, "", "");
                if (OK) {
                    sendFile(targ, ps);
                }

            }
            //GET HANDLER (LOCAL FILE)
            if (doingGet && !vaultMode) {
                //p("Print headers GET");
                //p("spathdec = '" + sPathDec + "'");
                String sPathDec2 = sPathDec;
                //p("spathdec2 decoded = '" + sPathDec2 + "'");

//                if (targ.exists()) {
//                    p(targ.getCanonicalPath() + "EXISTS");
//                } else {
//                    p(targ.getCanonicalPath() + "NOT EXISTS");
//                }

                //targ = new File ("/" + sPathDec2);

                if (!bRedirect) {
                    boolean OK =false;
                    boolean failMobile = false;
                    if(bMobile && !bUserAuthenticated && !epName.equals("login.fn") && !epName.equals("getcluster.fn")
                            && !epName.equals("getsession.fn")){
                        failMobile = true;
                    }

                    OK= printHeaders(targ, ps, bFull, sFileRange, false, sPathDec, bAuth, sBoxUser, sGetFileExt, failMobile, sKeyPassword, sIV, uuid, cluster, aesEncryptSession, aesSizeSession, sNamer, sGetFileName);

                    // F6: Add chunk MD5 header for download integrity verification
                    if (!sChunkMD5.isEmpty()) {
                        ps.print("X-Chunk-MD5: " + sChunkMD5);
                        ps.write(EOL);
                    }

                    if (OK) {
                        if (bFull) {
                            sendFile(targ, ps);
                        } else {
                            sendFilePartial(targ, ps, nFileStart, nFileEnd);
                        }
                    } else {
                        if (sPathDec2.contains("backup_")){
                            //Generate .gen file if not exist
                            File tmpFile = new File(sPathDec2 + ".gen");
                            if (!tmpFile.exists()) {
                                FileWriter fw = new FileWriter(sPathDec2 + ".gen", false);
                                BufferedWriter outgen = new BufferedWriter(fw);
                                outgen.close();
                                log("GEN FILE GENERATED: " + sPathDec2 + ".gen", 2);
                            }
                        }
                        send404(targ, ps);
                    }
                } else {
                    boolean OK = printHeadersRedirect(targ, ps, sRedirectURI, bWindows,bLinux, sRemote, bWindowsServer);
                }
            }
            //POST HANDLER
            if (doingPost) {
                p("doingPost = true");

                // AUTH GATE (AUDIT Issue #3): reject POST uploads without valid session.
                // rpc.php is an internal endpoint used by the legacy Flash client and has
                // its own auth flow; leave it alone. Everything else requires a valid cookie.
                // SECURITY (#3725): ALL POST requires a valid session. The old rpc.php exemption let an
                // anonymous POST to any target containing "rpc.php" skip auth (index autocomplete leak +
                // file write to a request-derived path). The legacy Flash client that used it is gone.
                if (!bUserAuthenticated) {
                    log("POST rejected --noauth: " + fname, 1);
                    sec("post_refused", secPath, 401);
                    ps.print("HTTP/1.1 " + HTTP_UNAUTHORIZED + " Unauthorized");
                    ps.write(EOL);
                    ps.print("Content-type: text/plain");
                    ps.write(EOL);
                    ps.print("Content-length: 0");
                    ps.write(EOL);
                    ps.write(EOL);
                    ps.close();
                    s.close();
                    return;
                }
                // SECURITY (#3077): refuse an oversized POST body before reading it.
                if (postTooLarge(csrfH)) { sec("post_too_large", secPath, 413); rejectPost413(ps, s, fname, csrfH[5]); return; }

                String sQueryStringTmp = processPost(ps, nread);

                String sQueryString = URLDecoder.decode(sQueryStringTmp, "UTF-8");
                p("Print headers POST: " + sQueryString);

                p("fname POST: '" +  fname + "'");
                // SECURITY (#3725): never derive the output path from the request target. Always write
                // to a fixed temp file; remember separately whether this was an rpc.php autocomplete POST.
                boolean isRpcPost = epName.equals("rpc.php");
                fname = "temp_post.txt";
                String sPathDec = root + File.separator + fname;
                //p("sPathDec: " +  sPathDec);
                targ = new File(sPathDec);
                p("POST CASE file: " +  targ.getAbsolutePath());
                String sFileNew = targ.getAbsolutePath();
                FileOutputStream outFile = new FileOutputStream(sFileNew);

                String res = "";
                if (!isRpcPost) {
                    res = "OK@@@";
                } else {
                    boolean bRetry = true;
                    int nCount = 3;
                    while (bRetry && nCount > 0) {
                        UserSession us = uuidmap.get(sAuthUUID);
                        String sUser;
                        if(us != null){
                            sUser = us.getUsername();
                        }else{
                            sUser = null;
                        }
                        if(us == null || !us.isRemote()){
                            res = wf.echoac(sQueryString, dbmode, sUser);
                        }else{
                            RemoteAccess ra = new RemoteAccess(us.getRemoteCluster());
                            ra.setUuid(us.getUuid());
                            String json = ra.remoteSuggest(".all", ".all", sQueryString, "6");
                            res = HtmlFromJSON.getSuggestion(sQueryString, sUser, json);
                        }
                        if (!res.contains("ERROR_")) {
                            bRetry = false;
                        } else {
                            //error;
                            nCount = nCount - 1;
                            pw(res + " SLEEPING BEFORE RETRY. Count = " + nCount);
                            long lSleep = 100;
                            try {
                                Thread.sleep(lSleep);
                            } catch (Exception ex) {

                            }
                        }
                    }
                }

                byte[] kk = res.getBytes();
                outFile.write(kk);
                outFile.close();

                //targ = new File(sFile);
                boolean OK = printHeadersPost(targ, ps);
                if (OK) {
                    sendFilePost(targ,ps);
                } else {
                    send404(targ, ps);
                }
            }
            if (genFile) {
                p("deleting tmp file: " + targ.getAbsolutePath());
                boolean bres = targ.delete();
                p("delete res: " + bres);
            }
        } catch (Throwable ex) {
            // Instrumentation (2026-04-19): route worker exceptions to rtserver.log
            // so empty-body 200 responses leave a forensic trail. Previously only
            // p()'d to stdout + stderr, which never reached the log file.
            // Note: fname is out of scope here (declared inside the inner try),
            // but the stack trace above will identify the handler.
            log("WORKER-EXC: err=" + ex.getClass().getSimpleName()
                    + ": " + ex.getMessage(), 1);
            ex.printStackTrace();
        } finally {

            if (dbmode.contains("cass")) {
                //int res = wf.disconnectCassandra();
                //p("disconnect: " + res);
            }

            //wf = null;

            s.close();
            long freeMem;
            Runtime r = Runtime.getRuntime();
            freeMem = r.freeMemory();
            //p("freemem1 = " + freeMem);
            //r.gc();
            freeMem = r.freeMemory();
            //p("freemem2 = " + freeMem);
            timestamp2 = System.currentTimeMillis();
            long timestamp = timestamp2 - timestamp1;
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
            String sDate = sdf.format(timestamp);
            //p("Elapsed: " + sDate);
            int nSeconds  = (int) timestamp / 1000;
            //p("Elapsed: " + nSeconds);
            if (nSeconds > timeshut*60) {
                p(timeshut + " mins have elapsed. ");
                if (bExitAfterTimeshut) {
                    p("exiting...");
                    System.exit(0);
                }
            }
            //p("--------done--------");

        }
    }

    private String getVersion() throws IOException {
        String sBuild = "??";
        // Historically this only checked "../../update.last" which was
        // CWD-relative and only worked in one specific DEV layout. PROD from
        // /Applications/ failed: jpackage sets CWD to "/" at launch and the
        // file lives at Contents/app/update.last. Now try several strategies:
        //   1. Bundle-relative via the JAR location (PROD-jpackage reliable)
        //   2. Legacy CWD-relative paths (DEV compatibility)
        String fname = bWindowsServer ? "update.new" : "update.last";
        java.util.List<String> candidates = new java.util.ArrayList<>();

        // 1. Resolve from the running JAR's location. In PROD jpackage builds,
        //    the uber JAR lives at .../alt-core.app/Contents/app/scrubber/target/
        //    and update.last sits at .../alt-core.app/Contents/app/update.last.
        try {
            java.net.URL jarUrl = WebServer.class.getProtectionDomain()
                    .getCodeSource().getLocation();
            File jar = new File(jarUrl.toURI());
            // Walk up until we find the file; caps at 6 levels to avoid scanning the whole FS.
            File dir = jar.getParentFile();
            for (int i = 0; i < 6 && dir != null; i++) {
                File candidate = new File(dir, fname);
                if (candidate.exists()) {
                    candidates.add(candidate.getAbsolutePath());
                    break;
                }
                dir = dir.getParentFile();
            }
        } catch (Exception ignored) {
            // Fall through to CWD-relative strategies below
        }

        // 2. Legacy DEV candidates (CWD-relative, for ./run.sh which cd's into scrubber/)
        candidates.add("../" + fname);
        candidates.add("../../" + fname);
        candidates.add(fname);

        for (String path : candidates) {
            File fb = new File(path);
            if (fb.exists()) {
                try (FileReader fr = new FileReader(fb);
                     BufferedReader br = new BufferedReader(fr)) {
                    String line = br.readLine();
                    if (line != null && !line.trim().isEmpty()) {
                        sBuild = line.trim();
                        break;
                    }
                }
            }
        }
        return sBuild;
    }

    private String findtag(String fname) {

        String delimiters = "?&";
        StringTokenizer st = new StringTokenizer(fname, delimiters, false);
        String sHash = "";
        String sHiddenPw = "";
        String res = "";

        try {
            while (st.hasMoreTokens()) {
                String text2 = st.nextToken();
                p("text2 = '" + text2 + "'");
                if (text2.contains("tag=")) {
                    String sHashEnc = text2.substring(4, text2.length());
                    p("sHash = '" + sHashEnc + "'");
                    sHash = URLDecoder.decode(sHashEnc, "UTF-8").toLowerCase();
                    // Sanitize tag: strip HTML/script tags to prevent stored XSS
                    sHash = sHash.replaceAll("<[^>]*>", "").trim();
                    if (sHash.contains("hidden:")) {
                        sHiddenPw = sHash.substring(7,sHash.length());
                        p("sHiddenPw = '" + sHiddenPw + "'");
                        res += "sHiddenPw: '" + sHiddenPw + "'";
                    }
                }
            }
            p("Found tag sHash: " + sHash);
            return sHash;
        } catch (Exception ex) {
            ex.printStackTrace();
            pe("Exception findtag()");
            return "ERROR";
        }
    }

    private void applytag(String fname, WebFuncs wf, String sAuthUUID) throws UnsupportedEncodingException {
        String res = "";
        String delimiters;
        StringTokenizer st;
        delimiters = "?&";
        st = new StringTokenizer(fname, delimiters, false);
        Boolean bDeleteTag = false;
        String sHash = "";
        String sHiddenPw = "";
        String sDeleteTagValue = "";
        Boolean bSomethingDeleted = false;

        sHash = findtag(fname);  /// find the tag first , before loop

        while (st.hasMoreTokens()) {
            String text2 = st.nextToken();
            p("text2 = '" + text2 + "'");
            if (text2.contains("tag=")) {
                String sHashEnc = text2.substring(4, text2.length());
                p("sHash = '" + sHashEnc + "'");
                sHash = URLDecoder.decode(sHashEnc, "UTF-8").toLowerCase();
                // Sanitize tag: strip HTML/script tags to prevent stored XSS
                sHash = sHash.replaceAll("<[^>]*>", "").trim();
                res += "Hash: '" + sHash + "'";
                if (sHash.contains("hidden:")) {
                    sHiddenPw = sHash.substring(7,sHash.length());
                    p("sHiddenPw = '" + sHiddenPw + "'");
                    res += "sHiddenPw: '" + sHiddenPw + "'";
                }
            }

            if (text2.contains("DeleteTag=")) {
                sDeleteTagValue = text2.substring(text2.indexOf("=") + 1, text2.length());
                if (sDeleteTagValue.length() > 0) {
                    bDeleteTag = true;
                }
            }

            if (text2.contains("=on")) {

                String sObjectID = text2.substring(0, text2.indexOf("="));
                String sObjectID2 = String.format("%32s", sObjectID).replace(" ","0");

                p("sObjectID = " + sObjectID);
                p("sObjectID (after fix) = " + sObjectID2);

                if (bDeleteTag) {
                    p("deleting hash <" + keyspace + "," + sObjectID + "," + sHash + ">");
                    res += "deleting hash <" + keyspace + "," + sObjectID + "," + sHash + ">";
                    String sDateModified = wf.get_row_attribute(keyspace, "Standard1", sObjectID, "date_modified", dbmode);
                    res += "sDateModified = '" + sDateModified + "' ";
                    p("date modified <" + sDateModified + ">");
                    res += wf.delete_hash(keyspace, sObjectID, sHash, sDateModified, dbmode);
                    bSomethingDeleted = true;
                    if (sHiddenPw.length() > 0) {
                        res += wf.delete_column(keyspace, "Standard1", sObjectID, "hidden", dbmode);
                        p("deleting hash hidden@ <" + keyspace + "," + sObjectID + ">");
                        res += wf.delete_column(keyspace, "Standard1", "hidden@", sObjectID, dbmode);
                        wf.remove_hidden(sObjectID);
                    }
                }
                else {
                    p("inserting hash <" + keyspace + "," + sObjectID + "," + sHash + ">");
                    res += "inserting hash <" + keyspace + "," + sObjectID + "," + sHash + ">";
                    boolean bAutoComplete = true;
                    if (sHiddenPw.length() > 0) {
                        p("inserting hash <" + keyspace + "," + sObjectID + "," + sHiddenPw + ">");
                        int re = wf.insert_name_value(keyspace, "Standard1", sObjectID, "hidden", sHiddenPw, dbmode);
                        p("inserting hash hidden@ <" + keyspace + "," + sObjectID + "," + sHiddenPw + ">");
                        re = wf.insert_name_value(keyspace, "Standard1", "hidden@", sObjectID, sHiddenPw, dbmode);
                        wf.insert_hidden(sObjectID, sHiddenPw);
                        bAutoComplete = false;
                    }
                    String sDateModified = wf.get_row_attribute(keyspace, "Standard1", sObjectID, "date_modified", dbmode);
                    res += "sDateModified = '" + sDateModified + "' ";
                    p("date modified <" + sDateModified + ">");
                    res += wf.insert_hash(keyspace, sObjectID, sHash, bAutoComplete, sDateModified, dbmode);
                }
            }
        }
        //if no checks, then delete only the clicked tag.. this is for the case when user clicks an X, without selecting any objects.
        if (bDeleteTag && !bSomethingDeleted) {
            p("deleting clicked hash <" + keyspace + "," + sDeleteTagValue + "," + sHash + ">");
            res += "deleting clicked hash <" + keyspace + "," + sDeleteTagValue + "," + sHash + ">";
            String sDateModified = wf.get_row_attribute(keyspace, "Standard1", sDeleteTagValue, "date_modified", dbmode);
            res += "sDateModified = '" + sDateModified + "' ";
            p("date modified <" + sDateModified + ">");
            res += wf.delete_hash(keyspace, sDeleteTagValue, sHash, sDateModified, dbmode);

            if (sHiddenPw.length() > 0) {
                res += wf.delete_column(keyspace, "Standard1", sDeleteTagValue, "hidden", dbmode);
                p("deleting hash hidden@ <" + keyspace + "," + sDeleteTagValue + ">");
                res += wf.delete_column(keyspace, "Standard1", "hidden@", sDeleteTagValue, dbmode);
                wf.remove_hidden(sDeleteTagValue);
            }
        }

        if(!bDeleteTag){
            if(!sHash.isEmpty()){
                ShareController shareCollection = ShareController.getInstance();

                UserSession us = uuidmap.get(sAuthUUID);
                String sUser;
                if(us != null){
                    sUser = us.getUsername();
                }else{
                    sUser = null;
                }
                if(!UserCollection.getInstance().getUserAdmin().getUsername().equals(sUser)){
                    ShareToken share = shareCollection.getStoredShareToken(sHash);
                    if(share == null){
                        Collection<User> users = new ArrayList<User>();
                        users.add(UserCollection.getInstance().getUsersByName(sUser));
                        String clusterToken = getClusterToken();
                        String bridgeHost = GetConfig("bridge-host", appendage + "../scrubber/config/www-bridge.properties");
                        String bridgeSecure = GetConfig("secure", appendage + "../scrubber/config/www-bridge.properties");
                        String allowremote = GetConfig("allowremote", appendage + "config/www-server.properties");
                        String bridgePort = GetConfig("bridge-port", appendage + "../scrubber/config/www-bridge.properties");

                        share = shareCollection.createShare(getClusterID(), users, ShareTypes.TAG, bridgeHost, bridgePort, bridgeSecure, clusterToken, sHash, allowremote);
                        p("sharetoken = " + share.getShare_token() + " created");
                    }else{
                        p("share already exists");
                    }
                }else{
                    p("user is admin not share token created");
                }
            }
        }
    }

    private void sharepage(String sAuthUUID, WebFuncs wf, FileOutputStream outFile, boolean debug) throws IOException {
        String res2 = "";

        String allowremote = GetConfig("allowremote", "config/www-server.properties");
        if (allowremote.equals("true")) {
            String sLink = "https://web.alterante.com/cass/index.htm?cluster=" + getClusterID();
            res2 += "Use this link to access this computer remotely:" + "<br>" +
                    "<a target=\"blank\" href=\"" + sLink + "\">" + sLink + "</a><br><br>";
        } else {
            res2 += "Remote Access is currently disabled. Go to 'Settings > Network and Users' to enable it." + "<br><br>";
        }

        res2 += "<table id=\"sharestable\" cellpadding=\"10\" border=" + "\"1\"" + ">";


        res2 += getSharesTableContent(debug);


        res2 += "</table>";


        File f = new File (root + File.separator + "cass/shares.htm");
        String sBuffer = loadFileStr(f);
        sBuffer = sBuffer.replace("***REP***", res2);

        UserSession us = uuidmap.get(sAuthUUID);
        String sUser;
        if(us != null){
            sUser = us.getUsername();
        }else{
            sUser = null;
        }
        SortableValueMap<String,Integer> tags = wf.getTags(sUser);
        Set<String> allTags = tags.keySet();
        String tagsstring = "";
        for (String string : allTags) {
            tagsstring +=  "<option>" + string + "</option>";
        }

        sBuffer = sBuffer.replace("***REP1***", tagsstring);


        byte[] kk = sBuffer.getBytes();
        outFile.write(kk);
    }

    public void send_tls2(
            String _sMailTo,
            String _sMailSubject,
            String _sMailMessage,
            String _sMailAttachment,
            String _sMailHost,
            String _sMailPort,
            String _sMailUser,
            String _sMailPassword,
            String _sFileName
    ) {

        log("send_tls", 2);

        final String username = _sMailUser;
        final String password = _sMailPassword;

        log("file: '" + _sMailAttachment + "'",2);
        log("filename: '" + _sFileName + "'",2);
        log("mailto: '" + _sMailTo + "'",2);
        log("message: '" + _sMailMessage + "'",2);
        log("user: '" + _sMailUser + "'",2);
        log("host: '" + _sMailHost + "'",2);
        log("port: '" + _sMailPort + "'",2);

        String _sMailTo2 = "";
        try {
            _sMailTo2 = URLDecoder.decode(_sMailTo, "UTF-8");
        } catch (Exception e) {
            e.printStackTrace();
            return;
        }
        log("mailto2: '" + _sMailTo2 + "'",2);

        String _sMailMessage2 = "";
        try {
            _sMailMessage2 = URLDecoder.decode(_sMailMessage, "UTF-8");
        } catch (Exception e) {
            e.printStackTrace();
            log(e.getMessage(),2);
            return;
        }
        log("mailto2: '" + _sMailTo2 + "'",2);


        //String host = "smtp.live.com";
        //int port = 587;
        //int port = Integer.parseInt(_sMailPort);

        //String username = "agoyen@hotmail.com";
        //String password = "Inspiron800m";

        Properties props = new Properties();

        props.put("mail.smtp.host", _sMailHost);
        //props.put("mail.smtp.socketFactory.port", "587");
        //props.put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory");
        props.put("mail.smtp.port", _sMailPort);

        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");

        //props.put("mail.from", "agoyen@hotmail.com");
        //props.put("mail.smtp.socketFactory.fallback", "false");

        //Session session = Session.getInstance(props);
        Session session = Session.getInstance(props,
                new javax.mail.Authenticator() {
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(username, password);
                    }
                });

        try {
            log("preparing message",2);
            Message message = new MimeMessage(session);

            message.setFrom(new InternetAddress(username));

            //message.setFrom(new InternetAddress("zombie@zombies.com"));
            //Address address[] = new InternetAddress[1];
            //address[0] = new InternetAddress("agoyen@hotmail.com", "Alex");
            //message.setReplyTo(address);

            message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(_sMailTo2));
            message.setSubject(_sMailSubject);

            BodyPart messageBodyPart = new MimeBodyPart();

            // Fill the message
            messageBodyPart.setText(_sMailMessage2);

            Multipart multipart = new MimeMultipart();
            multipart.addBodyPart(messageBodyPart);

            //String filename = "image.jpg";

            //part two
            messageBodyPart = new MimeBodyPart();
            DataSource source = new FileDataSource(_sMailAttachment);
            //messageBodyPart.setDataHandler(new DataHandler(source));

//            String delimiters = "/\\";
//            StringTokenizer st = new StringTokenizer(_sMailAttachment, delimiters, true);
//            String filename = "";
//            Integer nTokens = st.countTokens();
//
//            while (st.hasMoreTokens()) {
//                String w = "";
//                w = st.nextToken();
//                if (w.length() > 1) {
//                    log(" string name: '" + w + "'");
//                    filename = w;
//                }
//            }

            messageBodyPart.setFileName(_sFileName);

            multipart.addBodyPart(messageBodyPart);

            message.setContent(multipart);

            log("connecting",2);
            //Transport transport = session.getTransport("smtp");
            //transport.connect(host, port, username, password);
            log("sending",2);
            Thread.currentThread().setContextClassLoader(getClass().getClassLoader());
            Transport.send(message);
            log("done",2);

        } catch (MessagingException e) {
            log("-->MessagingException",0);
            e.printStackTrace();
            log(e.getMessage(),0);

            StringWriter sWriter = new StringWriter();
            e.printStackTrace(new PrintWriter(sWriter));
            log(sWriter.getBuffer().toString(), 2) ;

//            StackTraceElement[] stackTrace = e.getStackTrace();
//            for (StackTraceElement element : stackTrace)  {
//              final String exceptionMsg =
//               "Exception thrown from " + element.getMethodName()
//                + " in class " + element.getClassName() + " [on line number "
//                + element.getLineNumber() + " of file " + element.getFileName() + "]";
//              log(exceptionMsg);
//            }

        } catch (Exception e) {
            log("-->Exception",0);
            e.printStackTrace();
            log(e.getMessage(),0);
        }
    }

    boolean printHeadersPost(File targ, PrintStream ps) throws IOException {
        boolean ret = false;
        int rCode = 0;

        rCode = HTTP_OK;
        ps.print("HTTP/1.0 " + HTTP_OK + " OK");
        ps.write(EOL);
        ret = true;

        log("From " +s.getInetAddress().getHostAddress()+": POST " +
                "-->"+rCode, 1);

        ps.print("Server: Simple java");
        ps.write(EOL);
        ps.print("Date: " + (new Date()));
        ps.write(EOL);
        ps.print("Content-length: " + targ.length());
        ps.write(EOL);

        return ret;

    }

    boolean printHeadersRedirect(File targ, PrintStream ps, String _uri, boolean bWindows,boolean bLinux, String sRemote, boolean bWindowsServer) throws IOException {
        int rCode = 0;
        rCode = HTTP_NO_CONTENT;
        ps.print("HTTP/1.1 " + rCode + " No Content");
        ps.write(EOL);

        log("From " +s.getInetAddress().getHostAddress()+": GET " +
                targ.getAbsolutePath()+"-->"+rCode, 1);
        return openFile(_uri, bWindows, sRemote, bLinux);
    }

    boolean openFile(String _uri, boolean bWindows, String sRemote, boolean bLinux) {
        try {

            p("old string = '" + _uri + "'");

            String uri2 = URLDecoder.decode(_uri, "UTF-8");

            //_uri = _uri.replaceAll("%3A", ":");
            //_uri = _uri.replaceAll("%2F", "/");
            //_uri = _uri.replaceAll("%2E", ".");
            //_uri = _uri.replaceAll("%5C", "\\");
            //_uri = _uri.replaceAll("+", " ");

            p("bWindows = '" + bWindows + "'");
            p("bWindowsServer = '" + bWindowsServer + "'");
            p("sRemote = '" + sRemote + "'");
            boolean bRemote = false;
            if (sRemote.equals("1")) {
                bRemote = true;
            }

            p("new string = '" + uri2 + "'");
            if (uri2.substring(0,1).equalsIgnoreCase("/") && (bWindows || bRemote)) {
                uri2 = uri2.substring(1, uri2.length());
            }

            p("new string2 = '" + uri2 + "'");
            if (uri2.substring (uri2.length()-1, uri2.length()) .equals("/")) {
                String uri3 = uri2.substring(0,uri2.length()-1);
                uri2 = uri3;
            }
            p("new string3 = '" + uri2 + "'");

            if (bRemote) {
                if (bWindowsServer) {
                    //windows serve
                    uri2 = uri2.replace("/", "\\");
                } else {
                    //mac/linux server
                    if (!uri2.startsWith("/")) {
                        uri2 = "/" + uri2;
                    }
                }
                //bWindows = true;
            }
            p("new string4 = '" + uri2 + "'");

            //String runstring = "cmd /C start " + uri2;
            //boolean bFile = false;

            if ((bWindows && !bRemote) || (bRemote && bWindowsServer) ) {

                p("windows case (file)");

                String[] runstring;


                if ( uri2.contains(".")) {
                    p("windows case (file) [1]");
                    //it's a file
                    //runstring = "cmd /C " + "\"" + uri2 + "\"";
                    //runstring = new String[]{"explorer",uri2};
                    //runstring = new String[]{"cmd", "/C", uri2};
                    //runstring = new String[]{uri2};
                    //runstring = new String[]{"\"",uri2,"\""};

                    if(uri2.startsWith("\\") && uri2.endsWith("\\")){
                        uri2 =uri2.substring(1,uri2.length()-1);
                    }

                    uri2 = "\"" + uri2 + "\"";

                    p("windows case (file) [2]: <" + uri2 + ">");

                    log("desktop open file a = <" + uri2 + ">", 2);
                    uri2 = uri2.replace("/", "\\");
                    log("desktop open file b = <" + uri2 + ">", 2);

                    //File f = new File(uri2);
                    //Desktop.getDesktop().open(f);

                    runstring = new String[]{"explorer",uri2};

                    Runtime.getRuntime().exec(runstring);

                } else {
                    //it's a directory
                    //runstring = "cmd /C " + "\"" + "start " + uri2 + "\"";
                    //runstring = new String[]{"explorer", "\"" + uri2 + "\""};

                    //uri2 = "\"" + uri2 + "\"";

                    p("windows case (dir)");

                    log("desktop open dir a = <" + uri2 + ">", 2);
                    uri2 = uri2.replace("/", "\\");
                    log("desktop open dir b = <" + uri2 + ">", 2);

                    String uri3 = "";
                    if (sFileNameFolder.length() > 0) {

                        String[] tokens = uri2.split("\\s");

                        runstring = new String[tokens.length + 3];
                        runstring[0] = "explorer";
                        runstring[1] = "/select,";
                        int i = 2;
                        for (String token: tokens) {
                            runstring[i] = token;
                            i++;
                        }
                        runstring[i] = "\\" + sFileNameFolder;

                        //uri2 = "/select," + uri2 + "\\" + sFileNameFolder;

                    } else {
                        uri2 = "\"" + uri2 + "\"";
                        runstring = new String[]{"explorer",uri2};
                    }
                    //log("desktop open dir c = <" + uri2 + ">");

                    for (int i=0;i<runstring.length;i++) {
                        p("runstring[" + i + "] = " + runstring[i]);
                    }

                    //runstring = new String[]{"explorer",uri2};
                    //runstring = new String[]{ "explorer" , "c:\\users\\agf\\test\\space" , "balls\\"};

                    log("open directory = <" + uri2 + ">", 2);
                    Runtime.getRuntime().exec(runstring);

                }

                //File file = new File(uri2);
                //Desktop.getDesktop().open(file);
                //Desktop.getDesktop().open(new File (uri2));
            } else {


                p("--- mac/linux case");

                //mac case
                String runstringm;
                //String[] runstring;
                //macintosh case
                //runstring = new String[]{"open", uri2};
                //Desktop.getDesktop().open(new File (uri2));

                if (!uri2.startsWith("/")) {
                    uri2 = "/" + uri2;
                }


                runstringm = "open " + uri2;

                //runstring = new String[]{"open","\"" + uri2 + "\""};

                String[] runstring = {"sudo",
                        "open",
                        uri2 };


                log("runstring = '" + runstring + "'", 2);
                //Runtime.getRuntime().exec(runstring);


                List<String> commands = new ArrayList<String>();
                //commands.add("sudo");
                commands.add(bLinux?(new File(uri2).isDirectory() ?"nautilus": "eog"):"open");//eog(fotos) y nautilus(carpetas) testeado para Ubuntu
                commands.add(uri2);

                int i = 0;
                for (String cmd: commands) {
                    p("commands[" + i + "] = " + cmd);
                    i++;
                }
                //p(commands);

                //Run macro on target
                ProcessBuilder pb = new ProcessBuilder(commands);
                //pb.directory(new File("/home/narek"));
                //pb.redirectErrorStream(true);
                Process process = pb.start();
            }

            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    boolean printHeaders(File targ, PrintStream ps, boolean bFull, String sFileRange, boolean _vaultmode, String sPathDec,
                         boolean _sendcookie, String _boxuser, String _sGetFileExt, boolean failMobile, String passwordkey ,String iv,
                         String _uuid, String cluster, boolean aesencrypt, int aessize, String sMD5, String _sFileName) throws IOException {
        boolean ret = false;
        int rCode = 0;
        if(failMobile){
            //PARTIAL MODE
            rCode = HTTP_UNAUTHORIZED;
            ps.print("HTTP/1.1 " + HTTP_UNAUTHORIZED + " Partial Content");
            ps.write(EOL);
            ret = true;
        }else{
            if (!targ.exists()) {
                rCode = HTTP_NOT_FOUND;
                ps.print("HTTP/1.1 " + HTTP_NOT_FOUND + " not found");
                ps.write(EOL);
                ret = false;
            }  else {
                if (bFull) {
                    rCode = HTTP_OK;
                    ps.print("HTTP/1.1 " + HTTP_OK + " OK");
                    ps.write(EOL);
                    ret = true;
                } else {
                    //PARTIAL MODE
                    rCode = HTTP_PARTIAL;
                    ps.print("HTTP/1.1 " + HTTP_PARTIAL + " Partial Content");
                    ps.write(EOL);
                    ret = true;
                }
            }
        }
        log("From " +s.getInetAddress().getHostAddress()+": GET " +
                targ.getAbsolutePath()+"-->"+rCode, 1);
        ps.print("Server: Simple java");
        ps.write(EOL);
        ps.print("Date: " + (new Date()));
        ps.write(EOL);


        p("_sendcookie = " + _sendcookie);

        if (_sendcookie) {

            if(_uuid == null){
                UUID mUUID = UUID.randomUUID();
                _uuid = mUUID.toString();
            }

            //Store UUID and username in hashmap
            p("user = " + _boxuser);
            UserSession us = new UserSession(_boxuser, _uuid, passwordkey, iv, aesencrypt, aessize);
            if(!cluster.isEmpty())
                us.setRemoteCluster(cluster);
            uuidmap.put(_uuid, us);

            // HttpOnly: blocks document.cookie access (XSS session theft).
            // SameSite=Lax: blocks cookie on cross-site top-level POSTs (CSRF).
            // Path=/: cookie is valid across all endpoints.
            // SECURITY (#3074): cookie horizon matched to the 30-day absolute session cap (was 2029).
            String sCookieExpires;
            {
                java.text.SimpleDateFormat _cfmt = new java.text.SimpleDateFormat("EEE, dd-MMM-yyyy HH:mm:ss 'GMT'", java.util.Locale.US);
                _cfmt.setTimeZone(java.util.TimeZone.getTimeZone("GMT"));
                sCookieExpires = _cfmt.format(new java.util.Date(System.currentTimeMillis() + 30L*24*60*60*1000));
            }
            String sCookieString = "Set-Cookie: uuid=" + _uuid + "; Path=/; Expires=" + sCookieExpires + "; HttpOnly; SameSite=Lax";
            p("Authenticated. Sending cookie. '" + sCookieString + "'");
            ps.print(sCookieString);
            ps.write(EOL);
        }

        if (fixName(targ.getName())) {

            String sFileName = targ.getName();

            ps.print("Content-Disposition: filename=" + sFileName);
            ps.write(EOL);
        }

        if (_vaultmode) {

            p("VAULT MODE");

            p("sPathDec: " + sPathDec);
            byte[] s2 = Base64.decode(sPathDec.toCharArray());
            String sPathDec2 = new String(s2);
            p("sPathDec2: " + sPathDec2);
            String sPathDec3 = sPathDec2.substring(0, sPathDec2.length()-1);
            p("sPathDec3: " + sPathDec3);

            String sFileName = "";
            String delimiters4 = "/";
            StringTokenizer st4 = new StringTokenizer(sPathDec3,delimiters4, true);
            while (st4.hasMoreTokens()) {
                String w = st4.nextToken();
                if (w.length() > 1) {
                    sFileName = w;
                }
            }

            p("VAULT MODE filename:" + sFileName);

            if (sFileName.contains(".zip")) {
                //zip files can't be handled by the browser natively so change the name of the file.
                ps.print("Content-Disposition: attachment; filename=" + sFileName);
                ps.write(EOL);
            }

        }

        if (bRedirectBulker) {
            ps.print("Refresh: 0; url=" + sRedirectBulkerURL);
            ps.write(EOL);
        }
        if (ret) {
            if (!targ.isDirectory()) {
                // Comment out Last-Modified header to avoid HTTP parser issues
                // ps.print("Last-Modified: " + (new Date(targ.lastModified())));
                // ps.write(EOL);
                String name2 = targ.getName().toLowerCase();
                String name = name2;
                if (name2.endsWith(".tmp") && name2.contains("_")) {
                    name = name2.substring(0,name2.lastIndexOf("_"));
                }
                String ct = null;
                p("NAME: '" + name + "'");
                p("GETFILEXT = '" + _sGetFileExt + "'");
                if (name.equals("getfile.fn")) {


                    String sFileName = "";
                    if (!cluster.isEmpty()) {
                        p("REMOTE Filename:" + _sFileName);
                        sFileName = _sFileName;
                    } else {
                        sFileName = wf.get_row_attribute(keyspace, "Standard1", sMD5, "name", dbmode);
                        p("LOCAL Filename:" + sFileName);
                    }

                    if (_sGetFileExt.length() == 0 && sFileName != null && sFileName.contains(".")) {
                        _sGetFileExt = sFileName.substring(sFileName.lastIndexOf("."));
                        p("Fixed ext = " + _sGetFileExt);
                    }
                    ct = (String) map.get(_sGetFileExt.toLowerCase());

                    if (sFileName != null && sFileName.length() > 0) {
                        p("Content Disposition for Getfile:  filename='" + sFileName + "'");
                        ps.print("Content-Disposition: filename=" + sFileName);
                        ps.write(EOL);
                    }

                } else {
                    if (name.equals("getts.fn")) {
                        ct = "video/MP2T";
                    } else {
                        int ind = name.lastIndexOf('.');
                        if (ind > 0) {
                            ct = (String) map.get(name.substring(ind));
                        }
                    }
                }
                if (ct == null) {
                    ct = "unknown/unknown";
                }
                p("**** CONTENT TYPE: '" + ct + "'");

                ps.print("Content-type: " + ct);
                ps.write(EOL);
                ps.print("Content-length: "+targ.length());
                ps.write(EOL);
                if (!bFull) {
                    ps.print("Content-Range: bytes "+ sFileRange + "/" + targ.length());
                    ps.write(EOL);
                }

            } else {
                ps.print("Content-type: text/html");
                ps.write(EOL);
            }

            p("******************************");
            p("FIXING the access-control");
            p("******************************");
            // Allow localhost for React dev server
            ps.print("Access-Control-Allow-Origin: http://localhost:5173");
            ps.write(EOL);
            ps.print("Access-Control-Allow-Methods: POST, GET, PUT, OPTIONS, DELETE");
            ps.write(EOL);
            ps.print("Access-Control-Allow-Headers: Cache-Control, X-Requested-With, Content-Type");
            ps.write(EOL);
            ps.print("Access-Control-Allow-Credentials: true");
            ps.write(EOL);
            ps.print("Access-Control-Expose-Headers: X-Chunk-MD5, Content-Disposition");
            ps.write(EOL);
            ps.print("X-Content-Type-Options: nosniff");
            ps.write(EOL);
            // SAMEORIGIN (not DENY) — the uiv5 PDF viewer embeds getfile.fn
            // responses in an iframe for in-browser preview. DENY blocks the
            // same-origin frame. SAMEORIGIN still prevents cross-origin
            // framing (clickjacking) which is the actual threat.
            ps.print("X-Frame-Options: SAMEORIGIN");
            ps.write(EOL);

        } else {
            //404 case
            //p("404 case");
            ps.print("Content-type: text/html");
            ps.write(EOL);
            String sNotFound = "Not Found\n\n" + "The requested resource was not found\n";
            ps.print("Content-length: " + sNotFound.length());
            ps.write(EOL);
        }
        return ret;
    }


    void send404(File targ, PrintStream ps) throws IOException {
        //ps.write(EOL);
        ps.write(EOL);
        String sNotFound = "Not Found\n\n" + "The requested resource was not found\n";
        ps.println(sNotFound);
    }

    void send404_1(File targ, PrintStream ps) throws IOException {
        //ps.write(EOL);
        //ps.write(EOL);
        p("sending 404");
        String sNotFound = "Not Found\n\n" + "The requested resource was not found\n";
        ps.println(sNotFound);
        ps.write(EOL);
    }

    String processPost(PrintStream ps, int nread) throws IOException {
        p("Processing Post");
        p("Size of buffer: " + nread);
        // p(buf.toString());

        int start = 0;
        int end = 0;
        int i = 0;

        Boolean foundBody = false;
        Boolean foundBridge = false;
        byte buf2[] = new byte[0];

        String sFileName = "noname.txt";
        String sQueryString = "";

        while (!foundBody) {
            if ((buf[i] == (byte)'\r') || (buf[i+1] == (byte)'\n')) {
                end = i+2;
                //p("Start = '" + start + "' End:" + end);

                buf2 = new byte[end-start];
                System.arraycopy(buf, start, buf2, 0, end-start);
                //buf2[end-start] = 0;
                String sString = new String(buf2);
                p("&&&&&&&& String = '" + sString + "' len:" + sString.length());
                if (sString.contains("POST /clusters")) foundBridge = true;
                if (sString.contains("HTTP/1.1")) {
                    int nPos1 = sString.indexOf("POST");
                    int nPos2 = sString.indexOf("HTTP/1.1");
                    sFileName = sString.substring(nPos1+5, nPos2);
                }
                if (sString.equals("\r\n")) {
                    foundBody = true;
                } else {
                    start = end;
                    i = end;
                }
            } else {
                i++;
            }
        }
        //end+=2;

        p("**********-------> .    Start = '" + start + "' End:" + end  + " i = " + i);

        i = end;

        foundBody = false;
        while (!foundBody && !foundBridge && i < buf.length - 1) {
            if ((buf[i] == (byte)'\r') || (buf[i+1] == (byte)'\n')) {
                end = i+2;
                //p("Start = '" + start + "' End:" + end);

                buf2 = new byte[end-start];
                System.arraycopy(buf, start, buf2, 0, end-start);
                //buf2[end-start] = 0;
                String sString = new String(buf2);
                p("&&&&&&&& String = '" + sString + "' len:" + sString.length());

                if (sString.contains("HTTP/1.1")) {
                    int nPos1 = sString.indexOf("POST");
                    int nPos2 = sString.indexOf("HTTP/1.1");
                    sFileName = sString.substring(nPos1+5, nPos2);
                }
                if (sString.equals("\r\n")) {
                    foundBody = true;
                } else {
                    start = end;
                    i = end;
                }
            } else {
                i++;
            }
        }

        p("**********-------> .    Start = '" + start + "' End:" + end);

        p("sFilename POST (raw) = '" +  sFileName + "'");

        // Security: Sanitize the filename to prevent path traversal attacks
        String w2 = URLDecoder.decode(sFileName, "UTF-8").trim();
        String safeFilename = sanitizeFilename(w2);
        p("sFilename POST (sanitized) = '" + safeFilename + "'");

        String sFileNew = "";
        File targetDir = null;

        if (!sFileName.contains("rpc.php")) {
            if (safeFilename.endsWith(".c")) {
                // Config files go to scrubber/config
                targetDir = new File(appendage + "../scrubber/config");
                sFileNew = targetDir.getPath() + File.separator + safeFilename;
            } else if (safeFilename.endsWith(".p")) {
                // .p files go to incoming
                targetDir = incoming;
                sFileNew = incoming.getPath() + File.separator + safeFilename;
            } else {
                // Other files go to incoming with upload. prefix and .b suffix
                targetDir = incoming;
                sFileNew = incoming.getPath() + File.separator + "upload." + safeFilename + ".b";
            }
        } else {
            sFileNew = appendage + "../rtserver/payload.txt";
            targetDir = new File(appendage + "../rtserver");
        }

        p("sFileNew = '" +  sFileNew + "'");

        if (foundBridge) {
            sFileNew = appendage + "../rtserver/bridge.clusterdummyfile";
            targetDir = new File(appendage + "../rtserver");
        }

        // Security: Validate the final path is within the allowed directory
        File destFile = new File(sFileNew);
        if (targetDir != null && !isPathSafe(targetDir, destFile)) {
            System.err.println("SECURITY: Path traversal attempt blocked in POST for: " + sFileName);
            pw("SECURITY ERROR: Invalid filename rejected - " + sFileName);
            return "";
        }

        sFileName = sFileName.trim();
        if(sFileName.endsWith(".p")){
             if(!connectToNetty(buf)){

                 FileOutputStream outFile = new FileOutputStream(sFileNew + "r");
                 outFile.write(buf, end, nread - end);
                 outFile.close();

                 boolean success = BinaryExtractorUtil.extractBinarySection(
                         sFileNew + "r",
                         sFileNew
                 );
                 new File(sFileNew + "r").delete();

                 if (success) {
                     p("✓ Binary extraction successful!");
                 } else {
                     pw("✗ WARNING: Binary extraction failed");
                 }

             }

        }else {
            FileOutputStream outFile = new FileOutputStream(sFileNew);
            outFile.write(buf, end, nread - end);
            outFile.close();
        }
        buf2 = new byte[BUF_SIZE< nread-end?BUF_SIZE: nread-end];
        System.arraycopy(buf, end, buf2, 0, BUF_SIZE< nread-end?BUF_SIZE: nread-end);
        String sString2 = new String(buf2);
        //p("sString2 = '" + sString2 + "'");
        if (sString2.contains("queryString")) {
            int nPos = sString2.indexOf("queryString");
            sQueryString = sString2.substring(nPos + 12, sString2.length());
            p("sQueryString = '" + sQueryString + "'");
        }

        return sQueryString;
    }

    private boolean connectToNetty(byte[] buf) {
        String host ="localhost" ;
        int port = nettyport_post; //8087;

        try (
                Socket socket = new Socket(host, port);
                BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()))) {
                socket.getOutputStream().write(buf);
                String response = in.readLine();
                p("- HTTP/POST to Netty -- Server response: " + response);
                socket.close();
                in.close();

            return response.contains("HTTP/1.1 200 OK");
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }
    }

    boolean isUUIDValid(String sUUID) {
        //p("Checking UUID: " + sUUID);
        return sessionIfValid(sUUID) != null;   // SECURITY (#3074): expiry rules live in sessionIfValid
    }
    void sendFilePost(File targ, PrintStream ps) throws IOException {
        InputStream is = null;
        ps.write(EOL);
        if (targ.isDirectory()) {
            listDirectory(targ, ps);
            return;
        } else {
            p("sending: " + targ.getAbsolutePath());
            is = new FileInputStream(targ.getAbsolutePath());
        }

        try {
            int n;
            while ((n = is.read(buf)) > 0) {
                ps.write(buf, 0, n);
            }
        } finally {
            is.close();
        }
    }

    void sendFile(File targ, PrintStream ps) throws IOException {
        ps.write(EOL);
        ps.flush();
        if (targ.isDirectory()) {
            listDirectory(targ, ps);
            return;
        }

        // Use FileChannel.transferTo — kernel-level zero-copy from disk to
        // socket (sendfile(2) on Linux/macOS). Avoids userspace copies and
        // the 1MB `buf` shuffle; under concurrent load this scales much better.
        // Fallback to the buffered read/write loop if transferTo can't be used
        // (e.g., file isn't a regular file or the socket isn't a Channel).
        java.io.FileInputStream fis = null;
        try {
            fis = new java.io.FileInputStream(targ.getAbsolutePath());
            java.nio.channels.FileChannel src = fis.getChannel();
            java.nio.channels.WritableByteChannel dst = java.nio.channels.Channels.newChannel(ps);
            long size = src.size();
            long position = 0;
            while (position < size) {
                long transferred = src.transferTo(position, size - position, dst);
                if (transferred <= 0) break;
                position += transferred;
            }
            ps.flush();
        } catch (Exception e) {
            log("   *** WARNING *** Exception during sendfile: " + e.getMessage(), 0);
        } finally {
            if (fis != null) fis.close();
        }
    }

    void sendFilePartial(File targ, PrintStream ps, int nStart, int nEnd) throws IOException {
        InputStream is = null;
        ps.write(EOL);
        if (targ.isDirectory()) {
            listDirectory(targ, ps);
            return;
        } else {
            p("requested: " + targ.getAbsolutePath());
            is = new FileInputStream(targ.getAbsolutePath());
        }

        try {
            byte[] data;
            int nLen = nEnd - nStart + 1;

            data = new byte[nLen];

            int offset = nStart;
            int numRead = 0;

            while (offset < data.length && (numRead = is.read(data, offset, data.length-offset)) >= 0) {
                offset += numRead;
            }

            p("   done reading  offset: " + offset);
            p("   done reading  numRead: " + numRead);
            p("   done reading  nLen: " + nLen);

            ps.write(data);
            //ps.close();

            p("   done with write: " + data.length);
        } catch (Exception e) {
            pw("   *** WARNING *** Exception during partial sendfile: " + e.getMessage());

        } finally {
            is.close();
        }
    }

    /* mapping of file extensions to content-types */
    static java.util.Hashtable map = new java.util.Hashtable();

    static {
        fillMap();
    }
    static void setSuffix(String k, String v) {
        map.put(k, v);
    }

    static void fillMap() {
        setSuffix("", "content/unknown");
        setSuffix(".uu", "application/octet-stream");
        setSuffix(".exe", "application/octet-stream");
        setSuffix(".ps", "application/postscript");
        setSuffix(".zip", "application/zip");
        setSuffix(".sh", "application/x-shar");
        setSuffix(".tar", "application/x-tar");
        setSuffix(".snd", "audio/basic");
        setSuffix(".au", "audio/basic");
        setSuffix(".wav", "audio/x-wav");
        setSuffix(".gif", "image/gif");
        setSuffix(".jpg", "image/jpeg");
        setSuffix(".jpeg", "image/jpeg");
        setSuffix(".png", "image/png");
        setSuffix(".htm", "text/html");
        setSuffix(".js", "text/javascript");
        setSuffix(".html", "text/html");
        setSuffix(".text", "text/plain");
        setSuffix(".c", "text/plain");
        setSuffix(".cc", "text/plain");
        setSuffix(".c++", "text/plain");
        setSuffix(".h", "text/plain");
        setSuffix(".pl", "text/plain");
        setSuffix(".txt", "text/plain");
        setSuffix(".java", "text/plain");
        setSuffix(".mp3", "audio/mpeg");
        setSuffix(".m4a", "audio/mpeg");
        setSuffix(".php", "text/html");
        setSuffix(".ogv", "video/ogg");
        setSuffix(".mp4", "video/mp4");
        setSuffix(".mov", "video/quicktime");
        setSuffix(".webm", "video/webm");
        setSuffix(".m3u8", "application/x-mpegURL");
        setSuffix(".ts", "video/MP2T");
        setSuffix(".css", "text/css");
        setSuffix(".doc", "application/msword");
        setSuffix(".xls", "application/vnd.ms-excel");
        setSuffix(".ppt", "application/vnd.ms-powerpoint");
        setSuffix(".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        setSuffix(".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        setSuffix(".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
        setSuffix(".pdf", "application/pdf");

    }

    void listDirectory(File dir, PrintStream ps) throws IOException {
        ps.println("<TITLE>Directory listing</TITLE><P>\n");
        ps.println("<A HREF=\"..\">Parent Directory</A><BR>\n");
        String[] list = dir.list();
        for (int i = 0; list != null && i < list.length; i++) {
            File f = new File(dir, list[i]);
            if (f.isDirectory()) {
                ps.println("<A HREF=\""+list[i]+"/\">"+list[i]+"/</A><BR>");
            } else {
                ps.println("<A HREF=\""+list[i]+"\">"+list[i]+"</A><BR");
            }
        }
        ps.println("<P><HR><BR><I>" + (new Date()) + "</I>");
    }

    static void get_vault_file(int _localport, String filename) throws Exception {

        Socket skt = null;
        ServerSocket serverSocket = null;

        try {
            p("Listening on port:" + _localport);

            InetAddress localaddr = getLocalAddress();
            p("Local address:" + localaddr.toString());

            boolean bTry = true;

            int nRetry = 0;
            while (bTry && nRetry < 5) {
                try {
                    serverSocket = new ServerSocket(_localport);
                    bTry = false;
                } catch (Exception e) {
                    e.printStackTrace();
                    p("Address in Use. Retry #" + nRetry);
                    Thread.sleep(3000);
                    nRetry++;
                }
            }
            //DatagramSocket serverSocket = new DatagramSocket(_localport);

            if (serverSocket != null) {
                p("serverSocket.getAddress = " + serverSocket.getInetAddress());
                //p("serverSocket.getLocalAddress = " + serverSocket.getLocalAddress());

                byte[] receiveData = new byte[1024*1024];
                byte[] sendData = new byte[1024*1024];

                p("Waiting for client...");
                skt = serverSocket.accept();
                //DatagramPacket receivePacket = new DatagramPacket(receiveData, receiveData.length);

                p("Client call accepted.");
                p("Enter request> ");

                //BufferedReader inFromUser =  new BufferedReader(new InputStreamReader(System.in));
                //String sentence = inFromUser.readLine();
                String sentence = filename;
                sendData = sentence.getBytes();

                skt.getOutputStream().write(sendData);

                //String sentence = new String( receivePacket.getData());
                //skt.getInputStream().read(receiveData);
                //sentence = new String(receiveData);

                File f = new File("vault/" + sentence);
                storeFile(f, skt.getInputStream());

                p("RECEIVED '" + sentence + "' stored at: " + f.getAbsolutePath());
                receiveData = null;
                sendData = null;
                //DatagramPacket sendPacket = new DatagramPacket(sendData, sendData.length, IPAddress, port);
                //serverSocket.send(sendPacket);
            }

        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            if (skt != null) {
                skt.close();
                p("SOCKET SKT CLOSED.");
            }
            if (serverSocket != null) {
                serverSocket.close();
                p("SOCKET SERVER CLOSED.");
            }
        }

    }

    static void storeFile(File targ, InputStream is) throws IOException {

        byte[] buf;
        final int BUF_SIZE = 8 * 1024 * 1024;


        buf = new byte[BUF_SIZE];

        OutputStream os = null;
        p("storeFile(): '" + targ.getAbsolutePath() + "'");
        os = new FileOutputStream(targ.getAbsolutePath());

        try {
            int n;

            while ((n = is.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
            os.close();
            is.close();
            buf = null;

        } catch (Exception e) {
            pw("   *** WARNING *** Exception during sendfile: " + e.getMessage());
        } finally {
            is.close();
        }
    }

    public String write_config(String sRequest) {

        String res = "";

        try {

            String delimiters = "?&";
            StringTokenizer st = new StringTokenizer(sRequest, delimiters, true);
            String w = "";

            w = st.nextToken();
            w = st.nextToken();
            String sFile = st.nextToken();

            res += "config is '" + sFile + "'" + "<br>";
            w = st.nextToken();
            String sInstance = st.nextToken();

            res += "instance is '" + sInstance + "'" + "<br>";

            String sPathScrub = "";
            String sPathRT = "";

            if (sInstance.equals("inst=1")) {
                sPathScrub = "../";
                sPathRT = "./";
            }
            if (sInstance.equals("inst=2")) {
                sPathScrub = "../../client2/";
                sPathRT = "../../client2/rtserver/";
            }
            if (sInstance.equals("inst=3")) {
                sPathScrub = "../../client3/";
                sPathRT = "../../client3/rtserver/";
            }
            if (sInstance.equals("inst=4")) {
                sPathScrub = "../../client4/";
                sPathRT = "../../client4/rtserver/";
            }
            if (sInstance.equals("inst=5")) {
                sPathScrub = "../../projects/";
                sPathRT = "../../projects/rtserver/";
            }


            String sFileName = "";

            if (sFile.contains("rtbackup")) {
                sFileName = sPathScrub + "scrubber/config/www-rtbackup.properties";
            }

            if (sFile.contains("rtserver")) {
                sFileName = sPathRT + "config/www-server.properties";
            }

            if (sFile.contains("mailer")) {
                sFileName = sPathRT + "config/www-mailer.properties";
            }

            res += "save config save for '" + sFileName + "'" + "<br>";

            FileWriter outFile = new FileWriter(sFileName, false);
            String eol = System.getProperty("line.separator");

            while (st.hasMoreTokens()) {
                w = st.nextToken();
                if (w.length() > 1) {
                    String w2 = URLDecoder.decode(w, "UTF-8");
                    res += w2 + "<br>";
                    outFile.write(w2 + eol);
                }
            }

            outFile.close();

        } catch (Exception e) {
            e.printStackTrace();
            res += "ERROR";
            pe("Exception writeconfig()");
        }
        return res;

    }

    public String read_config(String sFileName, String sConfig, String sInstance) {

        try {
            Properties props = new Properties();

            props.clear();
            String res = "";


            p("Reading config: " + sFileName);
            File f = new File(sFileName);
            if (f.exists()) {

                InputStream is =new BufferedInputStream(new
                        FileInputStream(f));
                props.load(is);
                is.close();

                res += "<form action=" + "\"setconfig.htm" + "\"" + " method=get>";
                res += "<input type=hidden name=config value=" + sConfig + ">";
                res += "<input type=hidden name=inst value=" + sInstance + ">";

                res += "<table>";
                for(String key : props.stringPropertyNames()) {
                    String value = props.getProperty(key);
                    res += "<tr>" +
                            "<td>" + key + "</td>" +
                            "<td>" + "<input type=text name=" + key + " value=" + value + ">" + "</td>" +
                            "</tr>";
                }

                res += "</table><br>";
                res += "<INPUT TYPE=submit value=Save>";

                res += "</form>";
                props.clear();

            }

            return res;

        } catch (Exception e) {
            return "getconfig(" + sFileName + "+ = ERROR<br>";
        }


    }

    public int load_setup_props() {

        try {
            Properties props = new Properties();

            File f = new File
                    ("../rtserver/config/" + "www-setup.properties");
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new
                        FileInputStream(f));
                props.load(is);
                is.close();
                return 1;
            } else {
                return 0;
            }

        } catch (Exception e) {
            return -1;
        }

    }

    public static InetAddress getLocalAddress() throws SocketException {
        InetAddress addr_res = null;

        Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
        while (ifaces.hasMoreElements()) {
            NetworkInterface iface = ifaces.nextElement();
            Enumeration<InetAddress> addresses = iface.getInetAddresses();
            while (addresses.hasMoreElements()) {
                InetAddress addr = addresses.nextElement();

                p ("addr.getHostAddress() = " + addr.getHostAddress());
                p ("addr.getHostName() = " + addr.getHostName());
                p ("addr.isAnyLocalAddress() = " + addr.isAnyLocalAddress());
                p ("addr.isLinkLocalAddress() = " + addr.isLinkLocalAddress());
                p ("addr.isLoopbackAddress() = " + addr.isLoopbackAddress());
                p ("addr.isMulticastAddress() = " + addr.isMulticastAddress());
                p ("addr.isSiteLocalAddress() = " + addr.isSiteLocalAddress());

                if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                    addr_res = addr;
                }
            }
        }
        if (addr_res != null) {
            return addr_res;
        } else {
            return null;
        }
    }

    int StoreFileExtensions(String _fname) {


        try {

            FileInputStream fileExtensions = new FileInputStream(appendage + "../scrubber/config/FileExtensions_All.txt");

            String sFileName = appendage + "../scrubber/config/FileExtensions.txt";

            FileWriter fw = new FileWriter(sFileName, false);
            BufferedWriter out = new BufferedWriter(fw);

            Scanner objScanner = new Scanner(fileExtensions);

            while (objScanner.hasNext()) {

                String line = objScanner.nextLine();

                String delimiters = ",";
                StringTokenizer st = new StringTokenizer(line.trim(), delimiters, true);

                String key = st.nextToken();

                if (!key.equals("@")) {
                    String key2 = key.substring(1,key.length());

                    p("key = " + key2);
                    if (_fname.contains("scan_" + key2)) {
                        p("yes!!!");

                        String sLine = line + System.getProperty("line.separator");
                        out.write(sLine);
                    }
                }
            }

            out.close();


            return 0;
        } catch (Exception e) {
            return -1;
        }

    }



    String GetFileExtensions() {

        try {
            FileInputStream fileExtensions = new FileInputStream(appendage + "../scrubber/config/FileExtensions_All.txt");
            Scanner objScanner = new Scanner(fileExtensions);

            File f = new File (appendage + "../scrubber/config/FileExtensions.txt");
            String sBuffer = loadFileStr(f);

            String str = "";

            int i=0;
            str += "<tr>\n";
            while (objScanner.hasNext()) {
                String line = objScanner.nextLine();


                String delimiters = ",";
                StringTokenizer st = new StringTokenizer(line.trim(), delimiters, true);


                String key = st.nextToken();
                String keyND = key.substring(1, key.length());
                st.nextToken();
                String value = st.nextToken();
                st.nextToken();

                if (key.equals("@")) {
                    str += "</tr>\n";
                    str += "<tr><td><b>" + value + "</b></td></tr>\n";
                    str += "<tr>\n";
                    i = 0;
                } else {

                    String sChecked = "";
                    if (sBuffer.contains(key + ",")) {
                        sChecked = "checked";
                    }
                    str += "<td><label class=\"checkbox\"><input name=\"scan_" + keyND + "\" type=\"checkbox\" " + sChecked + ">" + key + " (" + value + ")</label></td>\n";
                    i++;
                    if (i % 3 == 0) {
                        i = 0;
                        str += "</tr>\n";
                        str += "<tr>\n";
                    }
                }

            }
            str += "</tr>";

            return str;

        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }
    }

    String GetSyncDirectories() {
        try {
            Properties props = new Properties();

            File f = new File(appendage + "../scrubber/config/www-rtbackup.properties");
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();

                String newChar = "";
                String r = "";

                r = props.getProperty("syncpath");
                if (r != null ) {
                    p("syncpath value = " + r);

                    newChar += "<tr><input name=\"sncpath\" type=\"text\" value=\"" + r + "\"></tr><br>";
                }
                return newChar;
            } else {
                p("Config file not found.");
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }

    }

    String GetSyncDirectories(String _node) {
        try {

            Properties props = new Properties();

            File f = new File(appendage + "../scrubber/config/www-rtbackup" + _node + ".properties");
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();
                if (_node.equals("")) {
                    _node = "1";
                }

                String newChar = "var mapSync"+_node+"=new Array();";
                String r = "";

                r = props.getProperty("syncpath");
                if (r != null && r.trim().length()>0 ) {
                    p("syncpath value = " + r);

                    if (_node.equals("")) {
                        _node = "1";
                    }
                    newChar += " mapSync"+_node+".push('"+r+"');";
                }

                return newChar;
            } else {
                p("Config file not found.");
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }

    }

    String GetBackupDirectories(String _node) {
        try {

            Properties props = new Properties();

            File f = new File(appendage + "../scrubber/config/www-rtbackup" + _node + ".properties");
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();

                if (_node.equals("")) {
                    _node = "1";
                }
                String newChar = "var mapBackup"+_node+"=new Array();";
                String r = "";

                r = props.getProperty("backuppath");
                if (r != null && r.trim().length()>0) {
                    p("backuppath value = " + r);

                    newChar += " mapBackup"+_node+".push('"+r+"');";
                }
                return newChar;
            } else {
                p("Config file not found.");
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }

    }
//                                POP3 Server (incoming) <input type="text" name="pop3host">
//                                Port <input type="text" name="pop3port" maxlength="5" size="5"><br>
//                                SMTP Server (outgoing) <input type="text" name="smtphost">
//                                Port <input type="text" name="smtpport"><br>
//                                Username: <input type="text" name="pop3user"><br>
//                                Password: <input type="password" name="pop3pw">
//                                Confirm Password: <input type="password" name="pop3pw2">

    String GetEmailInfo(String sBuffer) {
        try {

            Properties props = new Properties();

            String res = "";
            String r = "";

            File f = new File("config/www-mailer.properties");
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();


                r = props.getProperty("pop3user");
                if (r != null ) {
                    p("pop3user value = " + r);
                    res += "<tr>Username: <input name=\"pop3user\" type=\"text\" value=\"" + r + "\"></tr>";
                }

                r = props.getProperty("pop3pw");
                String passdiv = "<br>Password: <input id=\"pw1\" name=\"pop3pass\" type=\"password\" value=\"" + r + "\">";

                passdiv += "&nbsp;<a id=\"linktodispw\" href=\"javascript:toggleDisplayPassword();\">Display</a>";

                if (r != null && !r.isEmpty()) {
                    res += "&nbsp;<a id=\"linktoshowpw\" href=\"javascript:showPassword();\">Change password</a>";
                    res += "<div id=\"passdiv\" style=\"display:none\">";
                    passdiv += "&nbsp;&nbsp;&nbsp;<a id=\"linktohidepw\"  href=\"javascript:hidePassword();\">Cancel</a>";

                }else{
                    res += "<div id=\"passdiv\">";
                }
                res += passdiv;
                res += "</div>";


                res += "<br><a id=\"linktoshowadvanced\"  href=\"javascript:toggleAdvancedsettings();\">Show advanced settings</a>";

                res += "<div id=\"advancedsettings\" style=\"display:none\">";

                r = props.getProperty("pop3host");
                if (r != null ) {
                    p("pop3host value = " + r);
                    res += "POP3 Server (incoming)<input name=\"pop3host\" type=\"text\" value=\"" + r + "\">";
                }

                r = props.getProperty("pop3port");
                if (r != null ) {
                    p("pop3port value = " + r);
                    res += " Port: <input name=\"pop3prt\" class=\"span2\" type=\"text\" size=\"3\" value=\"" + r + "\"><br>";
                }


                r = props.getProperty("smtphost");
                if (r != null ) {
                    p("smtmphost value = " + r);
                    res += "SMTP Server (outgoing)<input name=\"smtphost\" type=\"text\" value=\"" + r + "\">";
                }

                r = props.getProperty("smtpport");
                if (r != null ) {
                    p("smtpport value = " + r);
                    res += " Port: <input name=\"smtpprt\" class=\"span2\" type=\"text\" size=\"5\" value=\"" + r + "\"><br>";
                }

                res += "</div>"; //advancedsetting
                sBuffer = sBuffer.replace("***REP***", res);

                r = props.getProperty("allowmail");
                if (r != null ) {
                    p("allowmail value = " + r);
                    if(r.equals("on")){
                        sBuffer = sBuffer.replace("***REPA***", "checked");
                    }
                }


                r = props.getProperty("sendmail");
                if (r != null ) {
                    p("sendmail value = " + r);
                    if(r.equals("on")){
                        sBuffer = sBuffer.replace("***REPB***", "checked");
                    }
                }


                r = props.getProperty("scanmail");
                if (r != null ) {
                    p("scanmail value = " + r);
                    if(r.equals("on")){
                        sBuffer = sBuffer.replace("***REPC***", "checked");
                    }
                }

                r = props.getProperty("notifymail");
                if (r != null ) {
                    p("notifymail value = " + r);
                    if(r.equals("on")){
                        sBuffer = sBuffer.replace("***REPD***", "checked");
                    }
                }

            }
            return sBuffer;

        }   catch (Exception e) {
            return "";
        }
    }

    String GetEmailDomainsInfo(String sBuffer) {
        try {

            Properties props = new Properties();

            String res = "";
            String r = "";

            File dir = new File("../mailer/config/domains");
            File[] domainFiles = dir.listFiles();
            for (int i = 0; i < domainFiles.length; i++) {
                File f = domainFiles[i];
                if(i != 0){
                    res += " else ";
                }

                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();



                r = props.getProperty("domains");
                if (r != null ) {
                    res += "if(";
                    String[] domainsArr = r.split(",");
                    for (int j = 0; j < domainsArr.length; j++) {
                        if (j != 0) {
                            res += "||";
                        }
                        res += "$(this).val().indexOf('"+ domainsArr[j] + "') != -1";
                    }
                    res += ")";
                }

                res += "{";

                r = props.getProperty("pop3host");
                if (r != null ) {
                    res += " $('input[name=pop3host]').val('"+ r +"');";
                }

                r = props.getProperty("pop3port");
                if (r != null ) {
                    res += " $('input[name=pop3prt]').val('"+ r +"');";
                }
                r = props.getProperty("smtphost");
                if (r != null ) {
                    res += " $('input[name=smtphost]').val('"+ r +"');";
                }

                r = props.getProperty("smtpport");
                if (r != null ) {
                    res += " $('input[name=smtpprt]').val('"+ r +"');";
                }
                res += "}";


            }

            sBuffer = sBuffer.replace("***REPED***", res);

            return sBuffer;

        }   catch (Exception e) {
            return "";
        }
    }

    String GetBlackList(String sNode) {
        try {
            File f = new File(appendage + "../scrubber/config/blacklist" + sNode + ".txt");
            if (!f.exists()){
                BufferedWriter writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/blacklist" + sNode + ".txt"));
                writer.newLine();
                writer.close();
            }

            if (f.exists()) {
                BufferedReader is =new BufferedReader(new FileReader( f));

                if (sNode.equals("")) {
                    sNode = "1";
                }
                String newChar = "var mapBL"+sNode+"=new Array(); ";

                String s = is.readLine();
                while(s!=null){
                    if(s.trim().length()>0){
                        // newChar += "<tr><input name=\"scandir" + sNode + ".1" + "\" type=\"text\" value=\"" + r + "\"></tr><br>";
                        newChar+="mapBL"+sNode+".push('"+URLEncoder.encode(s,"UTF-8").replaceAll("\\+", "%20")+"');";
                    }
                    s=is.readLine();
                }
                is.close();

                return newChar;
            } else {
                p("Config file not found.");
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }
    }

    int AddInbox(String sNode) {
        try {

            Properties props = new Properties();

            String sScanFile = GetConfig("scandir", appendage + "../scrubber/config/www-rtbackup" + sNode + ".properties");
            if (sScanFile.length() > 0) {
                File f = new File(sScanFile);
                if (f.exists()) {
                    InputStream is =new BufferedInputStream(new FileInputStream(f));
                    props.clear();
                    props.load(is);

                    String r = props.getProperty("scandir");
                    if (r != null){
                        String s = "../rtserver/inbox/";
                        File f2 = new File(s);
                        f2.mkdir();
                        String sPathw = f2.getCanonicalPath() + File.separator;
                        String sPath = sPathw;
                        if (!bWindowsServer) {
                            File volumes=new File("/Volumes/");
                            if(volumes.exists()){
                                for(File f3:volumes.listFiles()){
                                    if(f3.isDirectory()){
                                        sPath = f3.getPath() + sPathw;
                                        File f4 = new File(sPath);
                                        if (f4.exists()) {
                                            p ("path: '" + sPath + "' exists");
                                            break;
                                        } else {
                                            p ("path: " + sPath + "' NOT exists");
                                        }
                                    }
                                }
                            }
                        }

                        char c[] = sPath.toCharArray();
                        c[0] = Character.toLowerCase(c[0]);
                        sPath = new String(c);

                        p("**** adding inbox path: " + sPath);
                        String path = URLEncoder.encode(sPath, "UTF-8").replaceAll("\\+", "%20");
                        if (r.trim().length() == 0){
                            r = path;
                        }
                        else {
                            if (!r.trim().equals(path) && !r.contains(";"+path)){
                                r += ";" + path;
                            }
                        }

                    }
                    props.setProperty("scandir", r);
                    OutputStream os =new BufferedOutputStream(new FileOutputStream(f));
                    props.store(os, "os");
                    os.close();
                }
            }
            return 0;
        } catch (Exception e) {
            return -1;
        }
    }

    String GetScanDirectories(String sNode) {

        try {

            Properties props = new Properties();

            File f = new File(appendage + "../scrubber/config/www-rtbackup" + sNode + ".properties");
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();
                if (sNode.equals("")) {
                    sNode = "1";
                }
                String newChar = "var mapScan"+sNode+"=new Array(); ";
                String r = "";

                r = props.getProperty("scandir"); //Path al archivo
                if(r==null || r.trim().length()==0 || !new File(r).exists()|| new File(r).isDirectory()){
                    //Este if es para compatibilidad con los config viejos
                    //Si no existe
                    BufferedWriter writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/scan"+sNode+".txt"));
                    writer.newLine();
                    writer.close();
                    UpdateConfig("scandir", appendage + "../scrubber/config/scan"+sNode+".txt",f.getAbsolutePath());

                    String s = "";
                    if ((r!= null) && (new File(r).isDirectory())) {
                        p("************** ADDING scandir directory");
                        s += URLEncoder.encode(r, "UTF-8").replaceAll("\\+", "%20");
                    } else {
                        p("************** SKIPPING scandir.2");
                    }

                    r = props.getProperty("scandir.2"); //Path al archivo #2
                    if ((r!= null) && (new File(r).isDirectory()))  {
                        p("************** ADDING scandir.2 directory");
                        s += ";" + URLEncoder.encode(r, "UTF-8").replaceAll("\\+", "%20");
                    } else {
                        p("************** SKIPPING scandir.2");
                    }
                    r = props.getProperty("scandir.3"); //Path al archivo #3
                    if ((r!= null) && (new File(r).isDirectory())) {
                        p("************** ADDING scandir.3 directory");
                        s += ";" + URLEncoder.encode(r, "UTF-8").replaceAll("\\+", "%20");
                    } else {
                        p("************** SKIPPING scandir.3");
                    }

                    // substitute para que quede bien grabado
                    String t= s.replaceAll("%2F", "%5C");

                    UpdateConfig("scandir", t,appendage + "../scrubber/config/scan"+sNode+".txt" );
                    for(String x: t.split(";")){
                        // newChar += "<tr><input name=\"scandir" + sNode + ".1" + "\" type=\"text\" value=\"" + r + "\"></tr><br>";
                        newChar+="mapScan"+sNode+".push('"+x+"');";
                    }

                }else
                if (r != null && r.trim().length()>0) {
                    p("scandir value = " + r);

                    File fscan = new File(r);
                    if (fscan.exists()) {
                        InputStream isscan =new BufferedInputStream(new FileInputStream(fscan));
                        props.clear();
                        props.load(isscan);
                        isscan.close();
                        r = props.getProperty("scandir");
                        if (r != null && r.trim().length()>0){
                            for(String s: r.split(";")){
                                // newChar += "<tr><input name=\"scandir" + sNode + ".1" + "\" type=\"text\" value=\"" + r + "\"></tr><br>";
                                newChar+="mapScan"+sNode+".push('"+s+"');";
                            }
                        }
                    }
                }


                return newChar;
            } else {
                p("Config file not found.");
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }


    }

    String loadFileStr(File f) {

        try {
            BufferedReader reader = new BufferedReader(new FileReader(f));
            StringBuilder result = new StringBuilder();

            char[]buf = new char[1024];
            int x = 0;
            while ((x = reader.read(buf)) != -1) {
                result.append(buf,0,x);
            }
            String sBuffer = result.toString();
            p("String length = " + sBuffer.length());

            reader.close();
            return sBuffer;

        } catch (FileNotFoundException e) {
            return "";
        } catch (IOException e) {
            return "";
        }
    }

    // #3075: one place for the AES setting, so getsession.fn (what clients are told), login.fn and the
    // file path agree. An unset value means "true", the default getsession.fn used to WRITE into
    // www-server.properties on an anonymous request; now it's applied in memory instead.
    // setfolderperm.fn body, moved out of handleClient() to keep it under the JVM 64KB method limit (#3740).
    String setFolderPermJson(String sFolder, String sPermissions, String sAuthUUID) throws IOException {
                        String decodedFolder = URLDecoder.decode(sFolder, "UTF-8");
                        p("decoded folder: " + decodedFolder);

                        // Get current user info - only admins can set permissions
                        UserSession us = uuidmap.get(sAuthUUID);
                        String currentUser = null;
                        boolean isAdmin = false;
                        if (us != null) {
                            currentUser = us.getUsername();
                            UserCollection uc = UserCollection.getInstance();
                            User user = uc.getUsersByName(currentUser);
                            if (user != null && user.getRole().equals("admin")) {
                                isAdmin = true;
                            }
                        }
                        p("currentUser: " + currentUser + ", isAdmin: " + isAdmin);

                        String resultMsg;
                        if (!isAdmin) {
                            resultMsg = "{\"success\":false,\"error\":\"Permission denied. Admin role required.\"}";
                            p("setfolderperm.fn: permission denied - not admin");
                        } else if (sPermissions == null || sPermissions.isEmpty()) {
                            resultMsg = "{\"success\":false,\"error\":\"No permissions data provided.\"}";
                            p("setfolderperm.fn: no permissions data");
                        } else {
                            try {
                                // Build the path to .acl.hivebot file
                                String aclFilePath = decodedFolder + File.separator + ".acl.hivebot";
                                File aclFile = new File(aclFilePath);
                                p("ACL file path: " + aclFilePath);

                                // Parse the JSON permissions array
                                // Format: [{"username":"user1","permission":"rw","depth":"*"},...]
                                Properties aclProps = new Properties();

                                // Simple JSON parsing (without external library)
                                String jsonArray = sPermissions.trim();
                                if (jsonArray.startsWith("[") && jsonArray.endsWith("]")) {
                                    jsonArray = jsonArray.substring(1, jsonArray.length() - 1);

                                    // Split by },{ to get individual objects
                                    String[] items = jsonArray.split("\\},\\s*\\{");
                                    for (String item : items) {
                                        // Clean up the item
                                        item = item.replace("{", "").replace("}", "").trim();
                                        if (item.isEmpty()) continue;

                                        // Parse username, permission, and depth from the item
                                        String username = null;
                                        String permission = null;
                                        String depth = "."; // Default to current folder only

                                        String[] parts = item.split(",");
                                        for (String part : parts) {
                                            part = part.trim();
                                            if (part.contains("\"username\"")) {
                                                // Extract value after the colon
                                                int colonPos = part.indexOf(":");
                                                if (colonPos >= 0) {
                                                    username = part.substring(colonPos + 1).trim()
                                                            .replace("\"", "").trim();
                                                }
                                            } else if (part.contains("\"permission\"")) {
                                                int colonPos = part.indexOf(":");
                                                if (colonPos >= 0) {
                                                    permission = part.substring(colonPos + 1).trim()
                                                            .replace("\"", "").trim();
                                                }
                                            } else if (part.contains("\"depth\"")) {
                                                int colonPos = part.indexOf(":");
                                                if (colonPos >= 0) {
                                                    depth = part.substring(colonPos + 1).trim()
                                                            .replace("\"", "").trim();
                                                    // Validate depth value
                                                    if (!".".equals(depth) && !"*".equals(depth)) {
                                                        depth = "."; // Default to current folder only
                                                    }
                                                }
                                            }
                                        }

                                        if (username != null && permission != null) {
                                            // Store as "permission,depth" format (e.g., "rw,*" or "r,.")
                                            String value = permission + "," + depth;
                                            p("Adding permission: " + username + "=" + value);
                                            aclProps.setProperty(username, value);
                                        }
                                    }
                                }

                                // Write the properties file
                                FileOutputStream fos = new FileOutputStream(aclFile);
                                aclProps.store(fos, "Folder permissions - managed by Alterante");
                                fos.close();

                                resultMsg = "{\"success\":true}";
                                p("setfolderperm.fn: saved successfully");
                            } catch (Exception e) {
                                p("setfolderperm.fn error: " + e.getMessage());
                                e.printStackTrace();
                                resultMsg = "{\"success\":false,\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}";
                            }
                        }
        return resultMsg;
    }

    // ---- #3740 security activity log: per-request context ----
    // A Worker serves one request at a time, so these are reset by secBegin() for every request.
    String secIp = "-";
    String secPath = "";
    String secUuid = "";
    boolean secAuthed = false;
    boolean secLogged = false;   // this request already produced an event

    // State-changing admin endpoints -> admin-change event type. Logged at dispatch when an admin calls
    // one (the detail is the request, secrets masked); a non-admin calling one is logged as a refusal.
    static final java.util.Map<String, String> SEC_ADMIN_CHANGE = new java.util.HashMap<>();
    static {
        SEC_ADMIN_CHANGE.put("adduser.fn", "user_added");
        SEC_ADMIN_CHANGE.put("deluser.fn", "user_removed");
        SEC_ADMIN_CHANGE.put("setuserpassword.fn", "user_password_changed");
        SEC_ADMIN_CHANGE.put("setuseremail.fn", "user_email_changed");
        SEC_ADMIN_CHANGE.put("setadminpassword.fn", "admin_password_changed");
        SEC_ADMIN_CHANGE.put("setfolderperm.fn", "acl_changed");
        SEC_ADMIN_CHANGE.put("doshare.fn", "share_changed");
        SEC_ADMIN_CHANGE.put("doshare_webapp.fn", "share_changed");
        SEC_ADMIN_CHANGE.put("removeshare.fn", "share_changed");
        SEC_ADMIN_CHANGE.put("setfolder-json.fn", "scan_folders_changed");
        SEC_ADMIN_CHANGE.put("setfiletypes-json.fn", "file_types_changed");
        SEC_ADMIN_CHANGE.put("serverupdateproperty.fn", "config_changed");
        SEC_ADMIN_CHANGE.put("shutdown.fn", "server_shutdown");
    }
    // Admin endpoints that also require X-Alt-Request: without it the handler refuses, so the request is
    // logged as a refusal, not as a change. (The #3742 setters log their own outcome in secEndpoint.)
    static final java.util.Set<String> SEC_NEEDS_ALT = new java.util.HashSet<>(java.util.Arrays.asList(
        "setfiletypes-json.fn", "serverupdateproperty.fn"));

    // #3742: Admin > Activity endpoints. All admin-only (checked in the dispatch condition); the three
    // state-changing ones are also CSRF_PROTECTED and need X-Alt-Request, like setfiletypes-json.fn.
    static final java.util.Set<String> SEC_ENDPOINTS = new java.util.HashSet<>(java.util.Arrays.asList(
        "getsecurityactivity-json.fn", "getsecuritysettings-json.fn", "setsecuritysettings-json.fn",
        "blockip.fn", "unblockip.fn"));

    // Query parameters of this request, URL-decoded (the handlers' shared parser doesn't know these names).
    java.util.Map<String, String> secQuery() {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        int q = secPath.indexOf('?');
        if (q < 0) return m;
        for (String kv : secPath.substring(q + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e <= 0) continue;
            try {
                m.put(kv.substring(0, e).toLowerCase(), URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
            } catch (Exception ex) { /* skip a malformed pair */ }
        }
        return m;
    }

    String secEndpoint(String epName, boolean altRequest) {
        java.util.Map<String, String> q = secQuery();
        if (epName.equals("getsecurityactivity-json.fn")) return utils.SecurityStore.queryJson(q);
        if (epName.equals("getsecuritysettings-json.fn")) return utils.SecurityStore.settingsJson();
        net.minidev.json.JSONObject r = new net.minidev.json.JSONObject();
        if (!altRequest) {
            pw(epName + ": rejected - missing X-Alt-Request header (possible CSRF)");
            sec("admin_refused", secPath + " (missing X-Alt-Request)", 403);
            r.put("success", false);
            r.put("error", "missing X-Alt-Request header");
            return r.toJSONString();
        }
        String err;
        if (epName.equals("setsecuritysettings-json.fn")) {
            err = utils.SecurityStore.saveSettings(
                    q.containsKey("autoblock") ? Boolean.valueOf("true".equalsIgnoreCase(q.get("autoblock"))) : null,
                    secInt(q.get("blockminutes")), secInt(q.get("burstthreshold")), secInt(q.get("burstwindowseconds")));
        } else if (epName.equals("blockip.fn")) {
            Integer minutes = secInt(q.get("minutes"));
            String who = secUser();
            err = utils.SecurityStore.block(q.get("ip"), minutes != null ? minutes : 1440,
                    q.containsKey("reason") ? q.get("reason") : "blocked by admin", who == null ? "admin" : who);
        } else {
            err = utils.SecurityStore.unblock(q.get("ip")) ? null : "IP is not blocked";
        }
        r.put("success", err == null);
        if (err != null) r.put("error", err);
        // Logged with the outcome, so a refused change never reads as done.
        String change = epName.equals("setsecuritysettings-json.fn") ? "autoblock_settings_changed"
                : epName.equals("blockip.fn") ? "ip_blocked_by_admin" : "ip_unblocked_by_admin";
        sec(err == null ? change : "admin_refused", secPath + (err == null ? "" : " (" + err + ")"), err == null ? 200 : 400);
        return r.toJSONString();
    }

    static Integer secInt(String v) {
        try { return v == null || v.trim().isEmpty() ? null : Integer.valueOf(v.trim()); } catch (Exception e) { return -1; }
    }
    // Anonymous GETs that are expected (endpoints.tsv tier "none"), plus the internal-secret endpoints,
    // which never carry a session. Anything else without a session is logged as refused.
    static final java.util.Set<String> SEC_ANON_OK = new java.util.HashSet<>(java.util.Arrays.asList(
        "getsession.fn", "login.fn", "getcluster.fn", "index.htm", "about.htm", "eula.htm", "welcome.htm",
        "fileexist.fn", "setnode.php", "favicon.ico"));

    void secBegin(String peerIp, String reqText, String fname, String authUuid, boolean authed) {
        secIp = rateLimitKey(peerIp, reqText);
        String path = fname.replace(File.separatorChar, '/');
        secPath = path.startsWith("/") ? path : "/" + path;
        secUuid = authUuid == null ? "" : authUuid;
        secAuthed = authed;
        secLogged = false;
    }

    String secActor() {
        if (!secAuthed) return utils.SecurityLog.UNAUTH;
        UserSession us = uuidmap.get(secUuid);
        if (us == null || us.isPublicLink()) return utils.SecurityLog.UNAUTH;   // a public link is not a session (#3142)
        return isRequestAdmin(secUuid, true) ? utils.SecurityLog.ADMIN : utils.SecurityLog.AUTH;
    }

    String secUser() {
        UserSession us = secAuthed ? uuidmap.get(secUuid) : null;
        if (us == null) return null;
        return us.isPublicLink() ? us.getUsername() + " (public link)" : us.getUsername();
    }

    void sec(String type, String detail, int status) {
        try {
            secLogged = true;
            utils.SecurityLog.event(type, secActor(), secIp, port, secUser(), detail, status);
        } catch (Throwable e) { /* logging must never break a request */ }
    }

    // At dispatch (after the session is final, before handlers run). Out of line for the 64KB limit.
    void secDispatch(String epName, int demote, String authUuid, boolean authed, boolean altRequest) {
        secUuid = authUuid == null ? "" : authUuid;
        secAuthed = authed;
        if (demote == 1) { sec(utils.SecurityLog.ADMIN.equals(secActor()) ? "csrf_refused_admin" : "csrf_refused", secPath, 403); secAuthed = false; return; }
        if (demote == 2) { sec("publink_scope", secPath, 401); secAuthed = false; return; }
        if (!secAuthed) {
            if (!SEC_ANON_OK.contains(epName) && !epName.startsWith("navbar2")) sec("get_refused", secPath, 401);
            return;
        }
        String change = SEC_ADMIN_CHANGE.get(epName);
        if (epName.equals("logout.fn")) change = secPath.contains("targetUuid=") ? "session_revoked" : null;
        if (epName.equals("setup.htm") && secPath.contains("cpage=")) change = "setup_changed";
        if (epName.equals("logout.fn") && change == null) { sec("logout", secPath, 200); return; }
        if (change == null) {
            if (SEC_ENDPOINTS.contains(epName) && !utils.SecurityLog.ADMIN.equals(secActor())) sec("admin_refused", secPath, 403);
            return;
        }
        String actor = secActor();
        if (utils.SecurityLog.ADMIN.equals(actor)) {
            utils.SecurityLog.noteAdminIp(secIp);
            if (SEC_NEEDS_ALT.contains(epName) && !altRequest) sec("admin_refused", secPath + " (missing X-Alt-Request)", 403);
            else sec(change, secPath, 200);
        }
        else if (!epName.equals("logout.fn")) sec("admin_refused", secPath, 403);
    }

    // An anonymous GET that matched no file (and no handler). The SPA fallback and real files never get here.
    void secStatic404() {
        if (!secLogged) sec("get_refused", secPath, 404);
    }

    void secLogin(boolean ok, String user, String newUuid, String clientIp) {
        try {
            boolean adminUser = isAdminUser(user);
            if (ok) {
                if (adminUser) utils.SecurityLog.noteAdminIp(secIp);
                utils.SecurityLog.event(adminUser ? "admin_login" : "user_login", adminUser ? utils.SecurityLog.ADMIN : utils.SecurityLog.AUTH,
                        secIp, port, user, null, 200);
                return;
            }
            utils.SecurityLog.event(adminUser ? "login_failed_admin" : "login_failed", utils.SecurityLog.UNAUTH,
                    secIp, port, user, adminUser ? "wrong password for an admin account" : "wrong password or unknown user", 401);
            if (isLoginRateLimited(clientIp)) {
                utils.SecurityLog.event("login_lockout", utils.SecurityLog.UNAUTH, secIp, port, user,
                        MAX_LOGIN_ATTEMPTS + " failed logins: locked out for " + (LOGIN_LOCKOUT_MS / 60000) + " min", 429);
            }
        } catch (Throwable e) { /* logging must never break a request */ }
    }

    // #3743: minimal 403 for an auto-blocked IP; nothing else of the request is processed.
    void rejectBlocked(PrintStream ps) throws IOException {
        ps.print("HTTP/1.1 403 Forbidden");
        ps.write(EOL);
        ps.print("Content-type: text/plain");
        ps.write(EOL);
        ps.print("Content-length: 0");
        ps.write(EOL);
        ps.write(EOL);
        ps.close();
        s.close();
    }

    String aesEncryptConfig() {
        String v = GetConfig("aesencrypt", "config/www-server.properties");
        return (v == null || v.trim().isEmpty()) ? "true" : v.trim();
    }

    String GetConfig(String _name, String _config) {

        try {

            Properties props = new Properties();

            File f = new File(_config);
            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();
                String r = props.getProperty(_name);
                if (r != null ) {
                    //p("Old value = " + r);
                    return r;
                } else {
                    return "";
                }
            } else {
                pw("WARNING: Config File not found. exiting...:" + _name);
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }
    }

    int UpdateConfig(String _name, String _value, String _config) {

        try {

            Properties props = new Properties();

            File f = new File(_config);

            if (f.exists()) {
                InputStream is =new BufferedInputStream(new FileInputStream(f));
                props.clear();
                props.load(is);
                is.close();
                String r = props.getProperty(_name);
                if (r != null ) {
                    //p("Old value = " + r);
                    if (!r.equals(_value)) {
                        props.setProperty(_name, _value);
                        //p("New value = " + props.getProperty(_name));
                        if (_name.length() > 0) {
                            OutputStream os = new BufferedOutputStream(new FileOutputStream(f));
                            props.store(os, "comments");
                            os.close();
                        } else {
                            p("Skipping blank value.");
                        }
                    } else {
                        //p("same as current value. skipping config write.");
                    }
                } else {
                    p("Setting doesn't exist in file. Adding it...");
                    if (_name.length() > 0) {
                        props.setProperty(_name, _value);
                        p("New value = " + props.getProperty(_name));
                        OutputStream os = new BufferedOutputStream(new FileOutputStream(f));
                        props.store(os, "comments");
                        os.close();
                    } else {
                        p("Skipping blank value.");
                    }
                }
            } else {
                p("File not found. exiting...");
            }
            return 0;

        } catch (Exception e) {
            e.printStackTrace();
            return -1;
        }

    }

    String PrintStateInfo() {
        String res2 = "";
        String sState = "";
        int nres = load_setup_props();
        if (nres > 0) {
            String rs = GetConfig("state", "../rtserver/config/www-setup.properties"); //props.getProperty("state");
            if (rs != null) {
                sState = rs;
            }
        }

        //res2 += "Setup state: " + sState;

        if (sState.equals("NEW")) {
            String sLink = "<a href=\"setup.htm?spage=1\">here</a>";
            res2 += "Click " + sLink + " to begin the setup process.</p>";

        }

        if (sState.equals("SCAN")) {
            res2 += "Scan in progress. Files will start appearing in your searches.</p>";
        }

        if (sState.equals("CURATE")) {
            res2 += "Full scan has completed. You can organize your files by adding tags, and make the files public.</p>";
        }

        if (sState.equals("INDEX")) {
            res2 += "Indexing in progress. Please try again in a few minutes. </p>";
        }

        if (sState.equals("READY")) {
            res2 += "Index is complete. </p>";
        }

        return res2;
    }

    //Any file not supported by the broswer natively will be downloaded by the browser.
    //This routine determines whether we need to fix the filename, so the original filename is sent to the client.

    boolean fixName(String _filename) {
        if (_filename.contains(".zip") ||
                _filename.contains(".doc") ||
                _filename.contains(".xls") ||
                _filename.contains(".ppt") ||
                _filename.contains(".m4a")) {
            return true;
        } else {
            return false;
        }
    }

    private String LoadAccounts(String filePath) {
        String r="";
        try{
            BufferedReader reader=new BufferedReader(new FileReader( filePath));
            String account="";
            while((account=reader.readLine())!=null){
                r+="<option value='"+account+"'>"+account+"</option>" ;
            }
            reader.close();

        }catch(Throwable th){
            th.printStackTrace();
        }

        return r;
    }

    private String LoadAccountsWithGroups(String sBuffer) {
        String r="";
        String g="";
        try{
            BufferedReader reader=new BufferedReader(new FileReader("../mailer/config/sendaccounts.txt"));
            String line="";
            while((line=reader.readLine())!=null){
                String[] lineArray = line.split("\\,");
                String account = lineArray[0];
                r+="<option value='"+account+"'>"+account+"</option>" ;

                g+="a['"+account+"'] = new Array();";
                for (int i = 1; i <= lineArray.length-1; i++) {
                    String group = lineArray[i];
                    g+="a['"+account+"'].push('"+group+"');";
                }

            }
            reader.close();

        }catch(Exception ex){
            //th.printStackTrace();
            p("sendaccounts does not exist yet");
        }
        sBuffer = sBuffer.replace("***REPB1***", r);
        sBuffer = sBuffer.replace("***REPG***", g);
        return sBuffer;
    }



    private String LoadAccountsInArray() {
        String g="";
        try{
            BufferedReader reader=new BufferedReader(new FileReader("../mailer/config/sendaccounts.txt"));
            String line="";
            while((line=reader.readLine())!=null){
                String[] lineArray = line.split("\\,");
                String account = lineArray[0];
                g+="a.push('"+account +"');";
            }
            reader.close();

        }catch(Throwable th){
            th.printStackTrace();
        }
        return g;
    }

    private String LoadGroupsWithAccounts() {
        String g="";
        try{

            Collection<String> groups = GetMailGroups();
            for (String groupname : groups) {
                g+="g['"+groupname+"'] = new Array();";
            }

            BufferedReader reader=new BufferedReader(new FileReader("../mailer/config/sendaccounts.txt"));
            String line="";
            while((line=reader.readLine())!=null){
                String[] lineArray = line.split("\\,");
                String account = lineArray[0];

                for (int i = 1; i <= lineArray.length-1; i++) {
                    String group = lineArray[i];
                    g+="g['"+group+"'].push('"+account+"');";
                }

            }
            reader.close();

        }catch(Throwable th){
            th.printStackTrace();
        }
        return g;
    }

    private Collection<String> GetMailGroups() {
        ArrayList<String> result = new ArrayList();
        try{
            BufferedReader reader=new BufferedReader(new FileReader("../mailer/config/mailgroups.txt"));
            String groupname=reader.readLine();
            while(groupname!=null && !groupname.isEmpty()){
                result.add(groupname);
                groupname=reader.readLine();
            }
            reader.close();

        }catch(Throwable th){
            th.printStackTrace();
        }

        return result;
    }



    private String LoadMailGroups() {
        String r="";
        Collection<String> groups = GetMailGroups();
        for (String groupname : groups) {
            r+="<label class='checkbox'><input type='checkbox' name='groupcheckbox' value='"+groupname+"'/>"+groupname+"</label>";
        }

        return r;
    }


    private String LoadSyncRules(String filePath, String disknumber) {

        String r="";
        try{
            BufferedReader reader=new BufferedReader(new FileReader( filePath));
            String rule="";
            while((rule=reader.readLine())!=null){
                if(!rule.isEmpty()){
                    String[] tokens  = rule.split(",",-1);
                    if (tokens.length==3) {
                        String machine = tokens[0];
                        String extension = tokens[1];
                        String folder = tokens[2];

                        String text = "Copy all files ";

                        if (machine.isEmpty()||machine.equals("\"\""))
                            machine = "any machine";
                        if (folder.isEmpty()||folder.equals("\"\"")){
                            folder = GetConfig("syncpath", appendage + "../scrubber/config/www-rtbackup" + disknumber + ".properties");
                            folder = URLDecoder.decode(URLDecoder.decode(folder,"UTF-8"),"UTF-8");
                        }
                        text = text + extension + " from " +  machine  + " to folder "+ folder;
                        r+="<option value='"+rule+"'>"+text+"</option>" ;
                    }
                }
            }
            reader.close();

        }catch(Throwable th){
            th.printStackTrace();
        }

        return r;
    }

    public String replaceSpecialCharacters(String str){
        String value2 = str.replace("ñ", "&#241;");
        value2 = value2.replace("á", "&#225;");
        value2 = value2.replace("é", "&#233;");
        value2 = value2.replace("í", "&#237;");
        value2 = value2.replace("ó", "&#243;");
        value2 = value2.replace("ú", "&#250;");

        value2 = value2.replace("Ñ", "&#209;");
        value2 = value2.replace("Á", "&#193;");
        value2 = value2.replace("É", "&#201;");
        value2 = value2.replace("Í", "&#205;");
        value2 = value2.replace("Ó", "&#211;");
        value2 = value2.replace("Ú", "&#218;");

        return value2;
    }

    int CheckBlacklistedDirectories(WebFuncs wf, String _b1, String _b2) {
        try {
            wf.launchBL(LocalIP, _b1, _b2);
            return 1;
        } catch (Exception e) {
            e.printStackTrace();
            return -1;
        }
    }

    public int GetNumberofFilesInDir(String _path, String _contains) {
        File f = new File(_path);
        if (f.exists()) {

            int i = 0;
            File[] files = f.listFiles();
            for (File f2: files) {
                if (_contains.length() > 0) {
                    if (f2.getName().contains(_contains)) i++;
                } else {
                    i++;
                }
            }

            return i;


        } else {
            return -1;
        }

    }

    private String getAlteranteServers() {
        String serversJS = "";
        try {
            ArrayList<String> servers = NetUtils.getAllServerAddressPortProbe(Integer.parseInt(retries), 3, 6000, false);
            String sMode = GetConfig("mode", appendage + "../scrubber/config/" + "www-rtbackup.properties");
            String sSignature = GetConfig("signature", appendage + "../scrubber/config/" + "www-rtbackup.properties");
            for (String servername : servers) {
                if(sMode.equals("client") || !servername.equals(sSignature)){
                    serversJS+="servers.push('"+servername +"');";
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return serversJS;
    }

    private String getAlteranteServerURL(String servername) {
        try {
            ArrayList<String> servers = NetUtils.getServerAddressPortProbe(servername, 3, 10000);
            if(servers!=null){
                String url = "http://" +  servers.get(1) + ":" + servers.get(2);
                return url;
            }
        } catch (InterruptedException ex) {
            Logger.getLogger(Worker.class.getName()).log(Level.SEVERE, null, ex);
        }
        return null;
    }

    private void updateFromPage1() {
        //store settings that came from page 1
        p("Updating config[2]");
        int nRes = UpdateConfig("mode", sMode, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);

        getClusterID();

        p("sallowpeer = " + sAllowPeer);
        int nres = UpdateConfig("allowpeer", sAllowPeer, "config/www-server.properties");

        p("allowremote = " + sAllowRemote);
        nres = UpdateConfig("allowremote", sAllowRemote, "config/www-server.properties");




        p("signature = " + sSignature);
        nres = UpdateConfig("signature", sSignature, appendage + "../scrubber/config/www-rtbackup.properties");

        UserCollection uc = UserCollection.getInstance();
        uc.changeUserAdmin(adminuser, adminpw1);

        p("allowotherusers = " + sAllowOtherUsers);
        nres = UpdateConfig("allowotherusers", sAllowOtherUsers, "config/www-server.properties");

        ArrayList<User> newuserlist = new ArrayList<User>();
        newuserlist.add(uc.getUserAdmin());
        if(!useraccounts.equals("")){
            for(String account : useraccounts.split(";")){
                if(!account.isEmpty()){
                    try {
                        String[] accounts = account.split(",");
                        User user = uc.getUsersByName(accounts[0]);
                        if(accounts.length > 1 && !accounts[1].isEmpty()){
                            newuserlist.add(new User(accounts[0], PasswordHash.createHash(accounts[1]), "user", accounts[2]));
                        }else{
                            //if(accounts.length < 2){
                            newuserlist.add(user);
                            //}
                        }
                    } catch (Exception ex) {
                        Logger.getLogger(Worker.class.getName()).log(Level.SEVERE, null, ex);
                    }
                }
            }
        }
        Collection<User> olduserlist = (Collection<User>) uc.getUsersByRole("user").clone();
        olduserlist.removeAll(newuserlist);
        for (User user : olduserlist) {
            p("remove share to " + user.getUsername());
            ShareController.getInstance().removeSharesOfUser(user.getUsername());
        }
        uc.replaceUserCollection(newuserlist);
    }



    private String getNavbarMenu(boolean bUserAuthenticated, String sUser, String sBoxPassword, boolean invalidLogin, boolean remote) {
        String menustaticpre = "<ul class=\"nav\" style=\"font-size:12px; background-color:#00;color:black;\">                                                          \n" +
                "<li><img src=\"img/alterante_logo.png\" style=\"width:110px;\"></li>";

        String formlogin = "";
        String adminmenu = "";

        String sState = GetConfig("state", "../rtserver/config/www-setup.properties");
        if (!sState.equals("NEW")) {
            menustaticpre = menustaticpre +
                    "<li class=\"\"><a href=\"./main_bs.htm\" target=\"MAIN1\">Home</a></li>\n" +
                    "<li><a href=\"./about.htm\" target=\"MAIN\">About</a></li>";

            if (bUserAuthenticated) {


                formlogin =  "<div class=\"navbar-form\">"
                        + "<div class=\"pull-right\">"

                        + "<span  class=\"label label-info\"><i class=\"icon-user icon-white\"></i>" + sUser + "</span>&nbsp"
                        + "<button type=\"button\" class=\"btn btn-small\" onclick=\"logout();\" style=\"font-size:12px;\">Sign out</button>&nbsp"
                        //                                   + "<a id='changepasslink' href='#' onclick='changePassword();return false;'>Change password</a>"
                        + "</div>"
                        + "</div>";
                if(!remote){


                    UserCollection uc = UserCollection.getInstance();
                    User user = uc.getUsersByName(sUser);

                    if(user.getRole().equals("admin")){
                        adminmenu = "<li class=\"\"><a href=\"./settings.htm\" target=\"SIDEBAR\" onclick=\"openNetwork();\">Settings</a></li>" +
                                "<li class=\"\"><a href=\"./cass7.php\" target=\"MAIN\"><p>Batches</p></a></li>" +
                                "<li class=\"\"><a href=\"./nodestats.htm\" target=\"MAIN\">Nodes</a></li>" +
                                "<li class=\"\"><a href=\"./backupinfo.php\" target=\"MAIN\">Backups</a></li>" +
                                "<li class=\"\"><a href=\"./usage.htm\" target=\"MAIN\">Usage</a></li>" +
                                "<li class=\"\"><a href=\"./shares.htm\" target=\"MAIN\">Shares</a></li>";
                    }
                }

            } else {

                if(invalidLogin){
                    formlogin = "<div class=\"navbar-form\">" +
                            "<div class=\"control-group error pull-right\">\n" +
                            "<span style=\"color:#A80000\"> Invalid Username or Password </span><input class=\"span2\" name =\"boxuser\" value=\""+ sUser +"\" type=\"text\" placeholder=\"User\" style=\"font-size:12px;background-color:lightyellow;\">\n" +
                            "<input class=\"span2\" name =\"boxpass\" value=\""+ sBoxPassword +"\" type=\"password\" placeholder=\"Password\" style=\"font-size:12px;background-color:lightyellow;\">\n" +
                            "<input class=\"foo\" style=\"display:none\" name=\"foo\" type=\"text\" id='foo'/>			   \n" +
                            "<button type=\"button\" class=\"btn\" onclick=\"login();\" style=\"font-size:12px;\">Sign in</button>" +
                            "</div>" +
                            "</div>;";
                } else{
                    formlogin = "<div class=\"navbar-form\">" +
                            "<div class=\"pull-right\">\n" +
                            "<input class=\"span2\" name =\"boxuser\" type=\"text\" placeholder=\"User\" style=\"font-size:12px;background-color:lightyellow;\">\n" +
                            "<input class=\"span2\" name =\"boxpass\" type=\"password\" placeholder=\"Password\" style=\"font-size:12px;background-color:lightyellow;\">\n" +
                            "<input class=\"foo\" style=\"display:none\" name=\"foo\" type=\"text\" id='foo'/>			   \n" +
                            "<button type=\"button\" class=\"btn\" onclick=\"login();\" style=\"font-size:12px;\">Sign in</button>" +
                            "</div>" +
                            "</div>;";
                }
            }
        }
        return menustaticpre + adminmenu + "</ul>" + formlogin;
    }

    private void updateFrompage2(String sBlacklist) throws IOException {

        //store setting that came from page 2
        p("Updating config[3]");

        ///FDisk 1
        InputStream isscan=null;
        File f=null;
        p("sScanMode = " + sScanMode);
        if (sScanMode.equals("")) {
            sScanMode = "no";
        }
        int nRes = UpdateConfig("scannode", sScanMode, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);

        f = new File(appendage + "../scrubber/config/www-rtbackup.properties");
        if (f.exists() ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
            String p = "";

            p = props.getProperty("scandir"); //Path al archivo
            if(sScanMode.equalsIgnoreCase("on")){

                nRes = UpdateConfig("scandir", sScanDirectory11, p);
            }else{
                nRes = UpdateConfig("scandir", "", p);
            }
            p("nres = " + nRes);
        }


        //Disk 2
        p("sScanMode2 = " + sScanMode2);
        if (sScanMode2.equals("")) {
            sScanMode2 = "no";
        }
        nRes = UpdateConfig("scannode", sScanMode2, appendage + "../scrubber/config/" + "www-rtbackup2.properties");
        p("nres = " + nRes);
        f = new File(appendage + "../scrubber/config/www-rtbackup2.properties");
        if (f.exists() ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
            String p = "";

            p = props.getProperty("scandir"); //Path al archivo
            if(sScanMode2.equalsIgnoreCase("on")){
                nRes = UpdateConfig("scandir", sScanDirectory21, p);
            }else{
                nRes = UpdateConfig("scandir", "", p);
            }

            p("nres = " + nRes);
        }


        //Disk 3
        p("sScanMode3 = " + sScanMode3);
        if (sScanMode3.equals("")) {
            sScanMode3 = "no";
        }
        nRes = UpdateConfig("scannode", sScanMode3, appendage + "../scrubber/config/" + "www-rtbackup3.properties");
        p("nres = " + nRes);



        f = new File(appendage + "../scrubber/config/www-rtbackup3.properties");
        if (f.exists()  ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
            String p = "";

            p = props.getProperty("scandir"); //Path al archivo

            if(sScanMode3.equalsIgnoreCase("on")){
                nRes = UpdateConfig("scandir", sScanDirectory31, p);
            }else{
                nRes = UpdateConfig("scandir", "", p);
            }

            p("nres = " + nRes);
        }

        //Disk 4
        p("sScanMode4 = " + sScanMode4);
        if (sScanMode4.equals("")) {
            sScanMode4 = "no";
        }
        nRes = UpdateConfig("scannode", sScanMode4, appendage + "../scrubber/config/" + "www-rtbackup4.properties");
        p("nres = " + nRes);
        f = new File(appendage + "../scrubber/config/www-rtbackup4.properties");
        if (f.exists()  ) {
            isscan =new BufferedInputStream(new FileInputStream(f));

            Properties props = new Properties();

            props.clear();
            props.load(isscan);
            isscan.close();
            String p = "";

            p = props.getProperty("scandir"); //Path al archivo
            if(sScanMode3.equalsIgnoreCase("on")){
                nRes = UpdateConfig("scandir", sScanDirectory41, p);
            }else{
                nRes = UpdateConfig("scandir", "", p);
            }

            p("nres = " + nRes);
        }


        //Rep Factor
        p("rfactor = " + sRepFactor);
        nRes = UpdateConfig("rfactor", sRepFactor, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);

        BufferedWriter writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/blacklist.txt",false));
        for(String s: sBlacklist.split(";")){
            writer.write(URLDecoder.decode(s ,"UTF-8"));
            writer.newLine();
        }
        writer.close();

        String sMD5BlacklistNew = NetUtils.calcMD5(appendage + "../scrubber/config/blacklist.txt");
        p("MD5 = " + sMD5Blacklist);
        p("MD5New = " + sMD5BlacklistNew);
        if (!sMD5Blacklist.equals(sMD5BlacklistNew)) {
            p("DO Blacklist check!!!!");
            String sBlackListNew = NetUtils.readFileIntoString(appendage + "../scrubber/config/blacklist.txt");
            int res = CheckBlacklistedDirectories(wf, sBlackListOld, sBlackListNew);
        } else {
            p("SKIP Blacklist check.");
        }
    }


    private void updateFrompage8() throws IOException {

        //store setting that came from page 2
        p("Updating config[3]");

        ///FDisk 1
        InputStream isscan=null;
        File f=null;
        int nRes = 0;

        f = new File(appendage + "../scrubber/config/www-rtbackup.properties");
        if (f.exists() ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
        }

        String sDoBackup = "no";
        p("sBackupMode = " + sBackupMode1);
        if (sBackupMode1.equals("on")) {
            sDoBackup = "yes";
            nRes = UpdateConfig("backuppath", sBackupDirectory, appendage + "../scrubber/config/" + "www-rtbackup.properties");
            p("nres = " + nRes);
        }else{
            nRes = UpdateConfig("backuppath", "", "scrubber/config/" + "www-rtbackup.properties");
            p("nres = " + nRes);
        }

        nRes = UpdateConfig("backupnode", sDoBackup, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);


        BufferedWriter writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/router1.txt"));
        for(String rule : syncrules1.split(";")){
            if(!rule.isEmpty()){
                writer.write(rule);
                writer.newLine();
            }
        }
        writer.close();

        //Disk 2
        f = new File(appendage + "../scrubber/config/www-rtbackup2.properties");
        if (f.exists() ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
        }

        sDoBackup = "no";
        p("sBackupMode2 = " + sBackupMode2);
        if (sBackupMode2.equals("on")) {
            sDoBackup = "yes";
            nRes = UpdateConfig("backuppath", sBackupDirectory2, appendage + "../scrubber/config/" + "www-rtbackup2.properties");
            p("nres = " + nRes);
        }else{
            nRes = UpdateConfig("backuppath", "", appendage + "../scrubber/config/" + "www-rtbackup2.properties");
            p("nres = " + nRes);
        }

        nRes = UpdateConfig("backupnode", sDoBackup, appendage + "../scrubber/config/" + "www-rtbackup2.properties");
        p("nres = " + nRes);

        writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/router2.txt"));
        for(String rule : syncrules2.split(";")){
            if(!rule.isEmpty()){
                writer.write(rule);
                writer.newLine();
            }
        }
        writer.close();


        //Disk 3

        f = new File(appendage + "../scrubber/config/www-rtbackup3.properties");
        if (f.exists()  ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
        }
        sDoBackup = "no";
        p("sBackupMode3 = " + sBackupMode3);
        if (sBackupMode3.equals("on")) {
            sDoBackup = "yes";
            nRes = UpdateConfig("backuppath", sBackupDirectory3, appendage + "../scrubber/config/" + "www-rtbackup3.properties");
            p("nres = " + nRes);
        }else{
            nRes = UpdateConfig("backuppath", "", appendage + "../scrubber/config/" + "www-rtbackup3.properties");
            p("nres = " + nRes);
        }
        nRes = UpdateConfig("backupnode", sDoBackup, appendage + "../scrubber/config/" + "www-rtbackup3.properties");
        p("nres = " + nRes);



        writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/router3.txt"));
        for(String rule : syncrules3.split(";")){
            if(!rule.isEmpty()){
                writer.write(rule);
                writer.newLine();
            }
        }
        writer.close();


        //Disk 4
        f = new File(appendage + "../scrubber/config/www-rtbackup4.properties");
        if (f.exists()  ) {
            isscan =new BufferedInputStream(new FileInputStream(f));
            Properties props = new Properties();
            props.clear();
            props.load(isscan);
            isscan.close();
        }

        sDoBackup = "no";
        p("sBackupMode2 = " + sBackupMode4);
        if (sBackupMode4.equals("on")) {
            sDoBackup = "yes";
            nRes = UpdateConfig("backuppath", sBackupDirectory4, appendage + "../scrubber/config/" + "www-rtbackup4.properties");
            p("nres = " + nRes);
        }else{
            nRes = UpdateConfig("backuppath", "", appendage + "../scrubber/config/" + "www-rtbackup4.properties");
            p("nres = " + nRes);
        }
        nRes = UpdateConfig("backupnode", sDoBackup, appendage + "../scrubber/config/" + "www-rtbackup4.properties");
        p("nres = " + nRes);


        writer=new BufferedWriter(new FileWriter(appendage + "../scrubber/config/router4.txt"));
        for(String rule : syncrules4.split(";")){
            if(!rule.isEmpty()){
                writer.write(rule);
                writer.newLine();
            }
        }
        writer.close();

        //SYNC
        nRes = UpdateConfig("syncpath", sSyncDirectory1, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);

        nRes = UpdateConfig("syncpath", sSyncDirectory2, appendage + "../scrubber/config/" + "www-rtbackup2.properties");
        p("nres = " + nRes);

        nRes = UpdateConfig("syncpath", sSyncDirectory3, appendage + "../scrubber/config/" + "www-rtbackup3.properties");
        p("nres = " + nRes);

        nRes = UpdateConfig("syncpath", sSyncDirectory4, appendage + "../scrubber/config/" + "www-rtbackup4.properties");
        p("nres = " + nRes);

        String sDoSync = "no";
        p("******* sSyncMode1 = " + sSyncMode1);
        if (sSyncMode1.equals("on")) {
            sDoSync = "yes";
        }
        nRes = UpdateConfig("syncnode", sDoSync, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);

        sDoSync = "no";
        p("sSyncMode2 = " + sSyncMode2);
        if (sSyncMode2.equals("on")) {
            sDoSync = "yes";
        }
        nRes = UpdateConfig("syncnode", sDoSync, appendage + "../scrubber/config/" + "www-rtbackup2.properties");
        p("nres = " + nRes);

        sDoSync = "no";
        p("sSyncMode3 = " + sSyncMode3);
        if (sSyncMode3.equals("on")) {
            sDoSync = "yes";
        }
        nRes = UpdateConfig("syncnode", sDoSync, appendage + "../scrubber/config/" + "www-rtbackup3.properties");
        p("nres = " + nRes);

        sDoSync = "no";
        p("sSyncMode4 = " + sSyncMode4);
        if (sSyncMode4.equals("on")) {
            sDoSync = "yes";
        }
        nRes = UpdateConfig("syncnode", sDoSync, appendage + "../scrubber/config/" + "www-rtbackup4.properties");
        p("nres = " + nRes);

        //Rep Factor
        p("rfactor = " + sRepFactor);
        nRes = UpdateConfig("rfactor", sRepFactor, appendage + "../scrubber/config/" + "www-rtbackup.properties");
        p("nres = " + nRes);

    }


    public static boolean validIP (String ip) {
        try {
            if (ip == null || ip.isEmpty()) {
                return false;
            }

            String[] parts = ip.split( "\\." );
            if ( parts.length != 4 ) {
                return false;
            }

            for ( String s : parts ) {
                int i = Integer.parseInt( s );
                if ( (i < 0) || (i > 255) ) {
                    return false;
                }
            }

            return true;
        } catch (NumberFormatException nfe) {
            return false;
        }
    }

    private String getComputerName() {
        String computername = "";

        try {
            if (bWindowsServer) {
                computername = System.getenv("computername");
            }

            if(computername == null || computername.isEmpty()){

                InetAddress clientIP = NetUtils.getLocalAddressNonLoopback2();
                if (clientIP != null) {
                    computername = clientIP.getHostName();

                    if (computername.contains(".")) {
                        if (!validIP(computername)) {
                            computername = computername.substring(0,computername.indexOf("."));
                        }
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        if(computername == null || computername.isEmpty()){
            Calendar cal = Calendar.getInstance();
            SimpleDateFormat sdf = new SimpleDateFormat("MMdd");
            String sDate = sdf.format(cal.getTime());
            computername = "ALTERANTE"+sDate;
        }

        return computername;

    }

    private String getExtensions() {
        try {
            StringBuilder res = new StringBuilder();
            res.append("{\n");
            res.append("\"filetypes\": [\n");

            FileInputStream fileExtensions = new FileInputStream(appendage + "../scrubber/config/FileExtensions_All.txt");
            Scanner objScanner = new Scanner(fileExtensions);

            String group = "";
            Boolean bCloseGroup = false;
            int nGroups = 0;
            int nExts = 0;

            while (objScanner.hasNext()) {
                //res.append("{\n");

                String line = objScanner.nextLine();
                String key = line.split(",")[0];
                String name = line.split(",")[1];

                if (key.equals("@")) {
                    //group
                    if(bCloseGroup) res.append("]}\n");
                    nGroups++;
                    if (nGroups > 1) res.append(",\n");
                    res.append("{\n");
                    bCloseGroup = true;
                    group = line.split(",")[1];
                    res.append("\"group\": \"" + group + "\",\n");
                    String sGroupIcon = "";
                    if (group.startsWith("Photos") || group.startsWith("Image")) sGroupIcon = "glyphicon glyphicon-camera";
                    if (group.startsWith("Video")) sGroupIcon = "glyphicon glyphicon-facetime-video";
                    if (group.startsWith("Audio")) sGroupIcon = "glyphicon glyphicon-music";
                    if (group.startsWith("Documents")) sGroupIcon = "glyphicon glyphicon-briefcase";
                    res.append("\"group_icon\": \"" + sGroupIcon + "\",\n");
                    res.append("\"extensions\": [\n");
                    nExts = 0;
                } else {
                    //filetype
                    nExts++;
                    if (nExts > 1) res.append(",\n");
                    res.append("  {\n");
                    res.append("  \"ext\": \"" + line.split(",")[0] + "\",\n");
                    res.append("  \"ext_name\": \"" + line.split(",")[1] + "\",\n");
                    res.append("  \"ext_group\": \"" + group + "\",\n");

                    String sExtIcon = "";
                    if (wf.is_document(line.split(",")[0])) sExtIcon = "glyphicon glyphicon-briefcase";
                    if (wf.is_photo(line.split(",")[0])) sExtIcon = "glyphicon glyphicon-camera";
                    if (wf.is_video(line.split(",")[0])) sExtIcon = "glyphicon glyphicon-facetime-video";
                    if (wf.is_music(line.split(",")[0])) sExtIcon = "glyphicon glyphicon-music";
                    if (line.split(",")[0].startsWith(".doc")) sExtIcon = "glyphicons glyphicons-file";
                    if (line.split(",")[0].startsWith(".xls")) sExtIcon = "glyphicons glyphicons-charts";
                    if (line.split(",")[0].startsWith(".ppt")) sExtIcon = "glyphicons glyphicons-pie-chart";

                    res.append("  \"ext_icon\": \"" + sExtIcon + "\"\n");
                    res.append("  }\n");
                }
            }
            if(bCloseGroup) res.append("]}\n");

            res.append("]}\n");
            return res.toString();
        } catch (Exception e) {
            e.printStackTrace();
            pe("Error in getExtensions()");
            return "ERROR";
        }
    }

    private String getNodeInfo() {
        StringBuilder res = new StringBuilder();
        String res_nodes = "";

        res_nodes = wf.echonode("nodes", dbmode);

        res.append("{\n");
        res.append("\"nodes\": [\n");

        Scanner scan = new Scanner(res_nodes);
        while (scan.hasNextLine()) {
            String nLine = scan.nextLine();
            p("processing line '" + nLine + "'");
            String delimiter = ",";
            StringTokenizer stl = new StringTokenizer(nLine.trim(), delimiter, true);

            String sNodeID = "";
            String sNodeIP = "";
            String sNodePort = "";
            String sNodeNettyPort = "";
            String sNodeBackup = "";
            String sNodeFree = "";
            String sNodeSync = "";
            String sNodeLastBatch = "";
            String sNodeLastSeq = "";
            String sNodeLastPing = "";
            String sNodeLastPingLong = "";
            String sNodeScan = "";
            String sNodeMachine = "";

            try {

                sNodeID = stl.nextToken();
                stl.nextToken();
                sNodeIP = stl.nextToken();
                stl.nextToken();
                sNodePort = stl.nextToken();
                stl.nextToken();
                sNodeNettyPort = stl.nextToken();
                stl.nextToken();
                sNodeBackup = stl.nextToken();
                stl.nextToken();
                sNodeFree = stl.nextToken();
                stl.nextToken();
                sNodeSync = stl.nextToken();
                stl.nextToken();
                sNodeLastBatch = stl.nextToken();
                stl.nextToken();
                sNodeLastSeq = stl.nextToken();
                stl.nextToken();
                sNodeLastPingLong = stl.nextToken();
                stl.nextToken();
                sNodeMachine = stl.nextToken();

                SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss aaa");
                if (sNodeLastPingLong.length() > 1) sNodeLastPing = sdf.format(Long.valueOf(sNodeLastPingLong).longValue());

                res.append("{\n");
                res.append("\"node_id\": \"" + URLEncoder.encode(sNodeID, "UTF-8") + "\",\n");
                res.append("\"node_ip\": \"" + URLEncoder.encode(sNodeIP, "UTF-8") + "\",\n");
                res.append("\"node_port\": \"" + URLEncoder.encode(sNodePort, "UTF-8") + "\",\n");
                res.append("\"node_nettyport\": \"" + URLEncoder.encode(sNodeNettyPort, "UTF-8") + "\",\n");
                res.append("\"node_backup\": \"" + URLEncoder.encode(sNodeBackup, "UTF-8") + "\",\n");
                res.append("\"node_free\": \"" + URLEncoder.encode(sNodeFree, "UTF-8") + "\",\n");
                res.append("\"node_sync\": \"" + URLEncoder.encode(sNodeSync, "UTF-8") + "\",\n");
                res.append("\"node_lastbatch\": \"" + URLEncoder.encode(sNodeLastBatch,"UTF-8") + "\",\n");
                res.append("\"node_lastseq\": \"" + URLEncoder.encode(sNodeLastSeq,"UTF-8") + "\",\n");
                res.append("\"node_lastping\": \"" + URLEncoder.encode(sNodeLastPing,"UTF-8") + "\",\n");
                res.append("\"node_lastping_long\": \"" + URLEncoder.encode(sNodeLastPingLong,"UTF-8") + "\",\n");

                String sUUID = NetUtils.getUUID(appendage + "../scrubber/data/.uuid");
                String sType = "client";
                if (sUUID.equals(sNodeID)) {
                    sType = "server";
                }
                res.append("\"node_type\": \"" + URLEncoder.encode(sType,"UTF-8") + "\",\n");
                String sBackupFile = "";
                if (sNodeID.equals(NetUtils.getUUID(appendage + "../scrubber/data/.uuid"))) sBackupFile = "www-rtbackup.properties";
                if (sNodeID.equals(NetUtils.getUUID(appendage + "../scrubber/data/.uuid2"))) sBackupFile = "www-rtbackup2.properties";
                if (sNodeID.equals(NetUtils.getUUID(appendage + "../scrubber/data/.uuid3"))) sBackupFile = "www-rtbackup3.properties";
                if (sNodeID.equals(NetUtils.getUUID(appendage + "../scrubber/data/.uuid4"))) sBackupFile = "www-rtbackup4.properties";
                if (sBackupFile.length() > 0) {
                    String sBackupPath = NetUtils.getConfig("backuppath", appendage + "../scrubber/config/" + sBackupFile);
                    res.append("\"node_backuppath\": \"" + sBackupPath + "\",\n");
                }


                //server properties
                if (sType.equals("server")) {
                    int idxfiles = GetNumberofFilesInDir(appendage + "../rtserver", ".idx");
                    int batches = wf.getBatchId("", dbmode);

                    res.append("\"node_idx\": \"" + URLEncoder.encode(String.valueOf(idxfiles),"UTF-8") + "\",\n");
                    res.append("\"node_batches\": \"" + URLEncoder.encode(String.valueOf(batches),"UTF-8") + "\",\n");
                    float percentage = 100 - ((idxfiles * 100) / (float) batches);
                    String perc = String.format("%.2f", percentage);
                    res.append("\"node_idx_percent\": \"" + URLEncoder.encode(perc,"UTF-8") + "\",\n");

                    res.append("\"node_nettyport_post\": \"" + URLEncoder.encode(String.valueOf(nettyport_post), "UTF-8") + "\",\n");

                }

                //backup properties
                if (sNodeBackup.equals("yes")) {
                    int batches = wf.getBatchId("", dbmode);
                    float percentage = 0;
                    try{
                        percentage=Float.parseFloat(sNodeLastBatch) / (float) batches * 100;
                    }catch(NumberFormatException ne){

                    }
                    String perc = String.format("%.2f", percentage);
                    res.append("\"node_backup_percent\": \"" + URLEncoder.encode(perc, "UTF-8") + "\",\n");
                }

                res.append("\"node_machine\": \"" + URLEncoder.encode(sNodeMachine,"UTF-8") + "\"\n");

            } catch (Exception e) {
                e.printStackTrace();
            }

            if (scan.hasNextLine()) {
                res.append("},\n");
            } else {
                res.append("}\n");
            }
        }
        if (bCloudAmazon) {
            try {
                String sBatchLast = NetUtils.getConfig("amazon_batch", "../rtserver/config/www-cloud-batches.properties");
                res.append(",{\n");
                int batches = wf.getBatchId("", dbmode);
                res.append("\"node_type\": \"" + URLEncoder.encode("cloud.amazon","UTF-8") + "\",\n");
                res.append("\"node_lastbatch\": \"" + URLEncoder.encode(sBatchLast,"UTF-8") + "\",\n");
                float percentage = 0;
                if (sBatchLast.length() > 0) percentage =  Float.parseFloat(sBatchLast) / (float) batches * 100;
                String perc = String.format("%.2f", percentage);
                res.append("\"node_backup_percent\": \"" + URLEncoder.encode(perc, "UTF-8") + "\"\n");
                res.append("}\n");
            } catch (Exception e) {
                e.printStackTrace();
            }

        }
        res.append("]}\n");
        return res.toString();
    }

    private String getnodesfn() {
        String res = "";
        String res2 = "";
        res = wf.echonode("nodes", dbmode);
        HashMap<String,String> result = new HashMap<String, String>();

        Scanner scan = new Scanner(res);
        while (scan.hasNextLine()) {
            String nLine = scan.nextLine();
            p("processing line '" + nLine + "'");
            String delimiter = ",";
            StringTokenizer stl = new StringTokenizer(nLine.trim(), delimiter, true);

            String sNodeID = "";
            String sNodeIP = "";
            String sNodePort = "";
            String sNodeBackup = "";
            String sNodeFree = "";
            String sNodeSync = "";
            String sNodeLastBatch = "";
            String sNodeLastSeq = "";
            String sNodeLastPing = "";
            String sNodeScan = "";
            String sNodeMachine = "";

            try {
                sNodeID = stl.nextToken();
                stl.nextToken();
                sNodeIP = stl.nextToken();
                stl.nextToken();
                sNodePort = stl.nextToken();
                stl.nextToken();
                sNodeBackup = stl.nextToken();
                stl.nextToken();
                sNodeFree = stl.nextToken();
                stl.nextToken();
                sNodeSync = stl.nextToken();
                stl.nextToken();
                sNodeLastBatch = stl.nextToken();
                stl.nextToken();
                sNodeLastSeq = stl.nextToken();
                stl.nextToken();
                sNodeLastPing = stl.nextToken();
                stl.nextToken();
                sNodeMachine = stl.nextToken();

                SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss aaa");
                sNodeLastPing = sdf.format(Long.valueOf(sNodeLastPing).longValue());

            } catch (Exception e) {
                e.printStackTrace();
            }

            result.put(sNodeMachine, sNodeMachine);

        }

        for (Map.Entry<String, String> entry : result.entrySet()) {
            res2+=" <option value=\""+entry.getKey() +"\">"+entry.getValue() +"</option>";
        }

        return res2;
    }

    private boolean isValidMultiClusterID(String sMultiClusterID) {
        try {
            String sClusterID = getClusterID();
            p("This cluster: " + sClusterID);
            p("Multi cluster: " + sMultiClusterID);
            if (sMultiClusterID!=null && sMultiClusterID.trim().length()>0) {
                if (sClusterID.equals(sMultiClusterID)) {
                    //cluster ID is local, proceed to local
                    return false;
                } else {
                    //different ID, proceed to remote
                    return true;
                }
            } else {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private String getClusterID() {
        p("[WebServer] getClusterID(). appendageRW = " + appendageRW);
        String clusteridUUIDPath = appendageRW + "../scrubber/data/clusterid";
        p("[WebServer] getClusterID(). clusterUUIDPath = " + clusteridUUIDPath);
        String clusteridUUID = NetUtils.getUUID(clusteridUUIDPath);
        p("clusteridUUID = " + clusteridUUID);
        return clusteridUUID;
    }

    private String getClusterToken() {
        String clusterTokenUUIDPath = appendage + "../scrubber/data/clusterToken";

        File f = null;
        FileInputStream fis = null;
        FileOutputStream fos = null;

        String sUUID = "";

        try {

            f = new File(clusterTokenUUIDPath);

            if (f.exists()) {
                fis = new FileInputStream(f);
                Scanner scanner2 = new Scanner(fis);
                sUUID = scanner2.nextLine();
                p("UUID exists = " + sUUID);
            }
        }catch (Exception e) {
            e.printStackTrace();
        } finally {
            try {
                if (fis != null) fis.close();
                if (fos != null) fos.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
            p("clusterTokenUUID = " + sUUID);

            return sUUID;
        }
    }

    private String getSharesTableContent(boolean debug) {




        ShareController sc = ShareController.getInstance();
        Collection<ShareToken> shares = sc.getShareTokens();
        String res2 = "";
        if(shares != null && !shares.isEmpty()){
            res2 = "<tr>" +
                    "<th>Type</th>" +
                    "<th>ID</th>" +
                    (debug?"<th>ShareToken</th>":"") +
                    "<th>With</th>" +
                    "<th>Actions</th>" +
                    "</tr>";
            for (ShareToken share : shares) {
                String usersString = ShareController.getInstance().getPermissionUsersString(share.getKey());
                String key = share.getKey();
                String type = share.getType();
                if(share.getType().equals(ShareTypes.CLUSTER.toString())){
                    key = GetConfig("signature", appendage + "../scrubber/config/www-rtbackup.properties");
                    type = "COMPUTER";
                }

                // SECURITY (#3717): share key/type/users are user-controlled; escape for the HTML text
                // context (escapeHtml) and the JS-string-in-attribute context (escapeJs). Rendered by
                // uiv5 via dangerouslySetInnerHTML, so an unescaped key was a stored XSS into the admin UI.
                res2 += "<tr>" +
                        "<td>" + escapeHtml(type) + "</td>" +
                        "<td>" + escapeHtml(key) + "</td>" +
                        (debug?"<td>" + escapeHtml(share.getShare_token()) + "</td>":"") +
                        "<td>" + escapeHtml(usersString) + "</td>" +
                        "<td><button type=\"button\" class=\"btn\" onclick=\"getmodal(\'" + escapeJs(share.getType()) + "\',\'" + escapeJs(share.getKey()) +"\')\">Edit</button>"
                        + "   <button type=\"button\" class=\"btn\" onclick=\"confirmremoveshare(\'" + escapeJs(share.getType()) + "\',\'" + escapeJs(share.getKey()) +"\')\">Remove</button>" +
                        "</tr>";
            }
        }else{
            res2 = "<tr><td>No shares created</td></tr>";
        }
        return res2;
    }

    private String createInvitationModal(ShareToken share) {
        String link = "alterante://access?token=" + share.getShare_token();
        String emailpart;
        String title = "Share ";
        if(share.getType().equals(ShareTypes.CLUSTER.toString())){
            title += "Computer";
        }else{
            title += escapeHtml(share.getType()) + " " + escapeHtml(share.getKey()); // SECURITY (#3717)
        }
        String notifyprop = GetConfig("notifymail", "config/www-mailer.properties"); //props.getProperty("notifymail");

        if(notifyprop != null && notifyprop.equals("on")){
            emailpart = "<div class=\"checkbox\"><label><input class=\"sendbymail\" type=\"checkbox\" checked=\"true\">Send share notification by email</label></div>";
        }else{
            emailpart = "<br>You have not enabled notify users via email. Click 'Email Setup' to enable it and configure yout email settings<br><button type=\"button\" class=\"btn btn-primary\" onclick=\"window.open(\'./setup.htm?spage=5&shareopenmodal=false&sharetype="
                    + escapeJs(share.getType()) + "&sharekey=" + escapeJs(share.getKey()) + "\',\'_self\')\"><i class=\"icon-cog icon-white\"></i>Email setup</button>"; // SECURITY (#3717)
        }
        String headerdiv = "<div class=\"modal hide\" id=\"sharelinkModal\">"
                + "<div class=\"modal-header\">"
                + "<h3>" + title + "</h3>"
                + "</div>";
        String bodydiv;
        String allowremote = GetConfig("allowremote", "config/www-server.properties");
        if(allowremote.equals("true")){
            bodydiv = "<div class=\"modal-body\">Send this link to a mobile device to access"
                    + "<input class=\"span6\" readonly=\"readonly\" type=\"text\" value=\""+ escapeHtml(link) + "\" />" // SECURITY (#3717)
                    + emailpart
                    + "</div>";
        }else{
            bodydiv = "<div class=\"modal-body\">Share successful<br>"
                    + emailpart
                    + "</div>";
        }

        String footerdiv = "<div class=\"modal-footer\"><button class=\"btn\" data-dismiss=\"modal\" aria-hidden=\"true\" onclick=\"doneinvitationmodal()\">Done</button></div></div>";
        return headerdiv + bodydiv + footerdiv;
    }

    boolean isPathInFile(String _Path, String _File) {
        try {
            File f = new File(_File);
            if (f.exists()) {
                String sPaths = GetConfig("scandir", _File);
                if (sPaths.length() > 0) {
                    StringTokenizer st = new StringTokenizer(sPaths, ";", false);
                    while (st.hasMoreTokens()) {
                        String sPath = st.nextToken();
                        String sPathDec = URLDecoder.decode(sPath, "UTF-8");
                        String sPathFix = sPathDec.replace("\\", "/");
                        p("check if '" + sPathFix + "' in '" + _Path + "'");
                        if (_Path.contains(sPathFix)) {
                            p("@@@@@@@@found '" + sPathFix + "' in '" + _Path + "'");
                            return true;
                        }
                    }
                    p("reached end");
                    return false;
                } else {
                    p("scandir len = 0");
                    return false;
                }
            } else {
                p("scandir file not found: " + _File);
                return false;
            }

        } catch (Exception e) {
            e.printStackTrace();
            try {
                Thread.sleep(5000);
            } catch (Exception f) {
                f.printStackTrace();
            }
            return false;
        }
    }

    boolean CheckIPValid_Server(String __ip) {
        try {
            boolean bFound = false;
            String sSigIP = probes.get(__ip);
            String sSignature = GetConfig("signature", appendage + "../scrubber/config/" + "www-rtbackup.properties");
            if (sSigIP != null) {
                p("Found IP/Signature:" + __ip + " " + sSigIP + " vs " + sSignature);
                if (sSigIP.equals(sSignature)) {
                    return true;
                } else {
                    return false;
                }
            } else {
                //not found, do another scan
                ArrayList<String> servers = NetUtils.getAllServerAddressPortProbe(Integer.parseInt(retries), 5, 6000, true);
                p("Looking for signature: " + sSignature);
                for (String servername : servers) {
                    p("* Found Probe: " + servername);
                    probes.put(servername.split(",")[1], servername.split(",")[0]);
                    if (servername.split(",")[0].equals(sSignature)) {
                        if (servername.split(",")[1].equals(__ip)) {
                            bFound = true;
                        }
                    }
                }
                return bFound;
            }
            //String sMode = GetConfig("mode", appendage + "../scrubber/config/" + "www-rtbackup.properties");

        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    boolean CheckIPValid(String __ip) {
        try {
            String res = wf.echonode("nodes", dbmode);

            Scanner scan = new Scanner(res);
            while (scan.hasNextLine()) {
                String nLine = scan.nextLine();
                p("processing line '" + nLine + "'");
                String delimiter = ",";
                StringTokenizer stl = new StringTokenizer(nLine.trim(), delimiter, true);

                String sNodeID = stl.nextToken();
                stl.nextToken();
                String sNodeIP = stl.nextToken();

                p("Check IP:" + __ip + " " + sNodeIP);
                if (__ip.equals(sNodeIP)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    boolean isPathBackup(String _path, String _file) {
        try {
            String sMode = GetConfig("backupnode", _file);
            if (sMode.equals("yes")) {
                String sPath = GetConfig("backuppath", _file);
                String sPathDec = URLDecoder.decode(sPath, "UTF-8");
                String sPathFix = sPathDec.replace("\\", "/");
                p("[backup] check if '" + sPathFix + "' in '" + _path + "'");
                if (_path.contains(sPathFix)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    boolean CheckPathValid(String _path) {
        if (isPathInFile(_path, appendage + "../scrubber/config/scan1.txt")) {
            return true;
        } else {
            if (isPathInFile(_path, appendage + "../scrubber/config/scan2.txt")) {
                return true;
            } else {
                if (isPathBackup(_path,appendage + "../scrubber/config/www-rtbackup.properties")) {
                    return true;
                } else {
                    if (isPathBackup(_path, appendage + "../scrubber/config/www-rtbackup2.properties")) {
                        return true;
                    } else {
                        return false;
                    }
                }
            }
        }
    }

    // SPEC_FOLDER_READY_HINT (#5272): uiv5 re-lists the open folder every 10 s, so getFileMD5 runs for every
    // file on every refresh. Its diagnostic lines go to <date>_rtserver.log via pw(); unthrottled, a folder of
    // files that are not indexed (yet, or ever) would write one line per file per refresh. Log each distinct
    // key at most once per FOLDERMD5_LOG_EVERY_MS; in between, the line goes to stdout only.
    private static final long FOLDERMD5_LOG_EVERY_MS = 10L * 60L * 1000L;
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> folderMd5LastLogged =
            new java.util.concurrent.ConcurrentHashMap<String, Long>();

    private void pwFolderMd5(String _key, String _msg) {
        long now = System.currentTimeMillis();
        Long last = folderMd5LastLogged.get(_key);
        if (last != null && (now - last) < FOLDERMD5_LOG_EVERY_MS) {
            p(_msg);
            return;
        }
        if (folderMd5LastLogged.size() > 5000) folderMd5LastLogged.clear();   // bound the map
        folderMd5LastLogged.put(_key, now);
        pw(_msg);
    }

    // Back-compat overload: callers without the file's full path get the name-only behaviour (first match).
    String getFileMD5(String _file) {
        return getFileMD5(_file, null);
    }

    String getFileMD5(String _file, String _fullPath) {
        try {
            if (DB_PATH.length() == 0) loadPropsProcessor();
            String sPath = DB_PATH;
            String _cf = "Standard1";
            String _key = getFileExtension(_file).toLowerCase();
            String sBase = appendage + sPath + File.separator + _cf + File.separator;

            // FIX (SPEC_FOLDER_FILELOOKUP): resolve md5 from the PER-FILENAME index Standard1/<filename> FIRST.
            // The per-extension aggregate Standard1/.<ext> only holds ONE row per unique content — the indexer's
            // !bExists dedup gate (ProcessorService.java:1198) skips aggregate inserts for the 2nd+ copy of a
            // duplicate-content file. So duplicate copies have NO row in .<ext> and the old aggregate-scan
            // returned "" for them -> Folder View showed no Download button. The per-filename file IS written
            // for every physical copy (above that gate), so it has full coverage. Fall back to the .<ext>
            // aggregate if the per-filename key is somehow absent (e.g. an older index).
            String byName = sBase + _file;
            String byExt  = sBase + "." + _key;

            List<String> candidates;
            String sSource;
            if (new File(byName).exists()) {
                candidates = collectMD5sFromIndexFile(byName, _file);
                sSource = "name-key Standard1/<name>";
            } else {
                candidates = collectMD5sFromIndexFile(byExt, _file);
                sSource = "aggregate ." + _key;
            }

            if (candidates.isEmpty()) {
                pwFolderMd5("E|" + (_fullPath != null ? _fullPath : _file),
                        "[FOLDERMD5] EMPTY md5 for '" + _file + "' — nameKeyExists=" + new File(byName).exists()
                        + " aggExists=" + new File(byExt).exists() + " (.'" + _key + "')");
                return "";
            }

            // Common case: one filename -> one content. No path lookup needed.
            if (candidates.size() == 1) {
                String sMD5 = candidates.get(0);
                // SPEC_FOLDER_READY_HINT (#5272): p(), not pw(). uiv5 now re-lists the open folder every 10 s,
                // and pw() writes to <date>_rtserver.log: one line per file per refresh. The EMPTY / AMBIGUOUS
                // lines below stay at pw(); those are the ones worth a postmortem.
                p("[FOLDERMD5] OK md5=" + sMD5 + " for '" + _file + "' via " + sSource);
                return sMD5;
            }

            // SPEC_FOLDER_FILELOOKUP §9: two+ DIFFERENT files share this filename (different md5s). Disambiguate
            // by matching the clicked file's full path against Super2/paths/<md5>, since the per-filename index
            // alone cannot tell which physical copy is being browsed.
            if (_fullPath != null && _fullPath.length() > 0) {
                String wantCanon = canonicalizeQuietly(_fullPath);
                for (String m : candidates) {
                    if (pathMatchesMD5(m, wantCanon)) {
                        p("[FOLDERMD5] OK md5=" + m + " for '" + _file + "' via " + sSource
                                + " [path-disambiguated among " + candidates.size() + " candidates]");
                        return m;
                    }
                }
                pwFolderMd5("A|" + _fullPath,
                        "[FOLDERMD5] AMBIGUOUS unresolved for '" + _file + "' path='" + _fullPath + "' — "
                        + candidates.size() + " md5 candidates, none matched a Super2/paths entry; using first");
            } else {
                pwFolderMd5("A|" + _file,
                        "[FOLDERMD5] AMBIGUOUS for '" + _file + "' — " + candidates.size()
                        + " md5 candidates and no path provided; using first");
            }
            return candidates.get(0);

        } catch (Exception e) {
            e.printStackTrace();
            pe("Error in getFileMD5()");
            return "ERROR";
        }
    }

    // SPEC_FOLDER_FILELOOKUP: collect ALL md5s from a Standard1 flat-file index (lines "date,md5,name")
    // whose name field equals _wantName, in file order. Splits on the first two commas only so a filename
    // containing commas stays intact. Usually returns 0 or 1; >1 means a same-name/different-content collision.
    private List<String> collectMD5sFromIndexFile(String _indexPath, String _wantName) {
        List<String> out = new ArrayList<String>();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(_indexPath));
            String sCurrentLine;
            while ((sCurrentLine = br.readLine()) != null) {
                int c1 = sCurrentLine.indexOf(',');
                if (c1 < 0) continue;
                int c2 = sCurrentLine.indexOf(',', c1 + 1);
                if (c2 < 0) continue;
                String sLineMD5  = sCurrentLine.substring(c1 + 1, c2);
                String sLineName = sCurrentLine.substring(c2 + 1);
                if (sLineName.equals(_wantName) && !out.contains(sLineMD5)) {
                    out.add(sLineMD5);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            pe("Error in collectMD5sFromIndexFile() for " + _indexPath);
        } finally {
            try { if (br != null) br.close(); } catch (Exception ignore) {}
        }
        return out;
    }

    // SPEC_FOLDER_FILELOOKUP §9: true if Super2/paths/<md5> has a (non-DELETED) entry whose absolute path equals
    // _wantCanon. Path lines look like "uuid:<absolutePath>/,name" — the stored path is decoded and absolute, so
    // it's directly comparable to the clicked file's canonical path after stripping the trailing '/'.
    private boolean pathMatchesMD5(String _md5, String _wantCanon) {
        if (_wantCanon == null || _wantCanon.length() == 0) return false;
        String pathsFile = appendage + DB_PATH + File.separator + "Super2" + File.separator + "paths" + File.separator + _md5;
        BufferedReader br = null;
        try {
            File f = new File(pathsFile);
            if (!f.exists()) return false;
            br = new BufferedReader(new FileReader(f));
            String line;
            while ((line = br.readLine()) != null) {
                // "uuid:<absolutePath>/,name"  — strip uuid prefix (first ':'), then the trailing "/,name".
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String rest = line.substring(colon + 1);          // "<absolutePath>/,name"
                if (rest.startsWith("DELETED") || rest.contains(",DELETED")) continue;
                int comma = rest.lastIndexOf(',');
                String stored = (comma >= 0) ? rest.substring(0, comma) : rest;   // "<absolutePath>/"
                if (stored.endsWith("/")) stored = stored.substring(0, stored.length() - 1);
                if (stored.equals(_wantCanon)) return true;
                // also compare canonicalized, in case of symlinks/relative artifacts
                if (canonicalizeQuietly(stored).equals(_wantCanon)) return true;
            }
        } catch (Exception e) {
            e.printStackTrace();
            pe("Error in pathMatchesMD5() for " + pathsFile);
        } finally {
            try { if (br != null) br.close(); } catch (Exception ignore) {}
        }
        return false;
    }

    private String canonicalizeQuietly(String _path) {
        try { return new File(_path).getCanonicalPath(); } catch (Exception e) { return _path; }
    }

    String getFileExtension(String _file) {

        int dotIndex = _file.lastIndexOf(".");
        if (dotIndex == -1 || dotIndex == _file.length() - 1) {
            return "";
        }
        return _file.substring(dotIndex + 1);
    }

    // Escape a string for embedding inside a manually-built JSON string value (integritycheck.fn).
    // Handles backslash, quote, and the control chars JSON requires; paths can contain backslashes
    // (Windows) and arbitrary chars. See feedback_json_escaping (escape \ and " in hand-built JSON).
    static String jsonEsc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '"':  b.append("\\\""); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    boolean isUserAdmin(String sAuthUUID) {
        p("----------isUserAdmin()");
        boolean isAdmin = false;
        UserSession us = uuidmap.get(sAuthUUID);
        String sUser;
        if( us != null){
            sUser = us.getUsername();
        } else{
            sUser = null;
            isAdmin = false;
        }
        UserCollection uc = UserCollection.getInstance();
        User user = uc.getUsersByName(sUser);
        p("User: " + user);
        p("Role: " + user.getRole());
        if(user.getRole().equals("admin")){
            isAdmin = true;
        } else {
            isAdmin = false;
        }
        p("isAdmin: " + isAdmin);
        p("-----end-----isUserAdmin()");
        return isAdmin;
    }

}

interface HttpConstants {
    /** 2XX: generally "OK" */
    public static final int HTTP_OK = 200;
    public static final int HTTP_CREATED = 201;
    public static final int HTTP_ACCEPTED = 202;
    public static final int HTTP_NOT_AUTHORITATIVE = 203;
    public static final int HTTP_NO_CONTENT = 204;
    public static final int HTTP_RESET = 205;
    public static final int HTTP_PARTIAL = 206;

    /** 3XX: relocation/redirect */
    public static final int HTTP_MULT_CHOICE = 300;
    public static final int HTTP_MOVED_PERM = 301;
    public static final int HTTP_MOVED_TEMP = 302;
    public static final int HTTP_SEE_OTHER = 303;
    public static final int HTTP_NOT_MODIFIED = 304;
    public static final int HTTP_USE_PROXY = 305;

    /** 4XX: client error */
    public static final int HTTP_BAD_REQUEST = 400;
    public static final int HTTP_UNAUTHORIZED = 401;
    public static final int HTTP_PAYMENT_REQUIRED = 402;
    public static final int HTTP_FORBIDDEN = 403;
    public static final int HTTP_NOT_FOUND = 404;
    public static final int HTTP_BAD_METHOD = 405;
    public static final int HTTP_NOT_ACCEPTABLE = 406;
    public static final int HTTP_PROXY_AUTH = 407;
    public static final int HTTP_CLIENT_TIMEOUT = 408;
    public static final int HTTP_CONFLICT = 409;
    public static final int HTTP_GONE = 410;
    public static final int HTTP_LENGTH_REQUIRED = 411;
    public static final int HTTP_PRECON_FAILED = 412;
    public static final int HTTP_ENTITY_TOO_LARGE = 413;
    public static final int HTTP_REQ_TOO_LONG = 414;
    public static final int HTTP_UNSUPPORTED_TYPE = 415;

    /** 5XX: server error */
    public static final int HTTP_SERVER_ERROR = 500;
    public static final int HTTP_INTERNAL_ERROR = 501;
    public static final int HTTP_BAD_GATEWAY = 502;
    public static final int HTTP_UNAVAILABLE = 503;
    public static final int HTTP_GATEWAY_TIMEOUT = 504;
    public static final int HTTP_VERSION = 505;
}


