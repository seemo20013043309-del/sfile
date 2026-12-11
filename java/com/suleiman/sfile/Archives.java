package com.suleiman.sfile;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import org.apache.commons.compress.archivers.ar.ArArchiveEntry;
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream;
import org.apache.commons.compress.archivers.arj.ArjArchiveEntry;
import org.apache.commons.compress.archivers.arj.ArjArchiveInputStream;
import org.apache.commons.compress.archivers.cpio.CpioArchiveEntry;
import org.apache.commons.compress.archivers.cpio.CpioArchiveInputStream;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream;
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream;
import org.apache.commons.compress.compressors.snappy.FramedSnappyCompressorInputStream;
import org.apache.commons.compress.compressors.z.ZCompressorInputStream;
import org.tukaani.xz.XZInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.apache.commons.compress.archivers.sevenz.SevenZMethod;
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream;
import org.apache.commons.compress.compressors.lzma.LZMACompressorOutputStream;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZOutputStream;

/**
 * Archive reading for zip (and jar/apk/cbz/epub/...), rar incl. rar5, 7z, tar,
 * cpio, ar (deb), arj, and the single-file compressors gz, bz2, xz, lzma, lz4,
 * snappy and z — plus creation of 7z, zip, tar and the compressed tar/single
 * file forms. Pure Java: java.util.zip for zip, junrar for rar,
 * commons-compress (+xz) for everything else.
 * Every extracted path is checked so an archive can never write outside the target folder.
 */
public final class Archives {

    private Archives() {}

    public static final class Entry {
        public final String name;
        public final long size;
        public final boolean dir;
        public Entry(String n, long s, boolean d) { name = n; size = s; dir = d; }
    }

    public static final class Result {
        public int files;
        public int dirs;
        public int failed;
        public final List<String> errors = new ArrayList<>();
        public long bytes;
        public String summary() {
            return files + " file" + (files == 1 ? "" : "s") + " extracted"
                    + (dirs > 0 ? ", " + dirs + " folder" + (dirs == 1 ? "" : "s") : "")
                    + (failed > 0 ? ", " + failed + " skipped" : "");
        }
    }

    public static String ext(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(dot + 1) : "";
    }

    /** True for formats this class can list and extract. */
    public static boolean isArchive(File f) {
        return !kind(f).equals("");
    }

    /** "zip", "rar", "7z", "tar", "ar", "cpio", "arj", "gz", "bz2", "xz", "lzma", "lz4", "snappy", "z" — or "" for something else. */
    public static String kind(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        if (n.endsWith(".tar.gz") || n.endsWith(".tgz") || n.endsWith(".tar.lz4") || n.endsWith(".tar.lzma")) return kindCompressed(n);
        if (n.endsWith(".tar.bz2")) return "bz2";
        if (n.endsWith(".tar.xz")) return "xz";
        String e = ext(f);
        if (e.equals("001")) {
            // split volume (or merged temp copy of one): try the base name, then magic bytes
            String base = n.substring(0, n.length() - 4);
            int dot = base.lastIndexOf('.');
            e = dot > 0 ? base.substring(dot + 1) : "";
        }
        if (e.equals("zip") || e.equals("rar") || e.equals("7z") || e.equals("tar")) return e;
        if (e.equals("jar") || e.equals("war") || e.equals("ear") || e.equals("apk")
                || e.equals("ipa") || e.equals("cbz") || e.equals("epub")
                || e.equals("xapk") || e.equals("apks") || e.equals("apkm")) return "zip";
        if (e.equals("cbr")) return "rar";
        if (e.equals("ar") || e.equals("deb") || e.equals("udeb") || e.equals("a")) return "ar";
        if (e.equals("cpio")) return "cpio";
        if (e.equals("arj")) return "arj";
        return kindCompressed(n) + (kindCompressed(n).isEmpty() ? sniffKind(f) : "");
    }

    /** Kind for a name that ends in a compressor suffix; "" when none matches. */
    private static String kindCompressed(String lowerName) {
        if (lowerName.endsWith(".gz") || lowerName.endsWith(".tgz")) return "gz";
        if (lowerName.endsWith(".bz2")) return "bz2";
        if (lowerName.endsWith(".xz")) return "xz";
        if (lowerName.endsWith(".lzma")) return "lzma";
        if (lowerName.endsWith(".lz4")) return "lz4";
        if (lowerName.endsWith(".sz")) return "snappy";
        if (lowerName.endsWith(".z")) return "z";
        return "";
    }

    /** Identify by magic bytes when the name gives nothing (plain .001 volumes, temp files). */
    private static String sniffKind(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[16];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            if (n >= 6 && b[0] == '7' && b[1] == 'z' && (b[2] & 0xFF) == 0xBC
                    && (b[3] & 0xFF) == 0xAF && b[4] == 0x27 && b[5] == 0x1C) return "7z";
            if (n >= 2 && b[0] == 'P' && b[1] == 'K') return "zip";
            if (n >= 4 && b[0] == 'R' && b[1] == 'a' && b[2] == 'r' && b[3] == '!') return "rar";
            if (n >= 2 && b[0] == 0x1F && b[1] == (byte) 0x8B) return "gz";
            if (n >= 3 && b[0] == 'B' && b[1] == 'Z' && b[2] == 'h') return "bz2";
            if (n >= 6 && b[0] == (byte) 0xFD && b[1] == '7' && b[2] == 'z'
                    && b[3] == 'X' && b[4] == 'Z' && b[5] == 0x00) return "xz";
            if (n >= 262 && b[257] == 'u' && b[258] == 's' && b[259] == 't') return "tar";
            if (n >= 7 && b[0] == '!' && b[1] == '<' && b[2] == 'a' && b[3] == 'r'
                    && b[4] == 'c' && b[5] == 'h' && b[6] == '>') return "ar";
            if (n >= 6 && b[0] == '0' && b[1] == '7' && b[2] == '0' && b[3] == '7'
                    && (b[4] == '0' || b[4] == '1' || b[4] == '2')) return "cpio";
            if (n >= 2 && b[0] == 0x60 && b[1] == (byte) 0xEA) return "arj";
            if (n >= 3 && b[0] == 0x5D && b[1] == 0x00 && b[2] == 0x00) return "lzma";
            if (n >= 4 && b[0] == 0x04 && b[1] == 0x22 && b[2] == 0x4D && b[3] == 0x18) return "lz4";
            if (n >= 10 && b[0] == (byte) 0xFF && b[1] == 0x06 && b[2] == 0x00 && b[3] == 0x00
                    && b[4] == 's' && b[5] == 'N' && b[6] == 'a' && b[7] == 'P'
                    && b[8] == 'p' && b[9] == 'Y') return "snappy";
            if (n >= 2 && b[0] == 0x1F && b[1] == (byte) 0x9D) return "z";
        } catch (Exception ignored) { }
        return "";
    }

    // ------------------------------------------------------------------ listing

    public static List<Entry> list(File f) throws Exception {
        return list(f, null);
    }

    /** password: for 7z (AES-256) and rar. Null for open archives. */
    public static List<Entry> list(File f, String password) throws Exception {
        // split volumes: merge into one temp file first, work on that
        File merged = null;
        try {
            if (isSplit(f)) {
                merged = mergeSplit(f);
                f = merged;
            }
            List<Entry> out = new ArrayList<>();
            String k = kind(f);
            if (k.equals("zip")) {
                // ZipFile refuses method-99 (WinZip AES) entries — use our own central-directory
                // reader whenever the archive is encrypted.
                if (zipHasEncryptedEntries(f)) {
                    try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
                        for (ZipCdEntry e : readCentralDir(raf)) {
                            out.add(new Entry(e.name, e.uncompSize, e.name.endsWith("/")));
                        }
                    }
                } else {
                    try (ZipFile z = new ZipFile(f)) {
                        Enumeration<? extends ZipEntry> en = z.entries();
                        while (en.hasMoreElements()) {
                            ZipEntry e = en.nextElement();
                            out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                        }
                    }
                }
            } else if (k.equals("rar")) {
                Archive a = password != null && password.length() > 0 ? new Archive(f, password) : new Archive(f);
                try (Archive aa = a) {
                    for (FileHeader h : aa.getFileHeaders()) {
                        out.add(new Entry(h.getFileName(), h.getFullUnpackSize(), h.isDirectory()));
                    }
                }
            } else if (k.equals("7z")) {
                try (SevenZFile z = open7z(f, password)) {
                    for (SevenZArchiveEntry e : z.getEntries()) {
                        out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                    }
                }
            } else if (k.equals("ar")) {
                try (ArArchiveInputStream a = new ArArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                    ArArchiveEntry e;
                    while ((e = a.getNextArEntry()) != null) out.add(new Entry(e.getName(), e.getLength(), e.isDirectory()));
                }
            } else if (k.equals("cpio")) {
                try (CpioArchiveInputStream c = new CpioArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                    CpioArchiveEntry e;
                    while ((e = c.getNextCPIOEntry()) != null) out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                }
            } else if (k.equals("arj")) {
                try (ArjArchiveInputStream a = new ArjArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                    ArjArchiveEntry e;
                    while ((e = a.getNextEntry()) != null) out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                }
            } else if (k.equals("tar")) {
            try (TarArchiveInputStream t = new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                TarArchiveEntry e;
                while ((e = t.getNextTarEntry()) != null) out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
            }
        } else if (k.equals("gz") || k.equals("bz2") || k.equals("xz") || k.equals("lzma")
                || k.equals("lz4") || k.equals("snappy") || k.equals("z")) {
            String base = stripCompressSuffix(f.getName());
            try (InputStream in = openCompressed(f)) {
                TarArchiveInputStream t = new TarArchiveInputStream(in);
                TarArchiveEntry e = t.getNextTarEntry();
                if (e != null) {
                    out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                    while ((e = t.getNextTarEntry()) != null) out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                } else {
                    out.add(new Entry(base, -1, false));
                }
            } catch (Exception notTar) {
                out.clear();
                out.add(new Entry(base, -1, false));
            }
        }
        Collections.sort(out, (a, b2) -> {
            if (a.dir != b2.dir) return a.dir ? -1 : 1;
            return a.name.compareToIgnoreCase(b2.name);
        });
        return out;
        } finally {
            if (merged != null) merged.delete();
        }
    }

    // ---------------------------------------------------------------- extracting

    public static Result extractAll(File archive, File outDir) {
        return extract(archive, outDir, null, null);
    }

    /** extract=null means everything; otherwise only entries whose name is in the set. */
    public static Result extract(File archive, File outDir, java.util.Set<String> only) {
        return extract(archive, outDir, only, null);
    }

    /** password: for 7z (AES-256) and rar. Null for open archives. */
    public static Result extract(File archive, File outDir, java.util.Set<String> only, String password) {
        Result r = new Result();
        File merged = null;
        try {
            if (isSplit(archive)) {
                merged = mergeSplit(archive);
                archive = merged;
            }
            if (!outDir.exists() && !outDir.mkdirs()) {
                r.failed++;
                r.errors.add("Cannot create " + outDir.getAbsolutePath());
                return r;
            }
            String k = kind(archive);
            if (k.equals("zip")) extractZip(archive, outDir, only, r, password);
            else if (k.equals("rar")) extractRar(archive, outDir, only, r, password);
            else if (k.equals("7z")) extract7z(archive, outDir, only, r, password);
            else if (k.equals("tar")) extractTar(new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(archive))), outDir, only, r);
            else if (k.equals("ar")) extractAr(archive, outDir, only, r);
            else if (k.equals("cpio")) extractCpio(new BufferedInputStream(new FileInputStream(archive)), outDir, only, r);
            else if (k.equals("arj")) extractArj(archive, outDir, only, r);
            else if (k.equals("gz") || k.equals("bz2") || k.equals("xz") || k.equals("lzma")
                    || k.equals("lz4") || k.equals("snappy") || k.equals("z")) extractCompressed(archive, outDir, only, r);
        } catch (Throwable t) {
            r.failed++;
            r.errors.add(t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            if (merged != null) merged.delete();
        }
        return r;
    }

    private static void extractZip(File f, File outDir, java.util.Set<String> only, Result r, String password) throws Exception {
        if (zipHasEncryptedEntries(f)) {
            if (password == null || password.length() == 0) throw new PasswordRequiredException(f.getName());
            extractZipEncrypted(f, outDir, only, r, password);
            return;
        }
        try (ZipFile z = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (only != null && !only.contains(e.getName())) continue;
                if (e.isDirectory()) { ensureDir(outDir, e.getName(), r); continue; }
                File target = safeTarget(outDir, e.getName());
                if (target == null) { r.failed++; r.errors.add("Blocked: " + e.getName()); continue; }
                ensureParent(target);
                try (InputStream in = z.getInputStream(e); OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    long n = copy(in, out);
                    r.files++; r.bytes += n;
                } catch (Exception ex) { throw new IOException(e.getName() + ": " + ex.getMessage()); }
            }
        }
    }

    public static class PasswordRequiredException extends IOException {
        public PasswordRequiredException(String name) { super(name + " is encrypted: password required"); }
    }

    /** True when any central-directory entry carries the encryption bit. */
    public static boolean zipHasEncryptedEntries(File f) throws IOException {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            long eocd = findEOCD(raf);
            if (eocd < 0) return false;
            int count = u16(raf, eocd + 10);
            long cd = u32(raf, eocd + 16);
            for (int i = 0; i < count; i++) {
                if (u32(raf, cd) != 0x02014b50L) return false;
                if ((u16(raf, cd + 8) & 1) != 0) return true;
                // WinZip AES entries carry extra field 0x9901 and no flag bit 0 (AE spec)
                int nameLen = u16(raf, cd + 28), extraLen = u16(raf, cd + 30), commentLen = u16(raf, cd + 32);
                raf.seek(cd + 46 + nameLen);
                byte[] ex = new byte[extraLen];
                raf.readFully(ex);
                for (int x = 0; x + 4 <= ex.length; ) {
                    int id = (ex[x] & 0xFF) | ((ex[x + 1] & 0xFF) << 8);
                    int len = (ex[x + 2] & 0xFF) | ((ex[x + 3] & 0xFF) << 8);
                    if (id == 0x9901) return true;
                    x += 4 + len;
                }
                cd += 46 + nameLen + extraLen + commentLen;
            }
        }
        return false;
    }

    /** True when the archive asks for a password (7z AES, encrypted zip, RAR). */
    public static boolean isEncrypted(File f) throws IOException {
        String k = kind(f);
        if (k.equals("7z")) {
            try (SevenZFile z = new SevenZFile(f)) {
                // getNextEntry() populates content methods; getEntries() leaves them null
                SevenZArchiveEntry e;
                while ((e = z.getNextEntry()) != null) {
                    if (!e.hasStream() || e.getContentMethods() == null) continue;
                    for (SevenZMethodConfiguration mc : e.getContentMethods()) {
                        if (mc.getMethod() == SevenZMethod.AES256SHA256) return true;
                    }
                }
                return false;
            } catch (IOException ie) {
                if (ie.getClass().getName().contains("PasswordRequired")) return true;
                throw ie;
            }
        }
        if (k.equals("zip")) return zipHasEncryptedEntries(f);
        if (k.equals("rar")) {
            try (Archive a = new Archive(f)) {
                return a.isPasswordProtected();
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    // ---- encrypted zip: ZipCrypto (7-Zip/Windows legacy) and WinZip AES-128/192/256 ----

    private static final class ZipCdEntry {
        String name; int flags, method; long crc, compSize, uncompSize, localOffset; byte[] extra;
    }

    private static List<ZipCdEntry> readCentralDir(java.io.RandomAccessFile raf) throws IOException {
        long eocd = findEOCD(raf);
        if (eocd < 0) throw new IOException("Not a zip archive");
        int count = u16(raf, eocd + 10);
        long cd = u32(raf, eocd + 16);
        List<ZipCdEntry> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (u32(raf, cd) != 0x02014b50L) throw new IOException("Bad central directory");
            ZipCdEntry e = new ZipCdEntry();
            e.flags = u16(raf, cd + 8);
            e.method = u16(raf, cd + 10);
            e.crc = u32(raf, cd + 16);
            e.compSize = u32(raf, cd + 20);
            e.uncompSize = u32(raf, cd + 24);
            int nameLen = u16(raf, cd + 28), extraLen = u16(raf, cd + 30), commentLen = u16(raf, cd + 32);
            e.localOffset = u32(raf, cd + 42);
            byte[] nb = new byte[nameLen];
            raf.seek(cd + 46);
            raf.readFully(nb);
            e.name = new String(nb, java.nio.charset.StandardCharsets.UTF_8);
            e.extra = new byte[extraLen];
            raf.readFully(e.extra);
            cd += 46 + nameLen + extraLen + commentLen;
            out.add(e);
        }
        return out;
    }

    private static long findEOCD(java.io.RandomAccessFile raf) throws IOException {
        long size = raf.length();
        long start = Math.max(0, size - 66_000);
        byte[] buf = new byte[(int) (size - start)];
        raf.seek(start);
        raf.readFully(buf);
        for (int i = buf.length - 22; i >= 0; i--) {
            if ((buf[i] & 0xFF) == 0x50 && (buf[i + 1] & 0xFF) == 0x4B && (buf[i + 2] & 0xFF) == 0x05
                    && (buf[i + 3] & 0xFF) == 0x06) return start + i;
        }
        return -1;
    }

    private static int u16(java.io.RandomAccessFile raf, long off) throws IOException {
        raf.seek(off);
        return raf.read() | (raf.read() << 8);
    }

    private static long u32(java.io.RandomAccessFile raf, long off) throws IOException {
        raf.seek(off);
        return (raf.read() & 0xFFL) | ((raf.read() & 0xFFL) << 8) | ((raf.read() & 0xFFL) << 16) | ((raf.read() & 0xFFL) << 24);
    }

    private static void extractZipEncrypted(File f, File outDir, java.util.Set<String> only, Result r, String password) throws Exception {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            List<ZipCdEntry> entries = readCentralDir(raf);
            for (ZipCdEntry e : entries) {
                String name = e.name.replace('\\', '/');
                if (only != null && !only.contains(e.name) && !only.contains(name)) continue;
                if (e.uncompSize == 0 && name.endsWith("/")) { ensureDir(outDir, name, r); continue; }
                File target = safeTarget(outDir, name);
                if (target == null) { r.failed++; r.errors.add("Blocked: " + name); continue; }
                ensureParent(target);
                try (InputStream in = openZipEntry(raf, e, password);
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    long n = copy(in, out);
                    r.files++; r.bytes += n;
                } catch (Exception ex) { throw new IOException(name + ": " + ex.getMessage()); }
            }
        }
    }

    /** Open one entry (encrypted or not) from the central-directory metadata. */
    private static InputStream openZipEntry(java.io.RandomAccessFile raf, ZipCdEntry e, String password) throws IOException {
        long lo = e.localOffset;
        if (u32(raf, lo) != 0x04034b50L) throw new IOException("Bad local header for " + e.name);
        int nameLen = u16(raf, lo + 26), extraLen = u16(raf, lo + 28);
        long dataOff = lo + 30 + nameLen + extraLen;

        // WinZip AES extra field 0x9901 in the central entry?
        byte[] aes = null;
        for (int i = 0; i + 4 <= e.extra.length; ) {
            int id = (e.extra[i] & 0xFF) | ((e.extra[i + 1] & 0xFF) << 8);
            int len = (e.extra[i + 2] & 0xFF) | ((e.extra[i + 3] & 0xFF) << 8);
            if (id == 0x9901 && len >= 7) {
                aes = new byte[len];
                System.arraycopy(e.extra, i + 4, aes, 0, len);
                break;
            }
            i += 4 + len;
        }

        if (aes != null) {
            // field data: version(2) vendor(2) strength(1) compressionMethod(2)
            int strength = aes[4] & 0xFF;      // 1=AES-128, 2=AES-192, 3=AES-256
            int method = (aes[5] & 0xFF) | ((aes[6] & 0xFF) << 8);
            int keyLen = strength == 1 ? 16 : strength == 2 ? 24 : 32;
            int saltLen = keyLen / 2;   // AE spec: 8/12/16 bytes for 128/192/256
            byte[] salt = new byte[saltLen];
            raf.seek(dataOff);
            raf.readFully(salt);
            byte[] pv = new byte[2];
            raf.readFully(pv);
            byte[] dk = pbkdf2Sha1(password, salt, 1000, keyLen * 2 + 2);
            // 2-byte password verification: clean "wrong password" instead of corrupt-stream errors
            if (dk[keyLen * 2] != pv[0] || dk[keyLen * 2 + 1] != pv[1]) throw new IOException("Wrong password");
            byte[] aesKey = new byte[keyLen];
            System.arraycopy(dk, 0, aesKey, 0, keyLen);
            long encStart = dataOff + saltLen + 2;
            long encLen = e.compSize - saltLen - 2 - 10; // 10 = HMAC-SHA1 auth code
            byte[] enc = new byte[(int) encLen];
            raf.seek(encStart);
            raf.readFully(enc);
            byte[] plain = aesCtrDecrypt(aesKey, enc);
            InputStream src = new ByteArrayInputStream(plain);
            if (method == 8) src = new java.util.zip.InflaterInputStream(src, new java.util.zip.Inflater(true));
            return src;
        }

        // ZipCrypto
        byte[] comp = new byte[(int) e.compSize];
        raf.seek(dataOff);
        raf.readFully(comp);
        ZipCrypto zc = new ZipCrypto(password);
        int check = -1;
        for (int i = 0; i < 12; i++) {
            int d = zc.next(comp[i]) & 0xFF;
            if (i == 11) check = d;
        }
        // check byte: high CRC byte, or high DOS-time byte when a data descriptor follows
        int expect = (e.flags & 8) != 0 ? (u16(raf, lo + 8) >>> 8) & 0xFF : (int) ((e.crc >>> 24) & 0xFF);
        if (check != expect) throw new IOException("Wrong password");
        byte[] data = new byte[comp.length - 12];
        for (int i = 0; i < data.length; i++) data[i] = (byte) zc.next(comp[i + 12]);
        InputStream src = new ByteArrayInputStream(data);
        if (e.method == 8) src = new java.util.zip.InflaterInputStream(src, new java.util.zip.Inflater(true));
        return src;
    }

    private static byte[] pbkdf2Sha1(String password, byte[] salt, int iterations, int keyLen) throws IOException {
        try {
            javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, iterations, keyLen * 8);
            javax.crypto.SecretKeyFactory f = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
            return f.generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IOException("PBKDF2 failed: " + e.getMessage());
        }
    }

    private static byte[] aesCtrDecrypt(byte[] key, byte[] data) throws IOException {
        try {
            // WinZip AES-CTR counts the 16-byte block little-endian, starting at 1 —
            // javax.crypto's CTR is big-endian, so apply ECB to counter blocks ourselves.
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding");
            // CTR keystream always uses the cipher's ENCRYPT direction, even when decrypting
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key, "AES"));
            byte[] out = new byte[data.length];
            byte[] cb = new byte[16];
            long block = 1;
            for (int off = 0; off < data.length; off += 16, block++) {
                // 128-bit little-endian counter; bytes 8-15 are 0 for any realistic block
                // (8*i wraps mod 64 for i>=8 in Java, which corrupted the high half)
                for (int i = 0; i < 8; i++) cb[i] = (byte) ((block >>> (8 * i)) & 0xFF);
                for (int i = 8; i < 16; i++) cb[i] = 0;
                byte[] ks = c.update(cb);
                for (int i = 0; i < 16 && off + i < data.length; i++) out[off + i] = (byte) (data[off + i] ^ ks[i]);
            }
            return out;
        } catch (Exception e) {
            throw new IOException("AES failed: " + e.getMessage());
        }
    }

    /** Classic PKZIP stream cipher. */
    private static final class ZipCrypto {
        private int k0 = 0x12345678, k1 = 0x23456789, k2 = 0x34567890;

        ZipCrypto(String password) {
            byte[] pw = password.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            for (byte b : pw) update(b); // keys seed with the raw password bytes
        }

        private void update(int b) {
            k0 = crc32Step(k0, b);
            k1 = (int) ((134775813L * ((k1 + (k0 & 0xFF)) & 0xFFFFFFFFL) + 1) & 0xFFFFFFFFL);
            k2 = crc32Step(k2, (k1 >>> 24) & 0xFF);
        }

        private int crc32Step(int crc, int b) {
            return (crc >>> 8) ^ CRC_TABLE[(crc ^ b) & 0xFF];
        }

        int next(byte b) {
            int t = (k2 | 2) & 0xFFFF;
            int ks = ((t * (t ^ 1)) >>> 8) & 0xFF;
            int plain = (b & 0xFF) ^ ks;
            update(plain); // keys advance with the plain byte
            return plain;
        }
    }

    private static final int[] CRC_TABLE = buildCrcTable();

    private static int[] buildCrcTable() {
        int[] t = new int[256];
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int j = 0; j < 8; j++) c = (c & 1) != 0 ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
            t[i] = c;
        }
        return t;
    }

    private static void extractRar(File f, File outDir, java.util.Set<String> only, Result r, String password) throws Exception {
        Archive a = password != null && password.length() > 0 ? new Archive(f, password) : new Archive(f);
        try (Archive aa = a) {
            FileHeader h;
            while ((h = a.nextFileHeader()) != null) {
                String name = h.getFileName().replace('\\', '/');
                if (only != null && !only.contains(h.getFileName()) && !only.contains(name)) continue;
                if (h.isDirectory()) { ensureDir(outDir, name, r); continue; }
                File target = safeTarget(outDir, name);
                if (target == null) { r.failed++; r.errors.add("Blocked: " + name); continue; }
                ensureParent(target);
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    long before = target.length();
                    a.extractFile(h, out);
                    r.files++; r.bytes += Math.max(target.length() - before, 0);
                } catch (Exception ex) { throw new IOException(name + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extract7z(File f, File outDir, java.util.Set<String> only, Result r, String password) throws Exception {
        try (SevenZFile z = open7z(f, password)) {
            byte[] buf = new byte[65536];
            SevenZArchiveEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (only != null && !only.contains(e.getName())) continue;
                if (e.isDirectory()) { ensureDir(outDir, e.getName(), r); continue; }
                File target = safeTarget(outDir, e.getName());
                if (target == null) { r.failed++; r.errors.add("Blocked: " + e.getName()); continue; }
                ensureParent(target);
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    int n;
                    while ((n = z.read(buf)) > 0) { out.write(buf, 0, n); r.bytes += n; }
                    r.files++;
                } catch (Exception ex) { throw new IOException(e.getName() + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extractTar(TarArchiveInputStream t, File outDir, java.util.Set<String> only, Result r) throws Exception {
        try (TarArchiveInputStream in = t) {
            TarArchiveEntry e;
            while ((e = in.getNextTarEntry()) != null) {
                if (only != null && !only.contains(e.getName())) continue;
                if (e.isDirectory()) { ensureDir(outDir, e.getName(), r); continue; }
                if (e.isSymbolicLink() || e.isLink()) continue;
                File target = safeTarget(outDir, e.getName());
                if (target == null) { r.failed++; r.errors.add("Blocked: " + e.getName()); continue; }
                ensureParent(target);
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    r.bytes += copy(in, out);
                    r.files++;
                } catch (Exception ex) { throw new IOException(e.getName() + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extractAr(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
        try (ArArchiveInputStream a = new ArArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            ArArchiveEntry e;
            while ((e = a.getNextArEntry()) != null) {
                if (only != null && !only.contains(e.getName())) continue;
                if (e.isDirectory()) { ensureDir(outDir, e.getName(), r); continue; }
                File target = safeTarget(outDir, e.getName());
                if (target == null) { r.failed++; r.errors.add("Blocked: " + e.getName()); continue; }
                ensureParent(target);
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    r.bytes += copy(a, out);
                    r.files++;
                } catch (Exception ex) { throw new IOException(e.getName() + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extractCpio(InputStream raw, File outDir, java.util.Set<String> only, Result r) throws Exception {
        try (CpioArchiveInputStream c = new CpioArchiveInputStream(raw)) {
            CpioArchiveEntry e;
            while ((e = c.getNextCPIOEntry()) != null) {
                if (only != null && !only.contains(e.getName())) continue;
                if (e.isDirectory()) { ensureDir(outDir, e.getName(), r); continue; }
                File target = safeTarget(outDir, e.getName());
                if (target == null) { r.failed++; r.errors.add("Blocked: " + e.getName()); continue; }
                ensureParent(target);
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    r.bytes += copy(c, out);
                    r.files++;
                } catch (Exception ex) { throw new IOException(e.getName() + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extractArj(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
        try (ArjArchiveInputStream a = new ArjArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            ArjArchiveEntry e;
            while ((e = a.getNextEntry()) != null) {
                String name = e.getName().replace('\\', '/');
                if (only != null && !only.contains(name)) continue;
                if (e.isDirectory()) { ensureDir(outDir, name, r); continue; }
                File target = safeTarget(outDir, name);
                if (target == null) { r.failed++; r.errors.add("Blocked: " + name); continue; }
                ensureParent(target);
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                    r.bytes += copy(a, out);
                    r.files++;
                } catch (Exception ex) { throw new IOException(name + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extractCompressed(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
        String base = stripCompressSuffix(f.getName());
        // tar inside?
        boolean isTar = base.toLowerCase(Locale.US).endsWith(".tar");
        if (isTar) {
            extractTar(new TarArchiveInputStream(openCompressed(f)), outDir, only, r);
            return;
        }
        // cpio inside (e.g. .cpio.gz)?
        try (InputStream probe = openCompressed(f)) {
            byte[] head = new byte[6];
            int got = 0, n;
            while (got < head.length && (n = probe.read(head, got, head.length - got)) > 0) got += n;
            if (got == 6 && head[0] == '0' && head[1] == '7' && head[2] == '0' && head[3] == '7') {
                extractCpio(openCompressed(f), outDir, only, r);
                return;
            }
        }
        if (only != null && !only.contains(base)) return;
        File target = safeTarget(outDir, base);
        if (target == null) { r.failed++; r.errors.add("Blocked: " + base); return; }
        ensureParent(target);
        try (InputStream in = openCompressed(f); OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            r.bytes += copy(in, out);
            r.files++;
        }
    }

    /** Open a 7z, with the password when one is given. Throws PasswordRequiredException when needed. */
    private static SevenZFile open7z(File f, String password) throws IOException {
        if (password != null && password.length() > 0) return new SevenZFile(f, password.toCharArray());
        return new SevenZFile(f);
    }

    // ------------------------------------------------------------- split volumes

    /** True when the file is the first volume of a split archive (.001 or .7z.001). */
    public static boolean isSplit(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        return n.endsWith(".001");
    }

    /**
     * Concatenate split volumes (.001, .002, …) into one temp file.
     * Returns the merged file — caller deletes it when done.
     */
    public static File mergeSplit(File first) throws IOException {
        File tmp = new File(System.getProperty("java.io.tmpdir", "/tmp"),
                "sfile-merge-" + System.currentTimeMillis() + "-" + first.getName());
        String base = first.getName().substring(0, first.getName().length() - 3); // keep the dot
        File dir = first.getParentFile();
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
            int i = 1;
            while (true) {
                String num = String.format(Locale.US, "%03d", i);
                File part = new File(dir, base + num);
                if (!part.exists()) break;
                try (InputStream in = new BufferedInputStream(new FileInputStream(part))) {
                    copy(in, out);
                }
                i++;
            }
        }
        if (tmp.length() == 0) { tmp.delete(); throw new IOException("No volumes found for " + first.getName()); }
        return tmp;
    }

    /** Chunk a finished archive into .001/.002/… of at most splitBytes, deleting the original. */
    private static void splitIntoVolumes(File whole, long splitBytes) throws IOException {
        if (splitBytes <= 0) return;
        long size = whole.length();
        int parts = (int) Math.max(1, (size + splitBytes - 1) / splitBytes);
        byte[] buf = new byte[256 * 1024];
        try (InputStream in = new BufferedInputStream(new FileInputStream(whole))) {
            for (int p = 1; p <= parts; p++) {
                File part = new File(whole.getParentFile(), whole.getName() + String.format(Locale.US, ".%03d", p));
                long left = splitBytes;
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(part))) {
                    int n;
                    while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
                        out.write(buf, 0, n);
                        left -= n;
                    }
                }
            }
        }
        whole.delete();
    }

    // -------------------------------------------------------------- compression

    /** Progress callback for compression: called after each file is added. Return false (or throw) to cancel. */
    public interface CompressProgress { void onFile(int filesDone, long bytesDone); }

    public static final class CompressOpts {
        public String format;      // "7z", "zip", "tar", "tar.gz", "tar.bz2", "tar.xz"
        public int level = 5;      // 0 no compression, 1 fastest, 3 fast, 5 normal, 7 maximum, 9 ultra
        public String password;    // 7z only; null/empty = none
        public long splitBytes;    // 0 = single file
    }

    /** Formats the compress dialog offers, in order. */
    public static final String[] COMPRESS_FORMATS = {"7z", "zip", "tar", "tar.gz", "tar.bz2", "tar.xz",
                                                     "gz", "bz2", "xz", "lzma", "lz4"};

    /** Single-stream compressors: one file compresses directly, several files get a tar wrapper. */
    public static final String[] SINGLE_COMPRESSORS = {"gz", "bz2", "xz", "lzma", "lz4"};

    public static boolean isSingleCompressor(String fmt) {
        for (String s : SINGLE_COMPRESSORS) if (s.equals(fmt)) return true;
        return false;
    }

    /**
     * Compress src into dest. Directories are walked recursively. Returns the number
     * of files written. With splitBytes > 0 the archive is chunked into
     * dest.001, dest.002, … and the single file is removed.
     */
    public static int compress(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws Exception {
        int count;
        if ("7z".equals(o.format)) count = write7z(src, dest, o, cb);
        else if ("zip".equals(o.format)) count = o.password != null && o.password.length() > 0
                ? writeZipEncrypted(src, dest, o, cb) : writeZip(src, dest, o, cb);
        else if (o.format.startsWith("tar")) count = writeTar(src, dest, o, cb);
        else if (isSingleCompressor(o.format)) count = writeCompressed(src, dest, o, cb);
        else throw new IOException("Unknown format: " + o.format);
        if (o.splitBytes > 0) splitIntoVolumes(dest, o.splitBytes);
        return count;
    }

    /**
     * One file goes straight through the compressor; a directory or several files
     * are tarred first (into dest, which the caller must name *.tar.<ext> in that case).
     */
    private static int writeCompressed(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws Exception {
        int count = 0;
        if (src.size() == 1 && !src.get(0).isDirectory()) {
            try (InputStream in = new BufferedInputStream(new FileInputStream(src.get(0)));
                 OutputStream out = compressorStream(dest, o.format, o.level)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            count = 1;
            if (cb != null) cb.onFile(1, dest.length());
            return count;
        }
        // tar first, then compress the tar into dest
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tar-tmp");
        try {
            CompressOpts plain = new CompressOpts();
            plain.format = "tar";
            count = writeTar(src, tmp, plain, cb);
            try (InputStream in = new BufferedInputStream(new FileInputStream(tmp));
                 OutputStream out = compressorStream(dest, o.format, o.level)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        } finally {
            tmp.delete();
        }
        return count;
    }

    private static OutputStream compressorStream(File dest, String fmt, int level) throws IOException {
        OutputStream raw = new BufferedOutputStream(new FileOutputStream(dest), 256 * 1024);
        try {
            if (fmt.equals("gz")) return new GzipCompressorOutputStream(raw);
            if (fmt.equals("bz2")) return new BZip2CompressorOutputStream(raw);
            if (fmt.equals("xz")) {
                LZMA2Options lz = new LZMA2Options();
                lz.setPreset(level <= 0 ? 0 : Math.min(9, level));
                return new XZOutputStream(raw, lz);
            }
            if (fmt.equals("lzma")) return new LZMACompressorOutputStream(raw); // level defaults apply
            if (fmt.equals("lz4")) return new FramedLZ4CompressorOutputStream(raw);
            raw.close();
            throw new IOException("Unknown compressor: " + fmt);
        } catch (IOException e) {
            raw.close();
            throw e;
        }
    }

    private static int write7z(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws Exception {
        int count = 0;
        List<SevenZMethodConfiguration> methods = new ArrayList<>();
        boolean enc = o.password != null && o.password.length() > 0;
        if (o.level <= 0) {
            methods.add(new SevenZMethodConfiguration(SevenZMethod.COPY));
        } else {
            LZMA2Options lz = new LZMA2Options();
            lz.setPreset(Math.min(9, o.level));
            methods.add(new SevenZMethodConfiguration(SevenZMethod.LZMA2, lz));
        }
        // With a password, SevenZOutputFile(File, char[]) enables AES-256 and
        // auto-prepends AES256SHA256 to the content methods set below.
        try (SevenZOutputFile out = enc ? new SevenZOutputFile(dest, o.password.toCharArray())
                                        : new SevenZOutputFile(dest)) {
            out.setContentMethods(methods);
            for (File f : src) {
                count += addTo7z(out, f, f.getName(), cb);
            }
        }
        return count;
    }

    private static int addTo7z(SevenZOutputFile out, File f, String inside, CompressProgress cb) throws Exception {
        int count = 0;
        if (f.isDirectory()) {
            SevenZArchiveEntry e = out.createArchiveEntry(f, inside + "/");
            out.putArchiveEntry(e);
            out.closeArchiveEntry();
            count++;
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) count += addTo7z(out, k, inside + "/" + k.getName(), cb);
            }
        } else {
            SevenZArchiveEntry e = out.createArchiveEntry(f, inside);
            out.putArchiveEntry(e);
            try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            out.closeArchiveEntry();
            count++;
        }
        if (cb != null) cb.onFile(count, 0);
        return count;
    }

    private static int writeZip(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws IOException {
        int count = 0;
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(dest)))) {
            z.setLevel(o.level <= 0 ? Deflater.NO_COMPRESSION : Math.min(9, o.level));
            for (File f : src) count += addToZip(z, f, f.getName(), cb);
        }
        return count;
    }

    private static int addToZip(ZipOutputStream z, File f, String inside, CompressProgress cb) throws IOException {
        int count = 0;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null && kids.length > 0) {
                for (File k : kids) count += addToZip(z, k, inside + "/" + k.getName(), cb);
            } else {
                z.putNextEntry(new ZipEntry(inside + "/")); z.closeEntry(); count++;
            }
        } else {
            z.putNextEntry(new ZipEntry(inside));
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
            }
            z.closeEntry(); count++;
        }
        if (cb != null) cb.onFile(count, 0);
        return count;
    }

    // -------------------------------------------------- encrypted zip (WinZip AES)

    private static final class ZipItem { final File f; final String name; ZipItem(File f, String name) { this.f = f; this.name = name; } }

    private static void collectZipItems(File f, String inside, List<ZipItem> out) {
        if (f.isDirectory()) {
            out.add(new ZipItem(f, inside.endsWith("/") ? inside : inside + "/"));
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) collectZipItems(k, inside + "/" + k.getName(), out);
        } else out.add(new ZipItem(f, inside));
    }

    private static final int ZIP_AES_EXTRA_LEN = 11;   // 0x9901 header + version(2) vendor(2) strength(1) method(2)

    private static byte[] zipAesExtra() {
        byte[] e = new byte[ZIP_AES_EXTRA_LEN];
        e[0] = (byte) 0x01; e[1] = (byte) 0x99;          // header id 0x9901
        e[2] = 7; e[3] = 0;                              // data size
        e[4] = 2; e[5] = 0;                              // version 2 (AE-2: CRC fields are dummies)
        e[6] = 'A'; e[7] = 'E';                          // vendor
        e[8] = 3;                                        // strength: AES-256
        e[9] = 8; e[10] = 0;                             // real method: deflate
        return e;
    }

    private static int dosTime(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        return (c.get(java.util.Calendar.HOUR_OF_DAY) << 11) | (c.get(java.util.Calendar.MINUTE) << 5) | (c.get(java.util.Calendar.SECOND) / 2);
    }

    private static int dosDate(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        return ((c.get(java.util.Calendar.YEAR) - 1980) << 9) | ((c.get(java.util.Calendar.MONTH) + 1) << 5) | c.get(java.util.Calendar.DAY_OF_MONTH);
    }

    /** Streaming WinZip AES-CTR: 128-bit little-endian counter starting at 1, HMAC over ciphertext. */
    private static final class ZipAesCtr {
        final javax.crypto.Cipher c;
        final javax.crypto.Mac mac;
        long block = 1;
        final byte[] cb = new byte[16];
        ZipAesCtr(byte[] key, javax.crypto.Mac mac) throws Exception {
            c = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding");
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key, "AES"));
            this.mac = mac;
        }
        void process(byte[] data, int len, OutputStream out) throws Exception {
            int off = 0;
            while (off < len) {
                for (int i = 0; i < 8; i++) cb[i] = (byte) ((block >>> (8 * i)) & 0xFF);
                for (int i = 8; i < 16; i++) cb[i] = 0;
                byte[] ks = c.update(cb);
                int take = Math.min(16, len - off);
                for (int i = 0; i < take; i++) data[off + i] ^= ks[i];
                mac.update(data, off, take);
                out.write(data, off, take);
                off += take; block++;
            }
        }
    }

    /**
     * Write a zip encrypted with WinZip AES-256 (AE-2): PBKDF2-SHA1 (1000 iters) per entry,
     * AES-CTR on the deflated data, HMAC-SHA1 auth code. Directories stay unencrypted.
     * Readable by this app's extractor, 7-Zip, WinZip and pyzipper.
     */
    private static int writeZipEncrypted(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws IOException {
        List<ZipItem> items = new ArrayList<>();
        for (File f : src) collectZipItems(f, f.getName(), items);
        int level = o.level <= 0 ? Deflater.NO_COMPRESSION : Math.min(9, o.level);
        java.security.SecureRandom rnd = new java.security.SecureRandom();
        File tmp = new File(dest.getParentFile(), dest.getName() + ".deflate.tmp");
        long[] offsets = new long[items.size()];
        long[] sizes = new long[items.size()];
        long[] uncomps = new long[items.size()];
        CountingStream cs = new CountingStream(new BufferedOutputStream(new FileOutputStream(dest), 256 * 1024));
        int count = 0;
        try {
            for (int i = 0; i < items.size(); i++) {
                ZipItem it = items.get(i);
                byte[] nameB = it.name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                int dt = dosTime(it.f.lastModified()), dd = dosDate(it.f.lastModified());
                offsets[i] = cs.count;
                byte[] extra = zipAesExtra();
                if (it.f.isDirectory()) {
                    // plain directory entry: no data, no encryption
                    le32(cs, 0x04034b50L); le16(cs, 20); le16(cs, 0x0800); le16(cs, 0);
                    le16(cs, dt); le16(cs, dd); le32(cs, 0); le32(cs, 0); le32(cs, 0);
                    le16(cs, nameB.length); le16(cs, 0);
                    cs.write(nameB);
                    sizes[i] = 0;
                    count++;
                } else {
                    // deflate into a temp file so sizes are known up front (no data descriptor)
                    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    long uncomp = 0;
                    try (OutputStream df = new java.util.zip.DeflaterOutputStream(
                            new FileOutputStream(tmp), new Deflater(level, true), 65536)) {
                        try (InputStream in = new BufferedInputStream(new FileInputStream(it.f))) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) { crc.update(buf, 0, n); uncomp += n; df.write(buf, 0, n); }
                        }
                    }
                    long comp = tmp.length();
                    byte[] salt = new byte[16];
                    rnd.nextBytes(salt);
                    byte[] dk = pbkdf2Sha1(o.password, salt, 1000, 66);
                    byte[] aesKey = java.util.Arrays.copyOfRange(dk, 0, 32);
                    byte[] macKey = java.util.Arrays.copyOfRange(dk, 32, 64);
                    javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
                    mac.init(new javax.crypto.spec.SecretKeySpec(macKey, "HmacSHA1"));
                    long stored = 16 + 2 + comp + 10;   // salt + pw-verification + ciphertext + auth code
                    sizes[i] = stored;
                    // local header: method 99, bit 0 set (7-Zip/WinZip mark AES entries this way)
                    uncomps[i] = uncomp;
                    le32(cs, 0x04034b50L); le16(cs, 51); le16(cs, 0x0801); le16(cs, 99);
                    le16(cs, dt); le16(cs, dd); le32(cs, 0);
                    le32(cs, stored); le32(cs, uncomp);
                    le16(cs, nameB.length); le16(cs, ZIP_AES_EXTRA_LEN);
                    cs.write(nameB); cs.write(extra);
                    cs.write(salt);
                    cs.write(dk, 64, 2);                // password verification value
                    ZipAesCtr ctr = new ZipAesCtr(aesKey, mac);
                    try (InputStream in = new BufferedInputStream(new FileInputStream(tmp))) {
                        byte[] buf = new byte[256 * 1024]; int n;
                        while ((n = in.read(buf)) > 0) ctr.process(buf, n, cs);
                    }
                    byte[] auth = mac.doFinal();        // 20 bytes, spec uses the first 10
                    cs.write(auth, 0, 10);
                    count++;
                }
                if (cb != null) cb.onFile(count, 0);
            }
            long cdOff = cs.count;
            for (int i = 0; i < items.size(); i++) {
                ZipItem it = items.get(i);
                byte[] nameB = it.name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                int dt = dosTime(it.f.lastModified()), dd = dosDate(it.f.lastModified());
                boolean dir = it.f.isDirectory();
                le32(cs, 0x02014b50L);
                le16(cs, 51); le16(cs, dir ? 20 : 51); le16(cs, dir ? 0x0800 : 0x0801);
                le16(cs, dir ? 0 : 99); le16(cs, dt); le16(cs, dd); le32(cs, 0);
                le32(cs, sizes[i]); le32(cs, uncomps[i]);
                le16(cs, nameB.length);
                le16(cs, dir ? 0 : ZIP_AES_EXTRA_LEN);
                le16(cs, 0); le16(cs, 0); le16(cs, 0);
                le32(cs, dir ? 0x10L : 0x20L);               // DOS dir / archive attribute
                le32(cs, offsets[i]);
                cs.write(nameB);
                if (!dir) cs.write(zipAesExtra());
            }
            long cdSize = cs.count - cdOff;
            le32(cs, 0x06054b50L); le16(cs, 0); le16(cs, 0);
            le16(cs, items.size()); le16(cs, items.size());
            le32(cs, cdSize); le32(cs, cdOff); le16(cs, 0);
            cs.flush();
        } catch (Exception e) {
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("Encrypted zip failed: " + e.getMessage());
        } finally {
            try { cs.close(); } catch (IOException ignored) { }
            tmp.delete();
        }
        return count;
    }

    private static final class CountingStream extends OutputStream {
        final OutputStream out; long count;
        CountingStream(OutputStream out) { this.out = out; }
        @Override public void write(int b) throws IOException { out.write(b); count++; }
        @Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); count += len; }
        @Override public void flush() throws IOException { out.flush(); }
        @Override public void close() throws IOException { out.close(); }
    }

    private static void le16(OutputStream o, int v) throws IOException {
        o.write(v & 0xFF); o.write((v >>> 8) & 0xFF);
    }

    private static void le32(OutputStream o, long v) throws IOException {
        o.write((int) (v & 0xFF)); o.write((int) ((v >>> 8) & 0xFF));
        o.write((int) ((v >>> 16) & 0xFF)); o.write((int) ((v >>> 24) & 0xFF));
    }

    private static int writeTar(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws Exception {
        int count = 0;
        String fmt = o.format;
        OutputStream raw = new BufferedOutputStream(new FileOutputStream(dest), 256 * 1024);
        OutputStream comp;
        if (fmt.equals("tar")) comp = raw;
        else if (fmt.equals("tar.gz")) comp = new GzipCompressorOutputStream(raw);
        else if (fmt.equals("tar.bz2")) comp = new BZip2CompressorOutputStream(raw);
        else if (fmt.equals("tar.xz")) {
            LZMA2Options lz = new LZMA2Options();
            lz.setPreset(o.level <= 0 ? 0 : Math.min(9, o.level));
            comp = new XZOutputStream(raw, lz);
        } else { raw.close(); throw new IOException("Unknown tar format: " + fmt); }
        try (TarArchiveOutputStream t = new TarArchiveOutputStream(comp, "UTF-8")) {
            t.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            t.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            for (File f : src) count += addToTar(t, f, f.getName(), cb);
            t.finish();
        }
        return count;
    }

    private static int addToTar(TarArchiveOutputStream t, File f, String inside, CompressProgress cb) throws IOException {
        int count = 0;
        if (f.isDirectory()) {
            TarArchiveEntry e = new TarArchiveEntry(inside + "/");
            e.setModTime(f.lastModified());
            t.putArchiveEntry(e);
            t.closeArchiveEntry();
            count++;
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) count += addToTar(t, k, inside + "/" + k.getName(), cb);
            }
        } else {
            TarArchiveEntry e = new TarArchiveEntry(inside);
            e.setSize(f.length());
            e.setModTime(f.lastModified());
            t.putArchiveEntry(e);
            try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) t.write(buf, 0, n);
            }
            t.closeArchiveEntry();
            count++;
        }
        if (cb != null) cb.onFile(count, 0);
        return count;
    }

    private static InputStream openCompressed(File f) throws IOException {
        String e = ext(f);
        if (e.equals("gz") || e.equals("tgz")) return new GzipCompressorInputStream(new BufferedInputStream(new FileInputStream(f)), true);
        if (e.equals("bz2")) return new BZip2CompressorInputStream(new BufferedInputStream(new FileInputStream(f)), true);
        if (e.equals("xz")) return new XZInputStream(new BufferedInputStream(new FileInputStream(f)));
        if (e.equals("lzma")) return new LZMACompressorInputStream(new BufferedInputStream(new FileInputStream(f)));
        if (e.equals("lz4")) return new FramedLZ4CompressorInputStream(new BufferedInputStream(new FileInputStream(f)));
        if (e.equals("sz")) return new FramedSnappyCompressorInputStream(new BufferedInputStream(new FileInputStream(f)));
        if (e.equals("z")) return new ZCompressorInputStream(new BufferedInputStream(new FileInputStream(f)));
        return new BufferedInputStream(new FileInputStream(f));
    }

    private static String stripCompressSuffix(String name) {
        String n = name;
        String lower = n.toLowerCase(Locale.US);
        for (String s : new String[]{".tar.gz", ".tar.bz2", ".tar.xz", ".tar.lzma", ".tar.lz4", ".tgz",
                                     ".gz", ".bz2", ".xz", ".lzma", ".lz4", ".sz", ".z"}) {
            if (lower.endsWith(s)) return n.substring(0, n.length() - s.length()) + (s.startsWith(".tar") || s.equals(".tgz") ? ".tar" : "");
        }
        return n;
    }

    // --------------------------------------------------------------------- zip

    /** Zip the given files/folders into dest. Returns number of entries written. */
    public static int createZip(List<File> src, File dest) throws IOException {
        int count = 0;
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(dest)))) {
            for (File f : src) count += addToZip(z, f, f.getName());
        }
        return count;
    }

    private static int addToZip(ZipOutputStream z, File f, String inside) throws IOException {
        int count = 0;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null && kids.length > 0) {
                for (File k : kids) count += addToZip(z, k, inside + "/" + k.getName());
            } else {
                z.putNextEntry(new ZipEntry(inside + "/")); z.closeEntry(); count++;
            }
        } else {
            z.putNextEntry(new ZipEntry(inside));
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
            }
            z.closeEntry(); count++;
        }
        return count;
    }

    // ------------------------------------------------------------------ helpers

    private static long copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        long total = 0; int n;
        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); total += n; }
        return total;
    }

    private static File safeTarget(File outDir, String name) throws IOException {
        String clean = name.replace('\\', '/');
        while (clean.startsWith("/")) clean = clean.substring(1);
        File target = new File(outDir, clean);
        String root = outDir.getCanonicalPath();
        String canon = target.getCanonicalPath();
        if (!canon.equals(root) && !canon.startsWith(root + File.separator)) return null;
        return target;
    }

    private static void ensureParent(File f) {
        File p = f.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
    }

    private static void ensureDir(File outDir, String name, Result r) {
        try {
            File d = safeTarget(outDir, name);
            if (d != null) { d.mkdirs(); r.dirs++; }
        } catch (IOException ignored) { }
    }
}
