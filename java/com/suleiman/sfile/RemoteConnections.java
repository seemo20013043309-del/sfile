package com.suleiman.sfile;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Creates connected remote sessions and discovers servers on the local Wi-Fi.
 * Each provider stays behind {@link RemoteClient}; the UI never sees a protocol.
 */
final class RemoteConnections {

    private RemoteConnections() { }

    static RemoteClient create(RemoteStore.Conn c) {
        if ("sftp".equals(c.type)) return new SftpClient(c);
        if ("webdav".equals(c.type)) return new WebDavClient(c);
        if ("smb".equals(c.type)) return new SmbClient(c);
        return new FtpClient(c);
    }

    static String label(String type) {
        if ("sftp".equals(type)) return "SFTP";
        if ("webdav".equals(type)) return "WebDAV";
        if ("smb".equals(type)) return "SMB";
        return "FTP";
    }

    /** One discovered service on the LAN. */
    static class Found {
        String ip = "";
        int port;
        String kind = "";
    }

    /** Result of a /24 scan. */
    static class ScanResult {
        List<Found> found = new ArrayList<>();
        int scanned = 0;
    }

    private static final int[] PORTS = {445, 21, 22, 80, 8080, 5005};
    private static final String[] KINDS = {"SMB", "FTP", "SFTP", "WebDAV", "WebDAV", "WebDAV"};

    /**
     * Scan the phone's /24 for machines answering on common file-service ports.
     * Concurrency keeps it to a few seconds; any failure is skipped, never fatal.
     */
    static ScanResult scanLocalNetwork() {
        ScanResult res = new ScanResult();
        String base = subnetBase();
        if (base == null) return res;
        final AtomicInteger done = new AtomicInteger();
        List<Found> hits = java.util.Collections.synchronizedList(new ArrayList<Found>());
        List<Thread> threads = new ArrayList<>();
        for (int i = 1; i <= 254; i++) {
            final String ip = base + i;
            Thread t = new Thread(() -> {
                for (int k = 0; k < PORTS.length; k++) {
                    if (portOpen(ip, PORTS[k], 250)) {
                        Found f = new Found();
                        f.ip = ip; f.port = PORTS[k]; f.kind = KINDS[k];
                        hits.add(f);
                        break; // first (highest-priority) open port is enough
                    }
                }
                done.incrementAndGet();
            }, "lan-scan");
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            try { t.join(4000); } catch (InterruptedException ignored) { }
        }
        res.scanned = done.get();
        res.found.addAll(hits);
        return res;
    }

    private static String subnetBase() {
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a.isLoopbackAddress() || a.getHostAddress().contains(":")) continue;
                    byte[] b = a.getAddress();
                    if (b.length != 4) continue;
                    return (b[0] & 0xFF) + "." + (b[1] & 0xFF) + "." + (b[2] & 0xFF) + ".";
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static boolean portOpen(String host, int port, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }
}
