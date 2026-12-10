package com.suleiman.sfile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * Tiny read-only HTTP file server: browse and download this phone's storage from a
 * browser on the same Wi-Fi. Every URL carries a random token so nothing is exposed
 * without it.
 */
public class HttpShareServer {

    private final File root;
    private final String token;
    private volatile int port;
    private volatile boolean running;
    private ServerSocket server;
    private Thread acceptThread;

    public HttpShareServer(File root, String token, int preferredPort) {
        this.root = root;
        this.token = token;
        this.port = preferredPort;
    }

    public int start() throws IOException {
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(preferredPort()), 16);
        server = ss;
        port = ss.getLocalPort();
        running = true;
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    final Socket s = ss.accept();
                    Thread t = new Thread(() -> serve(s));
                    t.setDaemon(true);
                    t.start();
                } catch (IOException e) {
                    if (running) {
                        // keep serving other requests
                    }
                }
            }
        }, "http-share-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return port;
    }

    private int preferredPort() {
        return port > 0 ? port : 8787;
    }

    public void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        server = null;
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        return port;
    }

    public String token() {
        return token;
    }

    public static String localIp() {
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a.isLoopbackAddress()) continue;
                    String h = a.getHostAddress();
                    if (h == null) continue;
                    if (h.contains(":")) {
                        if (fallback == null) fallback = h;
                    } else {
                        return h;
                    }
                }
            }
            if (fallback != null) return "[" + fallback + "]";
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }

    // ---------------------------------------------------------------- serving

    private void serve(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = new BufferedOutputStream(sock.getOutputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String target = parts[1];
            // drain headers
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) { /* ignore */ }
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                writeStatus(out, 405, "Method Not Allowed");
                return;
            }
            int q = target.indexOf('?');
            if (q >= 0) target = target.substring(0, q);
            target = URLDecoder.decode(target, "UTF-8");
            String prefix = "/" + token + "/";
            if (!target.startsWith(prefix)) {
                writeStatus(out, 404, "Not Found");
                return;
            }
            String rel = target.substring(prefix.length());
            File f = resolve(rel);
            if (f == null) {
                writeStatus(out, 404, "Not Found");
                return;
            }
            if (f.isDirectory()) {
                writeListing(out, f, rel, "HEAD".equals(method));
            } else {
                writeFile(out, f, "HEAD".equals(method));
            }
        } catch (Exception ignored) {
            // a broken connection is not worth surfacing
        }
    }

    private File resolve(String rel) throws IOException {
        String clean = rel;
        while (clean.startsWith("/")) clean = clean.substring(1);
        File f = clean.isEmpty() ? root : new File(root, clean);
        String canonRoot = root.getCanonicalPath();
        String canon = f.getCanonicalPath();
        if (!canon.equals(canonRoot) && !canon.startsWith(canonRoot + File.separator)) return null;
        return f.exists() ? f : null;
    }

    private String link(String rel, String name) throws IOException {
        StringBuilder sb = new StringBuilder("/").append(token).append("/");
        String full = rel.isEmpty() ? name : rel + "/" + name;
        String[] segs = full.split("/");
        for (int i = 0; i < segs.length; i++) {
            if (segs[i].isEmpty()) continue;
            if (i > 0) sb.append('/');
            sb.append(URLEncoder.encode(segs[i], "UTF-8").replace("+", "%20"));
        }
        return sb.toString();
    }

    private void writeListing(OutputStream out, File dir, String rel, boolean headOnly) throws IOException {
        File[] raw = dir.listFiles();
        List<File> items = new ArrayList<>();
        if (raw != null) Collections.addAll(items, raw);
        Collections.sort(items, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        StringBuilder html = new StringBuilder();
        html.append("<!doctype html><html><head><meta charset=utf-8>")
                .append("<meta name=viewport content='width=device-width,initial-scale=1'>")
                .append("<title>").append(esc(rel.isEmpty() ? "Storage" : rel)).append("</title>")
                .append("<style>body{font-family:system-ui,sans-serif;margin:0;padding:16px;background:#05081a;color:#dae6fc}")
                .append("a{color:#3e93ff;text-decoration:none}h2{font-size:18px;word-break:break-all;color:#dae6fc}")
                .append("table{width:100%;border-collapse:collapse}td{padding:10px 6px;border-bottom:1px solid #1c2b57}")
                .append(".s{color:#8da2c8;font-size:13px;text-align:right;white-space:nowrap}</style></head><body>");
        html.append("<h2>").append(esc(rel.isEmpty() ? "Storage" : "/" + rel)).append("</h2><table>");
        if (!rel.isEmpty()) {
            int slash = rel.lastIndexOf('/');
            String parent = slash > 0 ? rel.substring(0, slash) : "";
            html.append("<tr><td><a href=\"").append(link(parent, "..")).append("\">\u2B06 ..</a></td><td class=s></td></tr>")
                    .append("<tr><td><a href=\"../\">\u2191 Parent</a></td><td class=s></td></tr>");
        }
        for (File f : items) {
            String name = f.getName();
            String href = link(rel, name);
            if (f.isDirectory()) {
                html.append("<tr><td>\uD83D\uDCC1 <a href=\"").append(href).append("/\">").append(esc(name)).append("/</a></td>")
                        .append("<td class=s>dir</td></tr>");
            } else {
                html.append("<tr><td>\uD83D\uDCC4 <a href=\"").append(href).append("\">").append(esc(name)).append("</a></td>")
                        .append("<td class=s>").append(Mime.humanSize(f.length())).append("</td></tr>");
            }
        }
        html.append("</table><p class=s>Sfile \u2014 read-only share</p></body></html>");
        byte[] body = html.toString().getBytes("UTF-8");
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n");
        h.append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        out.write(h.toString().getBytes("UTF-8"));
        if (!headOnly) out.write(body);
        out.flush();
    }

    private void writeFile(OutputStream out, File f, boolean headOnly) throws IOException {
        String type = Mime.typeOf(f);
        String h = "HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\n" +
                "Content-Length: " + f.length() + "\r\n" +
                "Content-Disposition: inline; filename*=UTF-8''" + URLEncoder.encode(f.getName(), "UTF-8") + "\r\n" +
                "Connection: close\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        if (!headOnly) {
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
        out.flush();
    }

    private void writeStatus(OutputStream out, int code, String msg) throws IOException {
        String body = code + " " + msg;
        String h = "HTTP/1.1 " + code + " " + msg + "\r\nContent-Type: text/plain\r\nContent-Length: " +
                body.length() + "\r\nConnection: close\r\n\r\n" + body;
        out.write(h.getBytes("UTF-8"));
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) break;
        }
        if (c == -1 && sb.length() == 0) return null;
        return sb.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** Random short token used in every share URL. */
    public static String makeToken() {
        String alphabet = "abcdefghijkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        java.util.Random r = new java.util.Random();
        for (int i = 0; i < 8; i++) sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
        return sb.toString();
    }
}
