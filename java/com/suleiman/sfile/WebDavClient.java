package com.suleiman.sfile;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * WebDAV client over raw sockets. Android's HttpURLConnection rejects the
 * PROPFIND/MKCOL/MOVE verbs, so the protocol is spoken directly: HTTP/1.1 with
 * Content-Length and chunked responses, Basic auth, HTTPS via SSLSocket.
 */
final class WebDavClient implements RemoteClient {

    private final RemoteStore.Conn conn;
    private final String scheme;
    private final String host;
    private final int port;
    private final String basePath;

    WebDavClient(RemoteStore.Conn conn) {
        this.conn = conn;
        String h = conn.host == null ? "" : conn.host.trim();
        String s = "http";
        int p = conn.port > 0 ? conn.port : 80;
        if (h.startsWith("https://")) { s = "https"; h = h.substring(8); p = 443; }
        else if (h.startsWith("http://")) { h = h.substring(7); }
        else if (p == 443) { s = "https"; }
        String path = "";
        int slash = h.indexOf('/');
        if (slash >= 0) {
            path = h.substring(slash);
            h = h.substring(0, slash);
        }
        if (h.contains(":")) {
            p = Integer.parseInt(h.substring(h.indexOf(':') + 1));
            h = h.substring(0, h.indexOf(':'));
        }
        this.scheme = s;
        this.host = h;
        this.port = p;
        if (!path.isEmpty() && !path.endsWith("/")) path = path + "/";
        this.basePath = path;
    }

    // ---- raw HTTP ------------------------------------------------------------

    private static class Resp {
        int code;
        Map<String, String> headers = new HashMap<>();
        InputStream body;      // may be null
        Socket socket;
    }

    /** One request per socket (Connection: close keeps the state machine simple). */
    private Resp request(String method, String path, Map<String, String> extraHeaders,
                         long bodyLength, InputStream bodyStream, byte[] bodyBytes) throws IOException {
        String p = path == null || path.isEmpty() ? "/" : path;
        if (!p.startsWith("/")) p = "/" + p;
        String fullPath = basePath + p.substring(1);
        if (fullPath.isEmpty()) fullPath = "/";
        else if (!fullPath.startsWith("/")) fullPath = "/" + fullPath;
        Socket sock;
        if ("https".equals(scheme)) {
            SSLSocket f = (SSLSocket) SSLSocketFactory.getDefault().createSocket();
            f.connect(new InetSocketAddress(host, port), 15000);
            f.startHandshake();
            sock = f;
        } else {
            sock = new Socket();
            sock.connect(new InetSocketAddress(host, port), 15000);
        }
        sock.setSoTimeout(30000);
        OutputStream out = new BufferedOutputStream(sock.getOutputStream());
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(fullPath.replace(" ", "%20")).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(host).append(port == 80 || port == 443 ? "" : ":" + port).append("\r\n");
        String auth = conn.anonymous ? "" : ((conn.user == null ? "" : conn.user) + ":" + (conn.password == null ? "" : conn.password));
        if (!auth.isEmpty() && !auth.equals(":")) {
            head.append("Authorization: Basic ").append(b64(auth.getBytes("UTF-8"))).append("\r\n");
        }
        head.append("User-Agent: Sfile/2.0\r\n");
        head.append("Connection: close\r\n");
        if (extraHeaders != null) for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
            head.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        if (bodyBytes != null) {
            head.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
        } else if (bodyStream != null) {
            head.append("Content-Length: ").append(bodyLength).append("\r\n");
        }
        head.append("\r\n");
        out.write(head.toString().getBytes("UTF-8"));
        out.flush();
        if (bodyBytes != null) {
            out.write(bodyBytes);
            out.flush();
        } else if (bodyStream != null) {
            byte[] buf = new byte[32 * 1024];
            long left = bodyLength;
            int n;
            while (left > 0 && (n = bodyStream.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
                out.write(buf, 0, n);
                left -= n;
            }
            out.flush();
            try { bodyStream.close(); } catch (IOException ignored) { }
        }
        // read the response
        Resp r = new Resp();
        r.socket = sock;
        BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
        String statusLine = readLine(in);
        if (statusLine == null || !statusLine.startsWith("HTTP/")) {
            try { sock.close(); } catch (IOException ignored) { }
            throw new IOException("Bad response from server: " + statusLine);
        }
        int sp1 = statusLine.indexOf(' ');
        int sp2 = statusLine.indexOf(' ', sp1 + 1);
        r.code = Integer.parseInt(statusLine.substring(sp1 + 1, sp2 < 0 ? statusLine.length() : sp2));
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int c = line.indexOf(':');
            if (c > 0) r.headers.put(line.substring(0, c).trim().toLowerCase(Locale.US), line.substring(c + 1).trim());
        }
        String te = r.headers.get("transfer-encoding");
        String cl = r.headers.get("content-length");
        if ("chunked".equalsIgnoreCase(te)) {
            r.body = new ChunkedStream(in);
        } else if (cl != null) {
            final long len;
            try { len = Long.parseLong(cl.trim()); } catch (NumberFormatException nfe) { throw new IllegalStateException("bad content-length", nfe); }
            r.body = new FixedStream(in, len);
        } else {
            r.body = in; // until EOF
        }
        return r;
    }

    /** Body stream of known length; reads past the end are treated as EOF. */
    private static class FixedStream extends InputStream {
        private final InputStream in;
        private long left;
        FixedStream(InputStream in, long len) { this.in = in; this.left = len; }
        @Override public int read() throws IOException {
            if (left <= 0) return -1;
            int v = in.read();
            if (v >= 0) left--;
            return v;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
    }

    /** Minimal chunked transfer decoding. */
    private static class ChunkedStream extends InputStream {
        private final InputStream in;
        private long chunkLeft = 0;
        private boolean done = false;
        ChunkedStream(InputStream in) { this.in = in; }
        private void nextChunk() throws IOException {
            if (done) return;
            String sizeLine = readLine(in);
            if (sizeLine == null) { done = true; return; }
            sizeLine = sizeLine.trim();
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
            long sz;
            try { sz = Long.parseLong(sizeLine, 16); } catch (NumberFormatException e) { done = true; return; }
            if (sz == 0) {
                // trailers until blank line
                String t;
                while ((t = readLine(in)) != null && !t.isEmpty()) { }
                done = true;
                return;
            }
            chunkLeft = sz;
        }
        @Override public int read() throws IOException {
            if (chunkLeft <= 0) { nextChunk(); if (done) return -1; }
            int v = in.read();
            if (v >= 0) chunkLeft--;
            return v;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (chunkLeft <= 0) { nextChunk(); if (done) return -1; }
            int n = in.read(b, off, (int) Math.min(len, chunkLeft));
            if (n > 0) chunkLeft -= n;
            return n;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
        }
        if (c < 0 && sb.length() == 0) return null;
        return sb.toString();
    }

    private static final char[] B64C = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private static String b64(byte[] b) {
        StringBuilder sb = new StringBuilder(((b.length + 2) / 3) * 4);
        for (int i = 0; i < b.length; i += 3) {
            int v = (b[i] & 0xFF) << 16 | ((i + 1 < b.length ? b[i + 1] & 0xFF : 0) << 8) | (i + 2 < b.length ? b[i + 2] & 0xFF : 0);
            sb.append(B64C[(v >> 18) & 63]).append(B64C[(v >> 12) & 63]);
            sb.append(i + 1 < b.length ? B64C[(v >> 6) & 63] : '=');
            sb.append(i + 2 < b.length ? B64C[v & 63] : '=');
        }
        return sb.toString();
    }

    private void closeQuietly(Resp r) {
        if (r == null) return;
        try { if (r.body != null) r.body.close(); } catch (IOException ignored) { }
        try { r.socket.close(); } catch (IOException ignored) { }
    }

    private String bodyText(Resp r) {
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            InputStream in = r.body;
            while (in != null && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    // ---- WebDAV verbs ----------------------------------------------------------

    private static final String PROPFIND_BODY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<D:propfind xmlns:D=\"DAV:\"><D:prop>" +
            "<D:displayname/><D:resourcetype/><D:getcontentlength/><D:getlastmodified/>" +
            "</D:prop></D:propfind>";

    @Override
    public List<Entry> list(String path) throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("Depth", "1");
        h.put("Content-Type", "application/xml");
        Resp r = request("PROPFIND", path == null || path.isEmpty() ? "/" : path, h, 0, null,
                PROPFIND_BODY.getBytes("UTF-8"));
        try {
            if (r.code == 401) throw new Exception("Authentication failed (401)");
            if (r.code == 404) throw new Exception("Folder not found (404)");
            if (r.code >= 300) throw new Exception("Server error " + r.code);
            List<Entry> out = parseMultistatus(r.body, path == null || path.isEmpty() ? "/" : path);
            return out;
        } finally {
            closeQuietly(r);
        }
    }

    private List<Entry> parseMultistatus(InputStream in, String parentPath) throws Exception {
        List<Entry> out = new ArrayList<>();
        XmlPullParser xp = Xml.newPullParser();
        xp.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        xp.setInput(in, null);
        String href = null, len = null, lm = null;
        boolean collection = false, inResp = false, inProp = false;
        int event = xp.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String name = xp.getName() == null ? "" : xp.getName().toLowerCase(Locale.US);
                if ("response".equals(name)) { inResp = true; href = null; len = null; lm = null; collection = false; }
                else if ("propstat".equals(name)) { inProp = true; }
                else if (inResp) {
                    if ("href".equals(name)) href = xp.nextText();
                    else if (inProp && "getcontentlength".equals(name)) len = xp.nextText();
                    else if (inProp && "getlastmodified".equals(name)) lm = xp.nextText();
                    else if (inProp && "collection".equals(name)) collection = true;
                }
            } else if (event == XmlPullParser.END_TAG) {
                String name = xp.getName() == null ? "" : xp.getName().toLowerCase(Locale.US);
                if ("response".equals(name)) {
                    inResp = false; inProp = false;
                    if (href != null) {
                        Entry e = entryFrom(href, len, lm, collection, parentPath);
                        if (e != null) out.add(e);
                    }
                }
            }
            event = xp.next();
        }
        return out;
    }

    private Entry entryFrom(String href, String len, String lm, boolean collection, String parentPath) {
        try {
            String path = href;
            int schemeIdx = path.indexOf("://");
            if (schemeIdx >= 0) {
                path = path.substring(schemeIdx + 3);
                path = path.substring(path.indexOf('/'));
            }
            path = urlDecode(path);
            String parent = parentPath == null || parentPath.isEmpty() ? "/" : parentPath;
            if (!parent.endsWith("/")) parent = parent + "/";
            String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            String name = trimmed.substring(trimmed.lastIndexOf('/') + 1);
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) return null;
            String parentTrim = parent.endsWith("/") ? parent.substring(0, parent.length() - 1) : parent;
            if (trimmed.equals(parentTrim)) return null; // the folder itself
            Entry e = new Entry();
            e.name = name;
            e.dir = collection || path.endsWith("/");
            e.path = trimmed;
            try { e.size = len == null ? 0 : Long.parseLong(len.trim()); } catch (Exception ignored) { }
            if (lm != null) {
                try {
                    SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
                    f.setTimeZone(TimeZone.getTimeZone("GMT"));
                    java.util.Date d = f.parse(lm.trim());
                    if (d != null) e.modified = d.getTime();
                } catch (Exception ignored) { }
            }
            return e;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String urlDecode(String s) {
        try { return java.net.URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    @Override
    public void download(String remotePath, File local, Progress p) throws Exception {
        Resp r = request("GET", remotePath, null, 0, null, null);
        try {
            if (r.code >= 300) throw new Exception("Download failed (" + r.code + ")");
            long total = -1;
            String cl = r.headers.get("content-length");
            if (cl != null) { try { total = Long.parseLong(cl.trim()); } catch (Exception ignored) { } }
            OutputStream out = new FileOutputStream(local);
            pump(r.body, out, total, p);
            out.flush(); out.close();
        } finally {
            closeQuietly(r);
        }
    }

    @Override
    public void upload(File local, String remotePath, Progress p) throws Exception {
        FileInputStream in = new FileInputStream(local);
        Resp r = request("PUT", remotePath, null, local.length(), in, null);
        try {
            if (r.code >= 300) throw new Exception("Upload failed (" + r.code + ")");
        } finally {
            closeQuietly(r);
        }
    }

    @Override
    public InputStream read(String remotePath) throws Exception {
        Resp r = request("GET", remotePath, null, 0, null, null);
        if (r.code >= 300) { closeQuietly(r); throw new Exception("Read failed (" + r.code + ")"); }
        return r.body;
    }

    @Override
    public OutputStream write(String remotePath) throws Exception {
        // Simple route: buffer in memory is avoided by rejecting this path in the UI;
        // the browser always uploads from files with known size.
        throw new Exception("Streamed upload not supported; use file upload");
    }

    private void pump(InputStream in, OutputStream out, long total, Progress p) throws Exception {
        byte[] buf = new byte[32 * 1024];
        long done = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            done += n;
            if (p != null) {
                p.onProgress(done, total);
                if (p.cancelled()) throw new Exception("Cancelled");
            }
        }
    }

    @Override
    public void mkdir(String path) throws Exception {
        Resp r = request("MKCOL", path, null, 0, null, null);
        int code = r.code;
        closeQuietly(r);
        if (code >= 300) throw new Exception("Create folder failed (" + code + ")");
    }

    @Override
    public void delete(String path) throws Exception {
        Resp r = request("DELETE", path, null, 0, null, null);
        int code = r.code;
        closeQuietly(r);
        if (code >= 300) throw new Exception("Delete failed (" + code + ")");
    }

    @Override
    public void rename(String from, String to) throws Exception {
        Map<String, String> h = new HashMap<>();
        String p = to == null || to.isEmpty() ? "/" : to;
        if (!p.startsWith("/")) p = "/" + p;
        String destPath = basePath + p.substring(1);
        if (destPath.isEmpty()) destPath = "/";
        else if (!destPath.startsWith("/")) destPath = "/" + destPath;
        h.put("Destination", scheme + "://" + host + (port == 80 || port == 443 ? "" : ":" + port) + destPath);
        h.put("Overwrite", "F");
        Resp r = request("MOVE", from, h, 0, null, null);
        int code = r.code;
        closeQuietly(r);
        if (code >= 300) throw new Exception("Rename failed (" + code + ")");
    }

    @Override
    public boolean test(StringBuilder err) {
        try {
            Map<String, String> h = new HashMap<>();
            h.put("Depth", "0");
            h.put("Content-Type", "application/xml");
            Resp r = request("PROPFIND", "/", h, 0, null, PROPFIND_BODY.getBytes("UTF-8"));
            int code = r.code;
            closeQuietly(r);
            if (code == 207 || code == 200) { err.append("Connected"); return true; }
            if (code == 401) { err.append("Authentication failed (401)"); return false; }
            err.append("Server replied " + code);
            return false;
        } catch (Throwable t) {
            err.append(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            return false;
        }
    }

    @Override
    public String typeLabel() { return "WebDAV"; }

    @Override
    public void close() { }
}
