package com.suleiman.sfile;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * FTP client over raw sockets: passive mode, binary transfers, MLSD with a
 * UNIX ls parser fallback, anonymous or user/password login.
 */
final class FtpClient implements RemoteClient {

    private final RemoteStore.Conn conn;
    private Socket ctrl;
    private BufferedReader in;
    private BufferedWriter out;
    private volatile Progress progress;
    private boolean passive = true;

    FtpClient(RemoteStore.Conn conn) {
        this.conn = conn;
        this.passive = true;
    }

    // ---- control channel ----------------------------------------------------

    private void connectControl(int timeoutMs) throws IOException {
        int port = conn.port > 0 ? conn.port : 21;
        ctrl = new Socket();
        ctrl.connect(new InetSocketAddress(conn.host, port), timeoutMs);
        ctrl.setSoTimeout(30000);
        in = new BufferedReader(new InputStreamReader(ctrl.getInputStream(), "UTF-8"));
        out = new BufferedWriter(new OutputStreamWriter(ctrl.getOutputStream(), "UTF-8"));
        readReply(); // greeting
        if (conn.anonymous) {
            send("USER anonymous");
            String r = readReply();
            if (r.startsWith("3")) { send("PASS guest@localhost"); readReply(); }
        } else {
            send("USER " + conn.user);
            String r = readReply();
            if (r.startsWith("3")) {
                send("PASS " + conn.password);
                r = readReply();
            }
            if (!r.startsWith("2")) throw new IOException("Login failed (server said " + r + ")");
        }
        send("TYPE I");
        readReply();
    }

    private void send(String cmd) throws IOException {
        out.write(cmd + "\r\n");
        out.flush();
    }

    private String readReply() throws IOException {
        String line = in.readLine();
        if (line == null) throw new IOException("Connection closed by server");
        while (line.length() >= 4 && line.charAt(3) == '-' ) {
            String cont = in.readLine();
            if (cont == null) break;
            line = cont;
        }
        return line;
    }

    private void check(String reply, String prefix) throws IOException {
        if (!reply.startsWith(prefix)) throw new IOException("Server said: " + reply);
    }

    // ---- data channel -------------------------------------------------------

    private Socket openData() throws IOException {
        if (passive) {
            send("PASV");
            String r = readReply();
            if (!r.startsWith("227")) throw new IOException("Passive mode refused: " + r);
            int open = r.lastIndexOf('('), close = r.lastIndexOf(')');
            if (open < 0 || close <= open) {
                // some servers omit parentheses
                open = r.indexOf("227") ;
                String digits = r.replaceAll("[^0-9,]", "");
                String[] p = digits.split(",");
                if (p.length < 6) throw new IOException("Bad PASV reply: " + r);
                return dataSocket(addr(p), port(p));
            }
            String[] p = r.substring(open + 1, close).split(",");
            if (p.length < 6) throw new IOException("Bad PASV reply: " + r);
            return dataSocket(addr(p), port(p));
        }
        // active mode: we listen, then tell the server where to call
        ServerSocket ss = new ServerSocket(0, 1);
        byte[] ip = InetAddress.getLocalHost().getAddress();
        int port = ss.getLocalPort();
        send("PORT " + (ip[0] & 0xFF) + "," + (ip[1] & 0xFF) + "," + (ip[2] & 0xFF) + "," + (ip[3] & 0xFF)
                + "," + (port >> 8) + "," + (port & 0xFF));
        String r = readReply();
        if (!r.startsWith("200")) { try { ss.close(); } catch (IOException ignored) { } throw new IOException("Active mode refused: " + r); }
        final ServerSocket fss = ss;
        try {
            ss.setSoTimeout(30000);
            return ss.accept(); // caller closes ss via the socket wrapper below
        } catch (IOException e) {
            try { ss.close(); } catch (IOException ignored) { }
            throw e;
        } finally {
            // keep ss open until transfer done; close happens in closeQuietly(ss)
            // store for transfer end
            activeListener = fss;
        }
    }

    private ServerSocket activeListener;

    private byte[] addr(String[] p) throws IOException {
        return new byte[]{ (byte) (Integer.parseInt(p[0]) ), (byte) Integer.parseInt(p[1]),
                (byte) Integer.parseInt(p[2]), (byte) Integer.parseInt(p[3]) };
    }

    private int port(String[] p) {
        return Integer.parseInt(p[4]) * 256 + Integer.parseInt(p[5]);
    }

    private Socket dataSocket(byte[] ip, int port) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(InetAddress.getByAddress(ip), port), 20000);
        s.setSoTimeout(60000);
        return s;
    }

    private static void closeQuietly(java.io.Closeable c) {
        try { if (c != null) c.close(); } catch (IOException ignored) { }
    }

    // ---- listing ------------------------------------------------------------

    @Override
    public List<Entry> list(String path) throws Exception {
        if (ctrl == null) connectControl(15000);
        String cwd = norm(path);
        List<Entry> out = new ArrayList<>();
        Socket data = null;
        try {
            if (!cwd.isEmpty() && !"/".equals(cwd)) {
                send("CWD " + cwd);
                String r = readReply();
                if (!r.startsWith("2")) throw new IOException("Cannot open folder " + cwd + " (" + r + ")");
            }
            // try MLSD first (machine readable)
            data = openData();
            send("MLSD");
            String r = readReply();
            if (r.startsWith("1")) {
                parseMlsd(in2(data), out);
                finishTransfer(r);
            } else {
                closeQuietly(data); data = null;
                data = openData();
                send("LIST -a");
                r = readReply();
                if (!r.startsWith("1")) throw new IOException("Listing refused: " + r);
                parseList(in2(data), out);
                finishTransfer(r);
            }
        } finally {
            closeQuietly(data);
        }
        for (Entry e : out) {
            if (e.path.isEmpty()) e.path = (cwd.isEmpty() || "/".equals(cwd) ? "/" : cwd) + "/" + e.name;
        }
        return out;
    }

    private void finishTransfer(String firstReply) throws IOException {
        String r = firstReply.startsWith("1") ? readReply() : firstReply;
        if (!r.startsWith("2")) throw new IOException("Transfer failed: " + r);
    }

    private BufferedReader in2(Socket s) throws IOException {
        return new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
    }

    private void parseMlsd(BufferedReader r, List<Entry> out) throws IOException {
        SimpleDateFormat iso = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
        String line;
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            int split = line.lastIndexOf("; ");
            if (split < 0) continue;
            String facts = line.substring(0, split);
            String name = line.substring(split + 2).trim();
            Entry e = new Entry();
            e.name = unquote(name);
            if (e.name.isEmpty() || ".".equals(e.name) || "..".equals(e.name)) continue;
            for (String f : facts.split(";")) {
                String[] kv = f.split("=", 2);
                if (kv.length < 2) continue;
                String k = kv[0].toLowerCase(Locale.US), v = kv[1];
                if ("type".equals(k)) e.dir = "dir".equalsIgnoreCase(v);
                else if ("size".equals(k)) { try { e.size = Long.parseLong(v); } catch (NumberFormatException ignored) { } }
                else if ("modify".equals(k)) { try { Date d = iso.parse(v); if (d != null) e.modified = d.getTime(); } catch (Exception ignored) { } }
            }
            out.add(e);
        }
    }

    /** Classic UNIX ls -l parser with a Windows-IIS fallback per line. */
    private void parseList(BufferedReader r, List<Entry> out) throws IOException {
        SimpleDateFormat unix = new SimpleDateFormat("MMM d HH:mm", Locale.US);
        SimpleDateFormat unix2 = new SimpleDateFormat("MMM d yyyy", Locale.US);
        String line;
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("total ")) continue;
            Entry e = parseUnixLine(line, unix, unix2);
            if (e == null) e = parseWinLine(line);
            if (e != null && !e.name.isEmpty() && !".".equals(e.name) && !"..".equals(e.name)) out.add(e);
        }
    }

    private Entry parseUnixLine(String line, SimpleDateFormat f1, SimpleDateFormat f2) {
        try {
            String[] t = line.split("\\s+", 9);
            if (t.length < 9) return null;
            String perms = t[0];
            if (perms.length() < 10) return null;
            Entry e = new Entry();
            e.dir = perms.charAt(0) == 'd';
            String sizeTok = t[4];
            try { e.size = Long.parseLong(sizeTok); } catch (NumberFormatException nfe) { return null; }
            String dateStr = t[5] + " " + t[6] + " " + t[7];
            try { Date d = f1.parse(dateStr); if (d != null) { e.modified = d.getTime();
                // ls shows HH:mm for recent files: roll into the current year
                java.util.Calendar cal = java.util.Calendar.getInstance();
                if (t[7].contains(":")) { int y = cal.get(java.util.Calendar.YEAR); cal.setTime(d); cal.set(java.util.Calendar.YEAR, y); e.modified = cal.getTime().getTime(); }
            } } catch (Exception ignored) {
                try { Date d = f2.parse(dateStr); if (d != null) e.modified = d.getTime(); } catch (Exception ignored2) { }
            }
            e.name = unquote(t[8]);
            // names with spaces: glue the rest back
            if (line.length() > line.indexOf(t[8], line.indexOf(t[7]) + t[7].length())) {
                int idx = line.indexOf(t[8], line.indexOf(t[7]) + t[7].length());
                if (idx > 0) e.name = unquote(line.substring(idx).trim());
            }
            return e;
        } catch (Throwable t) {
            return null;
        }
    }

    private Entry parseWinLine(String line) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^(\\d{2}-\\d{2}-\\d{2,4})\\s+(\\d{2}:\\d{2}(:\\d{2})?)\\s+(AM|PM|am|pm)?\\s*(<DIR>)\\s+(.*)$")
                    .matcher(line);
            if (m.matches()) {
                Entry e = new Entry();
                e.dir = true;
                e.name = unquote(m.group(6).trim());
                return e;
            }
            java.util.regex.Matcher m2 = java.util.regex.Pattern
                    .compile("^(\\d{2}-\\d{2}-\\d{2,4})\\s+(\\d{2}:\\d{2}(:\\d{2})?)\\s+(AM|PM|am|pm)?\\s+(\\d+)\\s+(.*)$")
                    .matcher(line);
            if (m2.matches()) {
                Entry e = new Entry();
                e.size = Long.parseLong(m2.group(5));
                e.name = unquote(m2.group(6).trim());
                return e;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private String unquote(String s) {
        if (s == null) return "";
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length() - 1);
        return s;
    }

    // ---- transfers ----------------------------------------------------------

    @Override
    public void download(String remotePath, File local, Progress p) throws Exception {
        if (ctrl == null) connectControl(15000);
        progress = p;
        Socket data = null;
        try {
            data = openData();
            send("RETR " + remotePath);
            String r = readReply();
            if (!r.startsWith("1")) throw new IOException("Download refused: " + r);
            OutputStream fout = new FileOutputStream(local);
            pump(data.getInputStream(), fout, local.length() > 0 ? 0 : 0, p, null);
            fout.flush(); closeQuietly(fout);
            finishTransfer(r);
        } finally {
            closeQuietly(data);
            closeQuietly(activeListener); activeListener = null;
        }
    }

    @Override
    public void upload(File local, String remotePath, Progress p) throws Exception {
        if (ctrl == null) connectControl(15000);
        progress = p;
        Socket data = null;
        try {
            data = openData();
            send("STOR " + remotePath);
            String r = readReply();
            if (!r.startsWith("1")) throw new IOException("Upload refused: " + r);
            java.io.FileInputStream fin = new java.io.FileInputStream(local);
            pump(fin, data.getOutputStream(), local.length(), p, null);
            closeQuietly(fin);
            closeQuietly(data); data = null; // EOF tells the server the file is complete
            finishTransfer(r);
        } finally {
            closeQuietly(data);
            closeQuietly(activeListener); activeListener = null;
        }
    }

    @Override
    public InputStream read(String remotePath) throws Exception {
        if (ctrl == null) connectControl(15000);
        Socket data = openData();
        send("RETR " + remotePath);
        String r = readReply();
        if (!r.startsWith("1")) { closeQuietly(data); throw new IOException("Read refused: " + r); }
        return data.getInputStream(); // caller closes; control reply drained lazily is acceptable for streams
    }

    @Override
    public OutputStream write(String remotePath) throws Exception {
        if (ctrl == null) connectControl(15000);
        Socket data = openData();
        send("STOR " + remotePath);
        String r = readReply();
        if (!r.startsWith("1")) { closeQuietly(data); throw new IOException("Write refused: " + r); }
        return data.getOutputStream();
    }

    /** Copy up to max bytes between streams with progress; total<0 means unknown. */
    private void pump(InputStream src, OutputStream dst, long total, Progress p, byte[] unused) throws IOException {
        byte[] buf = new byte[32 * 1024];
        long done = 0;
        int n;
        while ((n = src.read(buf)) > 0) {
            dst.write(buf, 0, n);
            done += n;
            if (p != null) {
                p.onProgress(done, total > 0 ? total : -1);
                if (p.cancelled()) throw new IOException("Cancelled");
            }
        }
    }

    // ---- mutations ----------------------------------------------------------

    @Override
    public void mkdir(String path) throws Exception {
        if (ctrl == null) connectControl(15000);
        send("MKD " + path);
        String r = readReply();
        if (!r.startsWith("2")) throw new IOException("Create folder failed: " + r);
    }

    @Override
    public void delete(String path) throws Exception {
        if (ctrl == null) connectControl(15000);
        // try file first
        send("DELE " + path);
        String r = readReply();
        if (r.startsWith("2")) return;
        // maybe a directory: try RMD, and empty its children first if needed
        send("RMD " + path);
        r = readReply();
        if (r.startsWith("2")) return;
        // non-empty dir: recurse manually
        List<Entry> kids = list(path);
        for (Entry k : kids) {
            String child = (path.endsWith("/") ? path : path + "/") + k.name;
            delete(child);
        }
        send("RMD " + path);
        r = readReply();
        if (!r.startsWith("2")) throw new IOException("Delete failed: " + r);
    }

    @Override
    public void rename(String from, String to) throws Exception {
        if (ctrl == null) connectControl(15000);
        send("RNFR " + from);
        String r = readReply();
        if (!r.startsWith("3")) throw new IOException("Rename refused: " + r);
        send("RNTO " + to);
        r = readReply();
        if (!r.startsWith("2")) throw new IOException("Rename failed: " + r);
    }

    // ---- misc ---------------------------------------------------------------

    @Override
    public boolean test(StringBuilder err) {
        try {
            connectControl(12000);
            send("PWD");
            String r = readReply();
            err.append(r.startsWith("2") ? "Connected" : "Server replied " + r);
            return r.startsWith("2");
        } catch (Throwable t) {
            err.append(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            return false;
        }
    }

    @Override
    public String typeLabel() { return "FTP"; }

    @Override
    public void close() {
        try { if (out != null) { send("QUIT"); } } catch (Throwable ignored) { }
        closeQuietly(ctrl);
        ctrl = null;
    }

    private String norm(String p) {
        if (p == null || p.isEmpty() || "/".equals(p)) return "";
        return p;
    }
}
