package netty;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelProgressiveFuture;
import io.netty.channel.ChannelProgressiveFutureListener;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.CharsetUtil;
import io.netty.util.internal.SystemPropertyUtil;

import io.netty.handler.codec.http.HttpHeaders.Names;
import io.netty.handler.codec.http.HttpHeaders.Values;
import io.netty.handler.stream.ChunkedNioStream;

import jakarta.activation.MimetypesFileTypeMap;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.RandomAccessFile;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

import static io.netty.handler.codec.http.HttpHeaders.Names.*;
import static io.netty.handler.codec.http.HttpMethod.*;
import static io.netty.handler.codec.http.HttpResponseStatus.*;
import static io.netty.handler.codec.http.HttpVersion.*;
import java.io.BufferedInputStream;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.ParseException;
import utils.WebFuncs;

/**
 * A simple handler that serves incoming HTTP requests to send their respective
 * HTTP responses.  It also implements {@code 'If-Modified-Since'} header to
 * take advantage of browser cache, as described in
 * <a href="http://tools.ietf.org/html/rfc2616#section-14.25">RFC 2616</a>.
 *
 * <h3>How Browser Caching Works</h3>
 *
 * Web browser caching works with HTTP headers as illustrated by the following
 * sample:
 * <ol>
 * <li>Request #1 returns the content of {@code /file1.txt}.</li>
 * <li>Contents of {@code /file1.txt} is cached by the browser.</li>
 * <li>Request #2 for {@code /file1.txt} does return the contents of the
 *     file again. Rather, a 304 Not Modified is returned. This tells the
 *     browser to use the contents stored in its cache.</li>
 * <li>The server knows the file has not been modified because the
 *     {@code If-Modified-Since} date is the same as the file's last
 *     modified date.</li>
 * </ol>
 *
 * <pre>
 * Request #1 Headers
 * ===================
 * GET /file1.txt HTTP/1.1
 *
 * Response #1 Headers
 * ===================
 * HTTP/1.1 200 OK
 * Date:               Tue, 01 Mar 2011 22:44:26 GMT
 * Last-Modified:      Wed, 30 Jun 2010 21:36:48 GMT
 * Expires:            Tue, 01 Mar 2012 22:44:26 GMT
 * Cache-Control:      private, max-age=31536000
 *
 * Request #2 Headers
 * ===================
 * GET /file1.txt HTTP/1.1
 * If-Modified-Since:  Wed, 30 Jun 2010 21:36:48 GMT
 *
 * Response #2 Headers
 * ===================
 * HTTP/1.1 304 Not Modified
 * Date:               Tue, 01 Mar 2011 22:44:28 GMT
 *
 * </pre>
 */



public class HttpStaticFileServerHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    public static final String HTTP_DATE_FORMAT = "EEE, dd MMM yyyy HH:mm:ss zzz";
    public static final String HTTP_DATE_GMT_TIMEZONE = "GMT";
    public static final int HTTP_CACHE_SECONDS = 60;

    public static final String ANSI_RED = "\u001B[31m";
    public static final String ANSI_GREEN = "\u001B[32m";
    public static final String ANSI_YELLOW = "\u001B[33m";
    public static final String ANSI_RESET = "\u001B[0m";

    protected void pw(String s) {
        Date ts_start = Calendar.getInstance().getTime();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd hh:mm:ss");
        String sDate = sdf.format(ts_start);
        boolean bConsole = true;

        if (bConsole) {
            long threadID = Thread.currentThread().getId();
            System.out.println(ANSI_YELLOW + sDate + " [WARNING] [SC.RelayVaultService-" + threadID + "] " + s + ANSI_RESET);
        }
    }

    @Override
    public void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) throws Exception {
        // #3740/#3743: client IP for the security log; auto-blocked IPs are refused before anything else.
        String secIp = "-";
        int secPort = 0;
        try {
            java.net.InetSocketAddress peer = (java.net.InetSocketAddress) ctx.channel().remoteAddress();
            secIp = utils.SecurityLog.clientIp(peer.getAddress().getHostAddress(), request.headers().get("CF-Connecting-IP"));
            secPort = ((java.net.InetSocketAddress) ctx.channel().localAddress()).getPort();
        } catch (Exception ex) { }
        if (utils.SecurityStore.isBlocked(secIp)) {
            sendError(ctx, FORBIDDEN);
            return;
        }
        String secPath = request.method() + " " + request.uri();
        if (!request.decoderResult().isSuccess()) {
            sendError(ctx, BAD_REQUEST);
            return;
        }

        if (request.method() != GET) {
            utils.SecurityLog.event("post_refused", utils.SecurityLog.UNAUTH, secIp, secPort, null, secPath, 405);
            sendError(ctx, METHOD_NOT_ALLOWED);
            return;
        }

        String uri = request.uri();

        // SECURITY (#3733): :8086 serves only getaudio.fn, which alt-mobile-ti plays audio_url from in
        // direct mode. Its other routes never worked (HLS 403: wrong base dir; static paths keep the query
        // string, so nothing is found), and video goes through :8081, so they are refused outright.
        if (!"/getaudio.fn".equals(uri.split("\\?", 2)[0])) {
            utils.SecurityLog.event("get_refused", utils.SecurityLog.UNAUTH, secIp, secPort, null, secPath, 404);
            sendError(ctx, NOT_FOUND);
            return;
        }

        String queryString = null;
        if(uri.contains(".fn") && uri.contains("?")) {
            String[] parts = uri.split(".fn\\?", 2);
            if (parts.length == 2) queryString = parts[1];
        }
        if(uri.contains(".m3u8") && uri.contains("?")) {
            String[] parts = uri.split(".m3u8\\?", 2);
            if (parts.length == 2) queryString = parts[1];
        }

        if (queryString == null || queryString.isEmpty()) {
            sendError(ctx, BAD_REQUEST);
            return;
        }

        String[] tokens = queryString.split("&");
        Map<String, String> map = new HashMap<String, String>();
        for (String param : tokens)
        {
            String[] kv = param.split("=", 2);
            if (kv.length == 2) {
                map.put(kv[0], kv[1]);
            }
        }
        
        String uuid = map.get("uuid");

        // Parse chunk parameters for chunked downloads
        long chunkSize = 0;
        long chunkOffset = 0;
        boolean isChunkedDownload = false;

        if (map.containsKey("filechunk_size")) {
            try {
                chunkSize = Long.parseLong(map.get("filechunk_size"));
                isChunkedDownload = true;
            } catch (NumberFormatException e) {
                pw("Invalid filechunk_size parameter: " + map.get("filechunk_size"));
            }
        }

        if (map.containsKey("filechunk_offset")) {
            try {
                chunkOffset = Long.parseLong(map.get("filechunk_offset"));
            } catch (NumberFormatException e) {
                pw("Invalid filechunk_offset parameter: " + map.get("filechunk_offset"));
            }
        }

        // {username, "admin"|""} for a valid session, else null (#3733: same session rules as :8081)
        String[] session = sessionOf(uuid);
        if (session == null) {
            utils.SecurityLog.event("get_refused", utils.SecurityLog.UNAUTH, secIp, secPort, null, secPath, 401);
            sendError(ctx, UNAUTHORIZED);
            return;
        }
            
        boolean m3u8 = false;
        if(uri.contains("getvideo.fn")){
            String md5requested = map.get("md5");
            if (md5requested == null || !md5requested.matches("[a-fA-F0-9]+")) {
                sendError(ctx, BAD_REQUEST);
                return;
            }
            uri = "/streaming/" + md5requested + "/OUTPUT.m3u8";
            m3u8 = true;
        }


        if(uri.contains("getvideo.m3u8")){
            String md5requested = map.get("md5");
            if (md5requested == null || !md5requested.matches("[a-fA-F0-9]+")) {
                sendError(ctx, BAD_REQUEST);
                return;
            }
            uri = "../rtserver/streaming/" + md5requested + "/OUTPUT.m3u8";
            m3u8 = true;
        }

        boolean is_ts = false;
        if(uri.contains("getts.fn")){
            String md5requested = map.get("md5");
            String tsrequested = map.get("ts");
            if (md5requested == null || !md5requested.matches("[a-fA-F0-9]+") ||
                tsrequested == null || !tsrequested.matches("[a-zA-Z0-9._-]+")) {
                sendError(ctx, BAD_REQUEST);
                return;
            }
            uri = "../rtserver/streaming/" + md5requested + "/" + tsrequested;
            is_ts = true;
        }
        
        pw("uri = " + uri);
        String path = "";
        if (m3u8 || is_ts) {
            path = SystemPropertyUtil.get("user.dir") + File.separator + uri;
            // Defense-in-depth: verify canonical path stays within streaming directory
            String allowedBase = new File(SystemPropertyUtil.get("user.dir")).getCanonicalPath();
            String canonicalPath = new File(path).getCanonicalPath();
            if (!canonicalPath.startsWith(allowedBase)) {
                pw("Path traversal blocked: " + canonicalPath);
                sendError(ctx, FORBIDDEN);
                return;
            }
        } else {
            path = sanitizeUri(uri);
        }

        
        if(uri.contains("getaudio.fn")){
            String md5requested = map.get("md5");
            if (md5requested == null || !md5requested.matches("[a-fA-F0-9]+")) {
                sendError(ctx, BAD_REQUEST);
                return;
            }
            String sFileName = null;
            String sMD5 = null;
            String hostNPort = request.headers().get(HOST);
            String host;
            if(hostNPort.contains(":")){
                host = hostNPort.split(":")[0];
            }else{
                host = hostNPort;
            }
            String LocalIP = host;
            String sPort = null;
            boolean bCloudHosted =  false;
            String ClientIP = host;
            String dbmode = "p2p";

            WebFuncs wf = new utils.WebFuncs("");

            String sPath = wf.openfile_mobile(md5requested, sFileName, sMD5, LocalIP, sPort, bCloudHosted, ClientIP, dbmode);
            path = (sPath != null) ? URLDecoder.decode(sPath, "UTF-8") : null;

            // SECURITY (#3733): this used to serve ANY indexed file by md5 to any session, public-link
            // tokens included, ignoring folder ACLs. Now: audio types only (the ones getMediaURL hands out
            // audio_url links for), and the folder ACL for the session user as in :8081 getfile.fn (#3111).
            // openfile_mobile returns the path with a trailing '/'; File normalizes it away.
            File audioFile = (path != null) ? new File(path) : null;
            String folder = (audioFile != null) ? audioFile.getParent() : null;
            if (audioFile == null || !AUDIO_EXT.matcher(audioFile.getName()).find() || folder == null
                    || !javaapplication1.WebServer.folderAclAllows(folder, session[0], "admin".equals(session[1]), 'r')) {
                pw("getaudio.fn denied user=" + session[0] + " md5=" + md5requested + " (type or folder ACL)");
                utils.SecurityLog.event("acl_denied", "admin".equals(session[1]) ? utils.SecurityLog.ADMIN : utils.SecurityLog.AUTH,
                        secIp, secPort, session[0], secPath + " (not audio, or folder ACL)", 403);
                sendError(ctx, FORBIDDEN);
                return;
            }

        }

        pw("path = " + path);
        
        System.out.println(path);
        if (path == null) {
            sendError(ctx, FORBIDDEN);
            return;
        }

        File file = new File(path);
        if (file.isHidden() || !file.exists()) {
            sendError(ctx, NOT_FOUND);
            return;
        }

        if (file.isDirectory()) {
            if (uri.endsWith("/")) {
                sendListing(ctx, file);
            } else {
                sendRedirect(ctx, uri + '/');
            }
            return;
        }

        if (!file.isFile()) {
            sendError(ctx, FORBIDDEN);
            return;
        }
        
        
        if(m3u8){
            
            File tmp = File.createTempFile("tmp", uuid + ".m3u8");
            tmp.getCanonicalPath();
            byte[] encoded = Files.readAllBytes(Paths.get(file.getCanonicalPath()));
            String body = new String(encoded, "UTF-8");
  
            body = body.replaceAll("\\.ts", ".ts&uuid=" + uuid);
            body = body.replaceAll("\\/getts.fn", "/cass/getts.fn");

            tmp.deleteOnExit();

            BufferedWriter out = new BufferedWriter(new FileWriter(tmp));
            out.write(body);
            out.close();
            
            file = tmp;
            
        }

        // Cache Validation
        String ifModifiedSince = request.headers().get(IF_MODIFIED_SINCE);
        if (ifModifiedSince != null && !ifModifiedSince.isEmpty()) {
            SimpleDateFormat dateFormatter = new SimpleDateFormat(HTTP_DATE_FORMAT, Locale.US);
            Date ifModifiedSinceDate = dateFormatter.parse(ifModifiedSince);

            // Only compare up to the second because the datetime format we send to the client
            // does not have milliseconds
            long ifModifiedSinceDateSeconds = ifModifiedSinceDate.getTime() / 1000;
            long fileLastModifiedSeconds = file.lastModified() / 1000;
            if (ifModifiedSinceDateSeconds == fileLastModifiedSeconds) {
                sendNotModified(ctx);
                return;
            }
        }

        RandomAccessFile raf;
        try {
            raf = new RandomAccessFile(file, "r");
        } catch (FileNotFoundException ignore) {
            sendError(ctx, NOT_FOUND);
            return;
        }
        long fileLength = raf.length();

        // Calculate the actual range to serve
        long startOffset = 0;
        long endOffset = fileLength;
        long contentLength = fileLength;

        if (isChunkedDownload && chunkSize > 0) {
            startOffset = chunkOffset;
            endOffset = Math.min(chunkOffset + chunkSize, fileLength);
            contentLength = endOffset - startOffset;
            pw(String.format("Chunked download: offset=%d, size=%d, actual_length=%d", startOffset, chunkSize, contentLength));
        }

        HttpResponse response = new DefaultHttpResponse(HTTP_1_1, OK);
        HttpHeaders.setContentLength(response, contentLength);
        setContentTypeHeader(response, file);
        setDateAndCacheHeaders(response, file);
        if (HttpHeaders.isKeepAlive(request)) {
            response.headers().set(CONNECTION, HttpHeaders.Values.KEEP_ALIVE);
        }

        response.headers().set(Names.TRANSFER_ENCODING, Values.CHUNKED);
        response.headers().set(Names.ACCESS_CONTROL_ALLOW_ORIGIN, "*");

        // Write the initial line and the header.
        ctx.write(response);

        // Seek to the start offset
        try {
            if (startOffset > 0) {
                raf.seek(startOffset);
            }

            // Read only the requested chunk (not the entire file!)
            byte[] buffer = new byte[8192]; // 8KB buffer for reading
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            long bytesRemaining = contentLength;
            int bytesRead;

            while (bytesRemaining > 0 && (bytesRead = raf.read(buffer, 0, (int)Math.min(buffer.length, bytesRemaining))) != -1) {
                baos.write(buffer, 0, bytesRead);
                bytesRemaining -= bytesRead;
            }

            byte[] content = baos.toByteArray();
            pw(String.format("Read %d bytes from file (requested: %d)", content.length, contentLength));

            final ReadableByteChannel aIn = java.nio.channels.Channels.newChannel(new ByteArrayInputStream(content));
            ChannelFuture writeFuture = ctx.write(new ChunkedNioStream(aIn), ctx.newProgressivePromise());

            writeFuture.addListener(new ChannelProgressiveFutureListener() {
                @Override
                public void operationProgressed(ChannelProgressiveFuture future, long progress, long total) {
                    if (total < 0) { // total unknown
                        System.err.println(future.channel() + " Transfer progress: " + progress);
                    } else {
                        System.err.println(future.channel() + " Transfer progress: " + progress + " / " + total);
                    }
                }

                @Override
                public void operationComplete(ChannelProgressiveFuture future) {
                    System.err.println(future.channel() + " Transfer complete.");
                }
            });

            // Write the end marker
            ChannelFuture lastContentFuture = ctx.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT);

            // Decide whether to close the connection or not.
            if (!HttpHeaders.isKeepAlive(request)) {
                // Close the connection when the whole content is written out.
                writeFuture.addListener(ChannelFutureListener.CLOSE);
            }
        } catch (IOException e) {
            pw("Error reading file chunk: " + e.getMessage());
            e.printStackTrace();
            sendError(ctx, INTERNAL_SERVER_ERROR);
        } finally {
            try {
                raf.close();
            } catch (IOException e) {
                // Ignore close errors
            }
        }
    }

    private static final Pattern AUDIO_EXT = Pattern.compile("(?i)\\.(mp3|m4a|m4p|wav)$");

    // {username, "admin"|""} if uuid is a valid session, else null. Server mode applies :8081's expiry
    // (#3074) via WebServer.sessionIfValid; a public-link token is allowed, as on getfile.fn (#3142), and
    // the folder ACL is then checked as its user. Client mode asks the server (checkuseruuid.fn) and
    // treats the user as non-admin, since this node cannot see the role.
    private String[] sessionOf(String uuid) {
        try {
            String sMode = GetConfig("mode", "../scrubber/config/" + "www-rtbackup.properties");
            if(sMode.equals("server")){
                javaapplication1.UserSession us = javaapplication1.WebServer.sessionIfValid(uuid);
                if (us == null) return null;
                String name = us.getUsername();
                return new String[] { name, javaapplication1.WebServer.isAdminUser(name) ? "admin" : "" };
            }else{
                //client
                String serverip = GetConfig("serverip", "../scrubber/config/" + "serverinfo.properties");
                String serverport = GetConfig("serverport", "../scrubber/config/" + "serverinfo.properties");
                //checkuseruuid.fn
                String url = String.format("http://%s:%s/cass/checkuseruuid.fn?uuid=%s",
                        serverip, serverport, uuid);
                CloseableHttpResponse response = httpRequest(url);
                if (response != null) {
                    try {
                        HttpEntity entity = response.getEntity();
                        if (entity != null) {
                            String user = EntityUtils.toString(entity);
                            if (user != null && !user.trim().isEmpty()) {
                                return new String[] { user.trim(), "" };
                            }
                        }
                    } catch (ParseException | IOException e) {
                        // Handle parsing error
                    } finally {
                        try {
                            response.close();
                        } catch (IOException e) {
                            // Ignore close error
                        }
                    }
                }

            }
        } catch (Exception ex) {
            Logger.getLogger(HttpStaticFileServerHandler.class.getName()).log(Level.SEVERE, null, ex);
        }
        return null;
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        cause.printStackTrace();
        if (ctx.channel().isActive()) {
            sendError(ctx, INTERNAL_SERVER_ERROR);
        }
    }

    private static final Pattern INSECURE_URI = Pattern.compile(".*[<>&\"].*");

    private static String sanitizeUri(String uri) {
        // Decode the path.
        try {
            uri = URLDecoder.decode(uri, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new Error(e);
        }

        if (!uri.startsWith("/")) {
            return null;
        }

        // Convert file separators.
        uri = uri.replace('/', File.separatorChar);

        // Simplistic dumb security check.
        // You will have to do something serious in the production environment.
        if (uri.contains(File.separator + '.') ||
            uri.contains('.' + File.separator) ||
            uri.startsWith(".") || uri.endsWith(".") ||
            INSECURE_URI.matcher(uri).matches()) {
            return null;
        }

        // Convert to absolute path.
        return SystemPropertyUtil.get("user.dir") + File.separator + uri;
    }

    private static final Pattern ALLOWED_FILE_NAME = Pattern.compile("[A-Za-z0-9][-_A-Za-z0-9\\.]*");

    private static void sendListing(ChannelHandlerContext ctx, File dir) {
        FullHttpResponse response = new DefaultFullHttpResponse(HTTP_1_1, OK);
        response.headers().set(CONTENT_TYPE, "text/html; charset=UTF-8");

        StringBuilder buf = new StringBuilder();
        String dirPath = dir.getPath();

        buf.append("<!DOCTYPE html>\r\n");
        buf.append("<html><head><title>");
        buf.append("Listing of: ");
        buf.append(dirPath);
        buf.append("</title></head><body>\r\n");

        buf.append("<h3>Listing of: ");
        buf.append(dirPath);
        buf.append("</h3>\r\n");

        buf.append("<ul>");
        buf.append("<li><a href=\"../\">..</a></li>\r\n");

        for (File f: dir.listFiles()) {
            if (f.isHidden() || !f.canRead()) {
                continue;
            }

            String name = f.getName();
            if (!ALLOWED_FILE_NAME.matcher(name).matches()) {
                continue;
            }

            buf.append("<li><a href=\"");
            buf.append(name);
            buf.append("\">");
            buf.append(name);
            buf.append("</a></li>\r\n");
        }

        buf.append("</ul></body></html>\r\n");
        ByteBuf buffer = Unpooled.copiedBuffer(buf, CharsetUtil.UTF_8);
        response.content().writeBytes(buffer);
        buffer.release();

        // Close the connection as soon as the error message is sent.
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    private static void sendRedirect(ChannelHandlerContext ctx, String newUri) {
        FullHttpResponse response = new DefaultFullHttpResponse(HTTP_1_1, FOUND);
        response.headers().set(LOCATION, newUri);

        // Close the connection as soon as the error message is sent.
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    private static void sendError(ChannelHandlerContext ctx, HttpResponseStatus status) {
        FullHttpResponse response = new DefaultFullHttpResponse(
                HTTP_1_1, status, Unpooled.copiedBuffer("Failure: " + status + "\r\n", CharsetUtil.UTF_8));
        response.headers().set(CONTENT_TYPE, "text/plain; charset=UTF-8");

        // Close the connection as soon as the error message is sent.
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * When file timestamp is the same as what the browser is sending up, send a "304 Not Modified"
     *
     * @param ctx
     *            Context
     */
    private static void sendNotModified(ChannelHandlerContext ctx) {
        FullHttpResponse response = new DefaultFullHttpResponse(HTTP_1_1, NOT_MODIFIED);
        setDateHeader(response);

        // Close the connection as soon as the error message is sent.
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * Sets the Date header for the HTTP response
     *
     * @param response
     *            HTTP response
     */
    private static void setDateHeader(FullHttpResponse response) {
        SimpleDateFormat dateFormatter = new SimpleDateFormat(HTTP_DATE_FORMAT, Locale.US);
        dateFormatter.setTimeZone(TimeZone.getTimeZone(HTTP_DATE_GMT_TIMEZONE));

        Calendar time = new GregorianCalendar();
        response.headers().set(DATE, dateFormatter.format(time.getTime()));
    }

    /**
     * Sets the Date and Cache headers for the HTTP Response
     *
     * @param response
     *            HTTP response
     * @param fileToCache
     *            file to extract content type
     */
    private static void setDateAndCacheHeaders(HttpResponse response, File fileToCache) {
        SimpleDateFormat dateFormatter = new SimpleDateFormat(HTTP_DATE_FORMAT, Locale.US);
        dateFormatter.setTimeZone(TimeZone.getTimeZone(HTTP_DATE_GMT_TIMEZONE));

        // Date header
        Calendar time = new GregorianCalendar();
        response.headers().set(DATE, dateFormatter.format(time.getTime()));

        // Add cache headers
        time.add(Calendar.SECOND, HTTP_CACHE_SECONDS);
        response.headers().set(EXPIRES, dateFormatter.format(time.getTime()));
        response.headers().set(CACHE_CONTROL, "private, max-age=" + HTTP_CACHE_SECONDS);
        response.headers().set(
                LAST_MODIFIED, dateFormatter.format(new Date(fileToCache.lastModified())));
    }

    /**
     * Sets the content type header for the HTTP Response
     *
     * @param response
     *            HTTP response
     * @param file
     *            file to extract content type
     */
    private static void setContentTypeHeader(HttpResponse response, File file) {
        MimetypesFileTypeMap mimeTypesMap = new MimetypesFileTypeMap();
        //response.headers().set(CONTENT_TYPE, mimeTypesMap.getContentType(file.getPath()));
        String sType = "";
        if (file.getName().toLowerCase().contains(".mp3")) sType = "audio/mpeg";
        if (file.getName().toLowerCase().contains(".wma")) sType = "audio/x-ms-wma";
        if (file.getName().toLowerCase().contains(".m4a")) sType = "audio/mp4a-latm";
        if (file.getName().toLowerCase().contains(".mov")) sType = "video/quicktime";
        if (file.getName().toLowerCase().contains(".ts")) sType = "video/MP2T";
        if (file.getName().toLowerCase().contains(".m3u8")) sType = "application/x-mpegURL";
        response.headers().set(CONTENT_TYPE, sType);
    }
    
    String GetConfig(String _name, String _config) {
        
        try {
            File f = new File(_config);
            if (f.exists()) {
                Properties props = new Properties();
                InputStream is = new BufferedInputStream(new FileInputStream(f));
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
                //p("File not found. exiting...");
                return "";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }              
    }
    
    private CloseableHttpResponse httpRequest(String url) {
        HttpGet request = new HttpGet(url);

        try {
            CloseableHttpClient httpclient = HttpClients.createDefault();
            CloseableHttpResponse response = httpclient.execute(request);
            int status = response.getCode();
            if (status == 200) {
                return response;
            }
        } catch (IOException e) {
            //log("Local http request failed with IOException");
            //e.printStackTrace(log);
        }
        return null;
    }


}