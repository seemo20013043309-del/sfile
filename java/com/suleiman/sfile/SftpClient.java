package com.suleiman.sfile;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.SftpProgressMonitor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Vector;

/** SFTP client backed by JSch (password or private-key auth). */
final class SftpClient implements RemoteClient {

    private final RemoteStore.Conn conn;
    private JSch jsch;
    private Session session;
    private ChannelSftp ch;

    SftpClient(RemoteStore.Conn conn) {
        this.conn = conn;
        this.jsch = new JSch();
    }

    private void ensure() throws Exception {
        if (ch != null && ch.isConnected()) return;
        if (conn.keyPath != null && !conn.keyPath.isEmpty()) {
            File k = new File(conn.keyPath);
            if (k.isFile()) jsch.addIdentity(conn.keyPath);
        }
        int port = conn.port > 0 ? conn.port : 22;
        session = jsch.getSession(conn.anonymous || conn.user.isEmpty() ? "anonymous" : conn.user, conn.host, port);
        session.setPassword(conn.password == null ? "" : conn.password);
        // First-connection trust: we do not yet keep host keys. Documented tradeoff.
        session.setConfig("StrictHostKeyChecking", "no");
        session.setConfig("PreferredAuthentications", "publickey,password,keyboard-interactive");
        session.setTimeout(20000);
        session.connect(20000);
        ch = (ChannelSftp) session.openChannel("sftp");
        ch.connect(20000);
    }

    private String join(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) return "/";
        return path;
    }

    @Override
    public List<Entry> list(String path) throws Exception {
        ensure();
        String p = join(path);
        ch.cd(p);
        Vector<ChannelSftp.LsEntry> kids = ch.ls(".");
        List<Entry> out = new ArrayList<>();
        if (kids != null) {
            for (ChannelSftp.LsEntry k : kids) {
                String n = k.getFilename();
                if (".".equals(n) || "..".equals(n)) continue;
                Entry e = new Entry();
                e.name = n;
                e.dir = k.getAttrs().isDir();
                e.size = k.getAttrs().getSize();
                e.modified = ((long) k.getAttrs().getMTime()) * 1000L;
                e.path = ("/".equals(p) ? "" : p) + "/" + n;
                out.add(e);
            }
        }
        return out;
    }

    private SftpProgressMonitor mon(final Progress p, final long total) {
        return new SftpProgressMonitor() {
            long count = 0;
            @Override public void init(int op, String src, String dst, long max) { count = 0; }
            @Override public boolean count(long c) {
                count += c;
                if (p != null) {
                    p.onProgress(count, total > 0 ? total : -1);
                    return !p.cancelled();
                }
                return true;
            }
            @Override public void end() { }
        };
    }

    @Override
    public void download(String remotePath, File local, Progress p) throws Exception {
        ensure();
        long total = ch.lstat(remotePath).getSize();
        FileOutputStream out = new FileOutputStream(local);
        try { ch.get(remotePath, out, mon(p, total)); }
        finally { out.close(); }
    }

    @Override
    public void upload(File local, String remotePath, Progress p) throws Exception {
        ensure();
        FileInputStream in = new FileInputStream(local);
        try { ch.put(in, remotePath, mon(p, local.length())); }
        finally { in.close(); }
    }

    @Override
    public InputStream read(String remotePath) throws Exception {
        ensure();
        return ch.get(join(remotePath));
    }

    @Override
    public OutputStream write(String remotePath) throws Exception {
        ensure();
        return ch.put(join(remotePath));
    }

    @Override
    public void mkdir(String path) throws Exception {
        ensure();
        ch.mkdir(join(path));
    }

    @Override
    public void delete(String path) throws Exception {
        ensure();
        String p = join(path);
        try {
            ch.rm(p); // file (throws if dir)
        } catch (SftpException se) {
            // directory (possibly non-empty)
            ch.cd(p);
            Vector<ChannelSftp.LsEntry> kids = ch.ls(".");
            if (kids != null) {
                for (ChannelSftp.LsEntry k : kids) {
                    String n = k.getFilename();
                    if (".".equals(n) || "..".equals(n)) continue;
                    delete(("/".equals(p) ? "" : p) + "/" + n);
                }
            }
            ch.rmdir(p);
        }
    }

    @Override
    public void rename(String from, String to) throws Exception {
        ensure();
        ch.rename(join(from), join(to));
    }

    @Override
    public boolean test(StringBuilder err) {
        try {
            ensure();
            err.append("Connected: " + ch.pwd());
            return true;
        } catch (Throwable t) {
            err.append(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            close();
            return false;
        }
    }

    @Override
    public String typeLabel() { return "SFTP"; }

    @Override
    public void close() {
        try { if (ch != null) ch.disconnect(); } catch (Throwable ignored) { }
        try { if (session != null) session.disconnect(); } catch (Throwable ignored) { }
        ch = null; session = null;
    }
}
