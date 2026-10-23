/*
 * Copyright 2012 The Netty Project
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.Cookie;
import io.netty.handler.codec.http.CookieDecoder;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpContent;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpHeaders.Names;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObject;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.handler.codec.http.ServerCookieEncoder;
import io.netty.handler.codec.http.multipart.Attribute;
import io.netty.handler.codec.http.multipart.DefaultHttpDataFactory;
import io.netty.handler.codec.http.multipart.DiskAttribute;
import io.netty.handler.codec.http.multipart.DiskFileUpload;
import io.netty.handler.codec.http.multipart.FileUpload;
import io.netty.handler.codec.http.multipart.HttpDataFactory;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.EndOfDataDecoderException;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.ErrorDataDecoderException;
//import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.IncompatibleDataDecoderException;
import io.netty.handler.codec.http.multipart.InterfaceHttpData;
import io.netty.handler.codec.http.multipart.InterfaceHttpData.HttpDataType;
import io.netty.util.CharsetUtil;
import io.netty.util.IllegalReferenceCountException;
import io.netty.util.ReferenceCountUtil;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.Map.Entry;
import java.util.logging.Level;
import java.util.logging.Logger;

import utils.Appendage;

import static io.netty.buffer.Unpooled.*;
import static io.netty.handler.codec.http.HttpHeaders.Names.*;

import java.nio.file.Path;
import java.nio.file.Paths;

public class HttpUploadServerHandler extends SimpleChannelInboundHandler<HttpObject> {
    HashMap<String,String> formData = new HashMap<>();

    private static final Logger logger = Logger.getLogger(HttpUploadServerHandler.class.getName());

    /**
     * Sanitizes a filename to prevent path traversal attacks.
     * Removes path separators, parent directory references, and null bytes.
     * @param filename The original filename from the upload
     * @return A safe filename containing only the base name
     */
    private static String sanitizeFilename(String filename) {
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

        // SECURITY (RCE-FINDINGS Finding 3 / smoke phase 14): strip shell-dangerous metacharacters.
        // The uploaded filename is later interpolated into a generated ffmpegscript.sh that runs at
        // scan-time. A single quote (or `$;|&()<>` etc.) could break out of the shell quoting →
        // command injection / RCE. None of these have a legitimate purpose in a media filename, so
        // we remove them at the entry point. (The sink, FfmpegExecutor.shq(), also escapes them —
        // defense in depth: this protects even if the file arrives via a non-upload path.)
        safeName = safeName.replaceAll("[\\'\"`$;|&()<>*?!{}\\[\\]\\r\\n\\t]", "");

        // Ensure something survives the stripping
        if (safeName.isEmpty() || safeName.equals(".")) {
            return "unnamed_upload";
        }
        return safeName;
    }

    /**
     * Validates that the destination file path is within the allowed upload directory.
     * @param uploadDir The base upload directory
     * @param destFile The destination file to validate
     * @return true if the path is safe, false if path traversal was detected
     */
    private static boolean isPathSafe(File uploadDir, File destFile) {
        try {
            String canonicalUploadDir = uploadDir.getCanonicalPath();
            String canonicalDest = destFile.getCanonicalPath();
            return canonicalDest.startsWith(canonicalUploadDir + File.separator)
                   || canonicalDest.equals(canonicalUploadDir);
        } catch (IOException e) {
            logger.log(Level.WARNING, "Path validation failed", e);
            return false;
        }
    }

    private HttpRequest request;

    private boolean readingChunks;

    private final StringBuilder responseContent = new StringBuilder();

    // SECURITY (#3732): who is uploading (set by the POST auth gate), and whether the folder ACL
    // refused this upload's targetFolder (the response is then 403 and nothing is saved).
    private String uploadUser = null;
    private boolean uploadForbidden = false;
    // SECURITY (#3077): non-OK status for this upload (413 too large / 507 disk floor), and the
    // body bytes seen so far, for transfers without a reliable Content-Length.
    private HttpResponseStatus uploadRejectStatus = null;
    // #3740 security activity log: client IP (CF-Connecting-IP when the peer is the tunnel) and our port.
    private String secIp = "-";
    private int secPort = 0;
    private String secPath = "";

    private void sec(String type, String detail, int status) {
        try {
            String actor = uploadUser == null ? utils.SecurityLog.UNAUTH
                    : (javaapplication1.WebServer.isAdminUser(uploadUser) ? utils.SecurityLog.ADMIN : utils.SecurityLog.AUTH);
            utils.SecurityLog.event(type, actor, secIp, secPort, uploadUser, secPath + (detail == null ? "" : " " + detail), status);
        } catch (Throwable e) { /* logging must never break an upload */ }
    }
    private long uploadBytesSeen = 0;

    // #3077 upload limits, from <appendage>config/www-server.properties, re-read at most every 30s:
    //   maxuploadrequestmb (default 64)  one upload request; uiv5 chunks are 5-20 MB
    //   minfreediskmb      (default 1024) refuse uploads when the incoming volume has less free space
    //   maxuploadfilemb    (default 0 = off) total for one file across all of its chunks
    private static volatile long limitsLoadedAt = 0;
    private static volatile long maxUploadRequestBytes = 64L << 20;
    private static volatile long minFreeDiskBytes = 1024L << 20;
    private static volatile long maxUploadFileBytes = 0;
    private static void loadUploadLimits(String appendage) {
        long now = System.currentTimeMillis();
        if (now - limitsLoadedAt < 30000) return;
        limitsLoadedAt = now;
        java.util.Properties p = new java.util.Properties();
        try (java.io.InputStream in = new java.io.FileInputStream(appendage + "config/www-server.properties")) {
            p.load(in);
        } catch (Exception e) { /* defaults */ }
        maxUploadRequestBytes = mb(p.getProperty("maxuploadrequestmb"), 64);
        minFreeDiskBytes = mb(p.getProperty("minfreediskmb"), 1024);
        maxUploadFileBytes = mb(p.getProperty("maxuploadfilemb"), 0);
    }
    private static long mb(String v, long dflt) {
        try { return Math.max(0, Long.parseLong(v.trim())) << 20; } catch (Exception e) { return dflt << 20; }
    }

    private static final HttpDataFactory factory =
            new DefaultHttpDataFactory(DefaultHttpDataFactory.MINSIZE); // Disk if size exceed

    private HttpPostRequestDecoder decoder;

    static {
        DiskFileUpload.deleteOnExitTemporaryFile = true; // should delete file
                                                         // on exit (in normal
                                                         // exit)
        DiskFileUpload.baseDirectory = null; // system temp directory
        DiskAttribute.deleteOnExitTemporaryFile = true; // should delete file on
                                                        // exit (in normal exit)
        DiskAttribute.baseDirectory = null; // system temp directory



    }

    @Override
    public void channelUnregistered(ChannelHandlerContext ctx) throws Exception {
        if (decoder != null) {
            decoder.cleanFiles();
        }
    }

    @Override
    public void channelRead0(ChannelHandlerContext ctx, HttpObject msg) throws Exception {

        if (msg instanceof HttpRequest) {
            HttpRequest request = this.request = (HttpRequest) msg;
            URI uri = new URI(request.getUri());

            // #3740/#3743: who is this, and are they auto-blocked? Checked before anything else.
            try {
                java.net.InetSocketAddress peer = (java.net.InetSocketAddress) ctx.channel().remoteAddress();
                secIp = utils.SecurityLog.clientIp(peer.getAddress().getHostAddress(), request.headers().get("CF-Connecting-IP"));
                secPort = ((java.net.InetSocketAddress) ctx.channel().localAddress()).getPort();
            } catch (Exception ex) { secIp = "-"; }
            secPath = request.getMethod() + " " + request.getUri();
            if (utils.SecurityStore.isBlocked(secIp)) {
                FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.FORBIDDEN);
                resp.headers().set(Names.CONTENT_LENGTH, 0);
                ctx.channel().writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
                return;
            }

            responseContent.setLength(0);
            responseContent.append("WELCOME TO THE WILD WILD WEB SERVER\r\n");
            responseContent.append("===================================\r\n");

            responseContent.append("VERSION: " + request.getProtocolVersion().text() + "\r\n");

            responseContent.append("REQUEST_URI: " + request.getUri() + "\r\n\r\n");
            responseContent.append("\r\n\r\n");

            // new getMethod
            for (Entry<String, String> entry : request.headers()) {
                responseContent.append("HEADER: " + entry.getKey() + '=' + entry.getValue() + "\r\n");
            }
            responseContent.append("\r\n\r\n");

            // new getMethod
            Set<Cookie> cookies;
            String value = request.headers().get(COOKIE);
            if (value == null) {
                cookies = Collections.emptySet();
            } else {
                cookies = CookieDecoder.decode(value);
            }
            for (Cookie cookie : cookies) {
                responseContent.append("COOKIE: " + cookie + "\r\n");
            }
            responseContent.append("\r\n\r\n");

            // Determine CORS Access-Control-Allow-Origin value using the
            // allowlist helper. See computeAllowedOrigin() below for the rules.
            String allowedOrigin = computeAllowedOrigin(request);

            // CORS preflight: OPTIONS requests must succeed without auth so the
            // browser learns that subsequent POST will be allowed. Return 200
            // with CORS headers and stop further processing.
            if (request.getMethod().equals(HttpMethod.OPTIONS)) {
                FullHttpResponse preflight = new DefaultFullHttpResponse(
                    HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
                preflight.headers().set(Names.ACCESS_CONTROL_ALLOW_ORIGIN, allowedOrigin);
                preflight.headers().set(Names.ACCESS_CONTROL_ALLOW_METHODS, "POST, GET, PUT, OPTIONS, DELETE");
                preflight.headers().set(Names.ACCESS_CONTROL_ALLOW_HEADERS, "Cache-Control, X-Requested-With, Content-Type, Cookie");
                preflight.headers().set(Names.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
                preflight.headers().set(Names.ACCESS_CONTROL_MAX_AGE, "3600");
                preflight.headers().set(Names.CONTENT_LENGTH, 0);
                ctx.channel().writeAndFlush(preflight).addListener(ChannelFutureListener.CLOSE);
                return;
            }

            // AUTH GATE (AUDIT Issue #2): reject POST uploads without a valid
            // session cookie. GET requests (e.g., the /formpost welcome page)
            // are allowed through — only POST/multipart triggers the check.
            if (request.getMethod().equals(HttpMethod.POST)) {
                String authUuid = null;
                for (Cookie cookie : cookies) {
                    if ("uuid".equals(cookie.getName())) {
                        authUuid = cookie.getValue();
                        break;
                    }
                }
                boolean authenticated = false;
                boolean publinkToken = false;
                uploadUser = null;
                uploadForbidden = false;
                if (authUuid != null && HttpUploadServer.uuidmap != null) {
                    // SECURITY (#3074/#3733): same expiry as :8081, not "any uuidmap entry".
                    Object sessObj = javaapplication1.WebServer.sessionIfValid(authUuid);
                    authenticated = sessObj != null;
                    if (sessObj instanceof javaapplication1.UserSession) {
                        javaapplication1.UserSession us = (javaapplication1.UserSession) sessObj;
                        // SECURITY (#3732): a public-link token is a read-only, per-file capability
                        // (#3142). It must never be able to upload.
                        if (us.isPublicLink()) {
                            authenticated = false;
                            publinkToken = true;
                        } else {
                            uploadUser = us.getUsername();
                        }
                    }
                }
                if (!authenticated) {
                    sec(publinkToken ? "upload_refused_publink" : "upload_refused", publinkToken ? "(public-link token)" : "(no session)", 401);
                    FullHttpResponse resp = new DefaultFullHttpResponse(
                        HttpVersion.HTTP_1_1, HttpResponseStatus.UNAUTHORIZED);
                    resp.headers().set(Names.CONTENT_TYPE, "text/plain; charset=UTF-8");
                    resp.headers().set(Names.CONTENT_LENGTH, 0);
                    // CORS headers required so browser exposes the 401 to JS
                    // (otherwise browser blocks and reports "No ACAO header").
                    resp.headers().set(Names.ACCESS_CONTROL_ALLOW_ORIGIN, allowedOrigin);
                    resp.headers().set(Names.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
                    ChannelFuture future = ctx.channel().writeAndFlush(resp);
                    future.addListener(ChannelFutureListener.CLOSE);
                    return;
                }
                // SECURITY (#3077): size + free-disk limits, checked before any body is read.
                String limAppendage = new Appendage().getAppendage();
                loadUploadLimits(limAppendage);
                uploadRejectStatus = null;
                uploadBytesSeen = 0;
                long declaredLen = HttpHeaders.getContentLength(request, -1);
                long freeBytes = new File(limAppendage + "../rtserver/incoming").getUsableSpace();
                HttpResponseStatus early = null;
                if (maxUploadRequestBytes > 0 && declaredLen > maxUploadRequestBytes) {
                    early = HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE;
                } else if (minFreeDiskBytes > 0 && freeBytes > 0 && freeBytes < minFreeDiskBytes) {
                    early = HttpResponseStatus.INSUFFICIENT_STORAGE;
                }
                if (early != null) {
                    sec(early == HttpResponseStatus.INSUFFICIENT_STORAGE ? "upload_disk_full" : "upload_too_large",
                            "declared=" + declaredLen + " free=" + freeBytes, early.code());
                    System.err.println("SECURITY: upload refused (" + early.code() + ") user=" + uploadUser
                            + " declared=" + declaredLen + " free=" + freeBytes);
                    FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, early);
                    resp.headers().set(Names.CONTENT_TYPE, "text/plain; charset=UTF-8");
                    resp.headers().set(Names.CONTENT_LENGTH, 0);
                    resp.headers().set(Names.ACCESS_CONTROL_ALLOW_ORIGIN, allowedOrigin);
                    resp.headers().set(Names.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
                    ctx.channel().writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
                    return;
                }
            }

            QueryStringDecoder decoderQuery = new QueryStringDecoder(request.getUri());
            Map<String, List<String>> uriAttributes = decoderQuery.parameters();
            for (Entry<String, List<String>> attr: uriAttributes.entrySet()) {
                for (String attrVal: attr.getValue()) {
                    responseContent.append("URI: " + attr.getKey() + '=' + attrVal + "\r\n");
                }
            }
            responseContent.append("\r\n\r\n");

            if (request.getMethod().equals(HttpMethod.GET)) {
                // GET Method: should not try to create a HttpPostRequestDecoder
                // So stop here
                responseContent.append("\r\n\r\nEND OF GET CONTENT\r\n");
                // Not now: LastHttpContent will be sent writeResponse(ctx.channel());
                return;
            }

            try {
                decoder = new HttpPostRequestDecoder(factory, request);
            } catch (ErrorDataDecoderException e1) {
                e1.printStackTrace();
                responseContent.append(e1.getMessage());
                writeResponse(ctx.channel());
                ctx.channel().close();
                return;
            } catch (Exception e1) {
                // GET Method: should not try to create a HttpPostRequestDecoder
                // So OK but stop here
                responseContent.append(e1.getMessage());
                responseContent.append("\r\n\r\nEND OF GET CONTENT\r\n");
                writeResponse(ctx.channel());
                return;
            }

            readingChunks = HttpHeaders.isTransferEncodingChunked(request);
            responseContent.append("Is Chunked: " + readingChunks + "\r\n");
            responseContent.append("IsMultipart: " + decoder.isMultipart() + "\r\n");
            if (readingChunks) {
                // Chunk version
                responseContent.append("Chunks: ");
                readingChunks = true;
            }
        }

        // check if the decoder was constructed before
        // if not it handles the form get
        if (decoder != null) {

            if (msg instanceof HttpContent) {
                // New chunk is received
                HttpContent chunk = (HttpContent) msg;
                // SECURITY (#3077): cap the body as it streams (covers chunked transfer / a lying Content-Length).
                uploadBytesSeen += chunk.content().readableBytes();
                if (maxUploadRequestBytes > 0 && uploadBytesSeen > maxUploadRequestBytes) {
                    System.err.println("SECURITY: upload refused (413) mid-stream user=" + uploadUser + " bytes=" + uploadBytesSeen);
                    sec("upload_too_large", "mid-stream bytes=" + uploadBytesSeen, 413);
                    uploadRejectStatus = HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE;
                    responseContent.append("\r\nUPLOAD ERROR: request exceeds maxuploadrequestmb\r\n");
                    writeResponse(ctx.channel());
                    ctx.channel().close();
                    reset();
                    return;
                }
                try {
                    decoder.offer(chunk);
                } catch (ErrorDataDecoderException e1) {
                    e1.printStackTrace();
                    responseContent.append(e1.getMessage());
                    writeResponse(ctx.channel());
                    ctx.channel().close();
                    return;
                }
                responseContent.append('o');
                // example of reading chunk by chunk (minimize memory usage due to
                // Factory)
                readHttpDataChunkByChunk();
                // example of reading only if at the end
                if (chunk instanceof LastHttpContent) {
                    writeResponse(ctx.channel());
                    readingChunks = false;

                    reset();
                }
            }
        } else {
            writeResponse(ctx.channel());
        }
    }

    private void reset() {
        // destroy the decoder to release all resources
        if (decoder != null) {
            try {
                decoder.destroy();
            } catch (IllegalReferenceCountException e) {
                //Hidden exception that can happen if already released
            }finally {
                decoder = null;
                request = null;
            }
        }
    }

    /**
     * Example of reading request by chunk and getting values from chunk to chunk
     */
    private void readHttpDataChunkByChunk() {
        try {
            while (decoder.hasNext()) {
                InterfaceHttpData data = decoder.next();
                if (data != null) {
                    try {
                        // new value
                        writeHttpData(data );
                    } finally {
                        data.release();
                    }
                }
            }
        } catch (EndOfDataDecoderException e1) {
            // end
            responseContent.append("\r\n\r\nEND OF CONTENT CHUNK BY CHUNK\r\n\r\n");
        }
    }

    private void writeHttpData(InterfaceHttpData data) {

        Appendage app = new Appendage();
        String appendage = app.getAppendage();
        String appendageRW = app.getAppendageRW();

        if (data.getHttpDataType() == HttpDataType.Attribute) {
            Attribute attribute = (Attribute) data;
            String value;
            try {
                value = attribute.getValue();
                formData.put(attribute.getName(),value);
                if ("targetFolder".equals(attribute.getName())) {
                    System.out.println("[FOLDER UPLOAD] Received targetFolder: " + value);
                }
            } catch (IOException e1) {
                // Error while reading data from File, only print name and error
                e1.printStackTrace();
                responseContent.append("\r\nBODY Attribute: " + attribute.getHttpDataType().name() + ": "
                        + attribute.getName() + " Error while reading value: " + e1.getMessage() + "\r\n");
                return;
            }
            if (value.length() > 100) {
                responseContent.append("\r\nBODY Attribute: " + attribute.getHttpDataType().name() + ": "
                        + attribute.getName() + " data too long\r\n");
            } else {
                responseContent.append("\r\nBODY Attribute: " + attribute.getHttpDataType().name() + ": "
                        + attribute + "\r\n");
            }
        } else {
            responseContent.append("\r\nBODY FileUpload: " + data.getHttpDataType().name() + ": " + data
                    + "\r\n");
            if (data.getHttpDataType() == HttpDataType.FileUpload) {
                FileUpload fileUpload = (FileUpload) data;
                if (fileUpload.isCompleted()) {
                    if (fileUpload.length() < 10000) {
                        responseContent.append("\tContent of file\r\n");
                        try {
                            responseContent.append(fileUpload.getString(fileUpload.getCharset()));
                        } catch (IOException e1) {
                            // do nothing for the example
                            e1.printStackTrace();
                        }
                        responseContent.append("\r\n");
                    } else {
                        responseContent.append("\tFile too long to be printed out:" + fileUpload.length() + "\r\n");
                    }
                    // fileUpload.isInMemory();// tells if the file is in Memory
                    // or on File
                    boolean isChunked = formData.containsKey("dzchunkindex");
                    File dest = null;
                    File uploadDir = new File(appendage + "../rtserver/incoming");

                    // Check for targetFolder from folder upload feature
                    String targetFolder = formData.get("targetFolder");
                    // Sanitize targetFolder: strip newlines (prevents Properties injection)
                    // and reject path traversal (defense-in-depth; ProcessorService also validates)
                    if (targetFolder != null) {
                        targetFolder = targetFolder.replace("\n", "").replace("\r", "");
                        if (targetFolder.contains("..")) {
                            System.err.println("SECURITY: targetFolder contains path traversal: " + targetFolder);
                            sec("path_traversal", "targetFolder=" + targetFolder, 400);
                            targetFolder = null;
                        }
                    }
                    // SECURITY (#3732): enforce the folder ACL on WRITE. Before this, any session could
                    // drop files into a folder whose .acl.hivebot denied it (ProcessorService only checked
                    // that the folder is under a scan root, and the .meta doesn't record the uploader).
                    if (targetFolder != null && !targetFolder.isEmpty()) {
                        String decodedTarget = targetFolder;
                        try { decodedTarget = java.net.URLDecoder.decode(targetFolder, "UTF-8"); } catch (Exception ex) { }
                        boolean uploaderIsAdmin = false;
                        try {
                            utils.User u = (uploadUser != null) ? utils.UserCollection.getInstance().getUsersByName(uploadUser) : null;
                            uploaderIsAdmin = (u != null && "admin".equals(u.getRole()));
                        } catch (Exception ex) { }
                        if (!javaapplication1.WebServer.folderAclAllows(decodedTarget, uploadUser, uploaderIsAdmin, 'w')) {
                            System.err.println("SECURITY: upload refused, no write permission on targetFolder for user="
                                    + uploadUser + " folder=" + decodedTarget);
                            sec("acl_denied", "write denied: " + decodedTarget, 403);
                            responseContent.append("\r\nSECURITY ERROR: no write permission for the target folder\r\n");
                            uploadForbidden = true;
                            return;
                        }
                    }

                    if(isChunked) {
                        Integer chunkIndex = Integer.parseInt(formData.get("dzchunkindex")) + 1;
                        String chunkTotal = formData.get("dztotalchunkcount");
                        String safeFilename = sanitizeFilename(fileUpload.getFilename());
                        dest = new File(uploadDir, "upload." + safeFilename + "." + chunkTotal + "." + chunkIndex + ".p");
                        System.out.println("incoming Chunked getFileName () (netty): " + fileUpload.getFilename());
                        System.out.println("incoming Chunked sanitized filename: " + safeFilename);
                    } else {
                        String safeFilename = sanitizeFilename(fileUpload.getName());
                        // If targetFolder is provided, create a .meta file with the target path
                        // This works for both .b files (complete uploads) and .p files (chunked uploads)
                        if (targetFolder != null && !targetFolder.isEmpty()) {
                            // Create metadata file with targetFolder info
                            // For .p files: write meta for the base filename (without chunk info)
                            // Pattern: upload.filename.totalChunks.chunkIndex.p -> upload.filename.meta
                            String metaBaseName = safeFilename;
                            if (safeFilename.endsWith(".p")) {
                                // Extract base filename from chunk pattern: upload.name.totalChunks.chunkIndex.p
                                // We want: upload.name.meta
                                String[] parts = safeFilename.split("\\.");
                                if (parts.length >= 5) {
                                    // Rebuild: upload.name (skip totalChunks, chunkIndex, p)
                                    StringBuilder sb = new StringBuilder();
                                    for (int i = 0; i < parts.length - 3; i++) {
                                        if (i > 0) sb.append(".");
                                        sb.append(parts[i]);
                                    }
                                    metaBaseName = sb.toString() + ".meta";
                                } else {
                                    metaBaseName = safeFilename + ".meta";
                                }
                            } else {
                                metaBaseName = safeFilename + ".meta";
                            }
                            try {
                                File metaFile = new File(uploadDir, metaBaseName);
                                // Only create if doesn't exist (first chunk creates it)
                                if (!metaFile.exists()) {
                                    java.io.FileWriter fw = new java.io.FileWriter(metaFile);
                                    fw.write("targetFolder=" + targetFolder + "\n");
                                    fw.close();
                                    System.out.println("Created metadata file: " + metaFile.getAbsolutePath());
                                }
                            } catch (Exception e) {
                                System.err.println("Failed to create metadata file: " + e.getMessage());
                            }
                        }
                        dest = new File(uploadDir, safeFilename);
                        System.out.println("incoming getFileName () (netty): " + fileUpload.getFilename());
                        System.out.println("incoming sanitized filename: " + safeFilename);
                    }

                    // SECURITY (#3077): optional per-file total across chunks (maxuploadfilemb; 0 = off).
                    // Chunks are named upload.<name>.<total>.<idx>.p: sum the parts already received.
                    if (maxUploadFileBytes > 0 && dest != null && dest.getName().endsWith(".p")) {
                        String dn = dest.getName();
                        int cut = dn.lastIndexOf('.', dn.length() - 3);      // strip "<idx>.p"
                        String prefix = (cut > 0) ? dn.substring(0, cut + 1) : dn;
                        long total = fileUpload.length();
                        File[] parts = uploadDir.listFiles();
                        if (parts != null) for (File f : parts) if (f.getName().startsWith(prefix) && f.getName().endsWith(".p")) total += f.length();
                        if (total > maxUploadFileBytes) {
                            System.err.println("SECURITY: upload refused (413) file total " + total + " > maxuploadfilemb for user=" + uploadUser);
                            sec("upload_too_large", "file total " + total + " > maxuploadfilemb", 413);
                            if (parts != null) for (File f : parts) if (f.getName().startsWith(prefix) && f.getName().endsWith(".p")) f.delete();
                            responseContent.append("\r\nUPLOAD ERROR: file exceeds maxuploadfilemb\r\n");
                            uploadRejectStatus = HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE;
                            return;
                        }
                    }
                    // Validate the destination path is within the upload directory
                    if (!isPathSafe(uploadDir, dest)) {
                        System.err.println("SECURITY: Path traversal attempt blocked for: " + fileUpload.getFilename());
                        sec("path_traversal", "filename=" + fileUpload.getFilename(), 400);
                        responseContent.append("\r\nSECURITY ERROR: Invalid filename rejected\r\n");
                        return;
                    }

                    try {
                        fileUpload.renameTo(dest);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }// enable to move into another
                    // File dest
                    //decoder.removeFileUploadFromClean(fileUpload); //remove
                    // the File of to delete file
                } else {
                    responseContent.append("\tFile to be continued but should not!\r\n");
                }
            }
        }
    }

    // Decide the Access-Control-Allow-Origin value for a response.
    //
    // SECURITY: With Access-Control-Allow-Credentials: true (which we set so
    // cookie-based auth works for cross-origin uploads from the UI), blindly
    // reflecting any request Origin is equivalent to `Allow-Origin: *` and
    // lets any website make authenticated cross-origin uploads. So we only
    // mirror allowlisted origins:
    //   1. Same host as the server (Host header matches Origin host[:port])
    //   2. Same hostname, different port (UI on 8081 → Netty on 8087)
    //   3. Well-known local dev origins (Vite 5173, localhost 8081, 127.0.0.1)
    // For non-browser clients (no Origin header) we fall back to a same-Host
    // mirror, which keeps curl/CLI working without opening CORS to arbitrary sites.
    private static String computeAllowedOrigin(HttpRequest request) {
        if (request == null) return "*";
        String reqOrigin = request.headers().get("Origin");
        String reqHost = request.headers().get("Host");
        if (reqOrigin != null && !reqOrigin.isEmpty()) {
            String originHostPort = reqOrigin.replaceFirst("^https?://", "");
            // Same host as the server (e.g., demo3.hivebot.cc)
            if (reqHost != null && originHostPort.equals(reqHost)) {
                return reqOrigin;
            }
            // Same hostname, different port (UI on 8081 → Netty on 8087)
            if (reqHost != null && reqHost.contains(":")) {
                String hostname = reqHost.substring(0, reqHost.indexOf(':'));
                if (originHostPort.startsWith(hostname + ":") || originHostPort.equals(hostname)) {
                    return reqOrigin;
                }
            }
            // Well-known local dev origins
            if (reqOrigin.equals("http://localhost:5173")
                    || reqOrigin.equals("http://localhost:8081")
                    || reqOrigin.equals("http://127.0.0.1:8081")
                    || reqOrigin.equals("https://localhost:8081")) {
                return reqOrigin;
            }
        }
        // No Origin header (curl, CLI) — fall back to same-Host mirror
        if (reqHost != null && !reqHost.isEmpty()) {
            return "http://" + reqHost;
        }
        return "*";
    }

    private void writeResponse(Channel channel) {
        
        
        System.out.println("********************************");
        System.out.println("*********** writeResponse ******");
        System.out.println("********************************");        
        
        // Convert the response content to a ChannelBuffer.
        ByteBuf buf = copiedBuffer(responseContent.toString(), CharsetUtil.UTF_8);
        responseContent.setLength(0);

        // Decide whether to close the connection or not.
        boolean close = HttpHeaders.Values.CLOSE.equalsIgnoreCase(request.headers().get(CONNECTION))
                || request.getProtocolVersion().equals(HttpVersion.HTTP_1_0)
                && !HttpHeaders.Values.KEEP_ALIVE.equalsIgnoreCase(request.headers().get(CONNECTION));

        // Build the response object.
        FullHttpResponse response = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, uploadRejectStatus != null ? uploadRejectStatus
                        : (uploadForbidden ? HttpResponseStatus.FORBIDDEN : HttpResponseStatus.OK), buf); // #3732, #3077
        response.headers().set(CONTENT_TYPE, "text/plain; charset=UTF-8");
        // Use the same allowlist logic as channelRead0() — mirror only
        // same-host + known dev origins with Allow-Credentials:true to prevent
        // CSRF via credentialed cross-origin uploads.
        String respOrigin = computeAllowedOrigin(request);
        response.headers().set(HttpHeaders.Names.ACCESS_CONTROL_ALLOW_ORIGIN, respOrigin);
        response.headers().set(HttpHeaders.Names.ACCESS_CONTROL_ALLOW_METHODS, "POST, GET, PUT, OPTIONS, DELETE");
        response.headers().set(HttpHeaders.Names.ACCESS_CONTROL_ALLOW_HEADERS, "Cache-Control, X-Requested-With, Content-Type, Cookie");
        response.headers().set(HttpHeaders.Names.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
        if (!close) {
            // There's no need to add 'Content-Length' header
            // if this is the last response.
            response.headers().set(CONTENT_LENGTH, buf.readableBytes());
        }

        Set<Cookie> cookies;
        String value = request.headers().get(COOKIE);
        if (value == null) {
            cookies = Collections.emptySet();
        } else {
            cookies = CookieDecoder.decode(value);
        }
        if (!cookies.isEmpty()) {
            // Reset the cookies if necessary.
            for (Cookie cookie : cookies) {
                response.headers().add(SET_COOKIE, ServerCookieEncoder.encode(cookie));
            }
        }
        // Write the response.
        ChannelFuture future = channel.writeAndFlush(response);
        // Close the connection after the write operation is done if necessary.
        if (close) {
            future.addListener(ChannelFutureListener.CLOSE);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        logger.log(Level.WARNING, responseContent.toString(), cause);
        ctx.channel().close();
    }
}