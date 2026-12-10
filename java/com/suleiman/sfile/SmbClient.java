package com.suleiman.sfile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * SMB2/SMB3 client backed by jcifs (codelibs fork). Credentials go through an
 * NTLM authenticator built from the saved connection.
 */
final class SmbClient implements RemoteClient {

    private final RemoteStore.Conn conn;
    private jcifs.CIFSContext ctx;

    SmbClient(RemoteStore.Conn conn) {
        this.conn = conn;
    }

    private synchronized jcifs.CIFSContext ctx() throws Exception {
        if (ctx != null) return ctx;
        java.util.Properties props = new java.util.Properties();
        // Prefer modern dialects; disable legacy SMB1 unless nothing else works.
        props.setProperty("jcifs.smb.client.minVersion", "SMB202");
        props.setProperty("jcifs.smb.client.maxVersion", "SMB311");
        props.setProperty("jcifs.smb.useDfs", "false");
        jcifs.CIFSContext base = new jcifs.context.BaseContext(new jcifs.config.PropertyConfiguration(props));
        if (conn.anonymous || (conn.user == null || conn.user.isEmpty())) {
            ctx = base.withAnonymousCredentials();
        } else {
            String domain = "";
            String user = conn.user;
            int at = user.indexOf('@');
            int bs = user.indexOf('\\');
            if (bs >= 0) { domain = user.substring(0, bs); user = user.substring(bs + 1); }
            else if (at >= 0) { domain = user.substring(at + 1); user = user.substring(0, at); }
            ctx = base.withCredentials(new jcifs.smb.NtlmPasswordAuthenticator(domain, user, conn.password));
        }
        return ctx;
    }

    private String smbUrl(String path) {
        String p = path == null ? "" : path;
        while (p.startsWith("/")) p = p.substring(1);
        int port = conn.port > 0 ? conn.port : 445;
        String host = conn.host.contains(":") ? "[" + conn.host + "]" : conn.host;
        return "smb://" + host + ":" + port + "/" + p;
    }

    @Override
    public List<Entry> list(String path) throws Exception {
        String p = path == null || path.isEmpty() ? "" : path;
        String url = smbUrl(p);
        if (!url.endsWith("/")) url = url + "/";
        jcifs.smb.SmbFile dir = new jcifs.smb.SmbFile(url, ctx());
        jcifs.smb.SmbFile[] kids = dir.listFiles();
        List<Entry> out = new ArrayList<>();
        if (kids != null) {
            for (jcifs.smb.SmbFile k : kids) {
                Entry e = new Entry();
                e.name = k.getName();
                if (e.name.endsWith("/")) e.name = e.name.substring(0, e.name.length() - 1);
                e.name = e.name.substring(e.name.lastIndexOf('/') + 1);
                if (e.name.isEmpty()) continue;
                e.dir = k.isDirectory();
                e.size = k.length();
                e.modified = k.getLastModified();
                e.path = k.getPath();
                if (e.path.endsWith("/") && e.path.length() > 1) e.path = e.path.substring(0, e.path.length() - 1);
                out.add(e);
            }
        }
        return out;
    }

    @Override
    public void download(String remotePath, File local, Progress p) throws Exception {
        jcifs.smb.SmbFile f = new jcifs.smb.SmbFile(smbUrl(remotePath), ctx());
        InputStream in = f.getInputStream();
        FileOutputStream out = new FileOutputStream(local);
        pump(in, out, f.length(), p);
        out.flush(); out.close(); in.close();
    }

    @Override
    public void upload(File local, String remotePath, Progress p) throws Exception {
        jcifs.smb.SmbFile f = new jcifs.smb.SmbFile(smbUrl(remotePath), ctx());
        OutputStream out = f.getOutputStream();
        InputStream in = new FileInputStream(local);
        pump(in, out, local.length(), p);
        out.flush(); out.close(); in.close();
    }

    @Override
    public InputStream read(String remotePath) throws Exception {
        jcifs.smb.SmbFile f = new jcifs.smb.SmbFile(smbUrl(remotePath), ctx());
        return f.getInputStream();
    }

    @Override
    public OutputStream write(String remotePath) throws Exception {
        jcifs.smb.SmbFile f = new jcifs.smb.SmbFile(smbUrl(remotePath), ctx());
        return f.getOutputStream();
    }

    private void pump(InputStream in, OutputStream out, long total, Progress p) throws Exception {
        byte[] buf = new byte[32 * 1024];
        long done = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            done += n;
            if (p != null) {
                p.onProgress(done, total > 0 ? total : -1);
                if (p.cancelled()) throw new Exception("Cancelled");
            }
        }
    }

    @Override
    public void mkdir(String path) throws Exception {
        jcifs.smb.SmbFile f = new jcifs.smb.SmbFile(smbUrl(path) + "/", ctx());
        f.mkdir();
    }

    @Override
    public void delete(String path) throws Exception {
        jcifs.smb.SmbFile f = new jcifs.smb.SmbFile(smbUrl(path) + "/", ctx());
        // SmbFile.delete() recurses into directories
        if (f.exists() && f.isDirectory()) f.delete();
        else new jcifs.smb.SmbFile(smbUrl(path), ctx()).delete();
    }

    @Override
    public void rename(String from, String to) throws Exception {
        jcifs.smb.SmbFile src = new jcifs.smb.SmbFile(smbUrl(from) + "/", ctx());
        jcifs.smb.SmbFile dst;
        try {
            // directory rename needs trailing slashes on both
            dst = new jcifs.smb.SmbFile(smbUrl(to) + "/", ctx());
            src.renameTo(dst);
        } catch (Exception e) {
            src = new jcifs.smb.SmbFile(smbUrl(from), ctx());
            dst = new jcifs.smb.SmbFile(smbUrl(to), ctx());
            src.renameTo(dst);
        }
    }

    @Override
    public boolean test(StringBuilder err) {
        try {
            jcifs.smb.SmbFile root = new jcifs.smb.SmbFile(smbUrl("") , ctx());
            if (!smbUrl("").endsWith("/")) root = new jcifs.smb.SmbFile(smbUrl("") + "/", ctx());
            root.exists();
            err.append("Connected to " + conn.displayHost());
            return true;
        } catch (Throwable t) {
            err.append(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            return false;
        }
    }

    @Override
    public String typeLabel() { return "SMB"; }

    @Override
    public void close() { }
}
