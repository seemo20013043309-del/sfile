package com.suleiman.sfile;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.tukaani.xz.XZInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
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
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZOutputStream;

/**
 * Archive reading for zip, rar, 7z, tar, tar.gz, gz, bz2 and xz, plus zip creation.
 * Pure Java: java.util.zip for zip, junrar for rar, commons-compress (+xz) for 7z/tar/bz2.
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
        String n = f.getName().toLowerCase(Locale.US);
        if (n.endsWith(".tar.gz") || n.endsWith(".tar.bz2") || n.endsWith(".tar.xz")) return true;
        String e = ext(f);
        return e.equals("zip") || e.equals("rar") || e.equals("7z") || e.equals("tar")
                || e.equals("tgz") || e.equals("gz") || e.equals("bz2") || e.equals("xz");
    }

    /** "zip", "rar", "7z", "tar", "gz", "bz2", "xz" or "" for something else. */
    public static String kind(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        if (n.endsWith(".tar.gz") || n.endsWith(".tgz")) return "gz";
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
        if (e.equals("gz") || e.equals("bz2") || e.equals("xz")) return e;
        return sniffKind(f);
    }

    /** Identify by magic bytes when the name gives nothing (plain .001 volumes, temp files). */
    private static String sniffKind(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[6];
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
                try (ZipFile z = new ZipFile(f)) {
                    Enumeration<? extends ZipEntry> en = z.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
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
            } else if (k.equals("tar")) {
            try (TarArchiveInputStream t = new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                TarArchiveEntry e;
                while ((e = t.getNextTarEntry()) != null) out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
            }
        } else if (k.equals("gz") || k.equals("bz2") || k.equals("xz")) {
            // single stream or tar inside: try tar, else one entry named after the file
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
            if (k.equals("zip")) extractZip(archive, outDir, only, r);
            else if (k.equals("rar")) extractRar(archive, outDir, only, r, password);
            else if (k.equals("7z")) extract7z(archive, outDir, only, r, password);
            else if (k.equals("tar")) extractTar(new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(archive))), outDir, only, r);
            else if (k.equals("gz") || k.equals("bz2") || k.equals("xz")) extractCompressed(archive, outDir, only, r);
        } catch (Throwable t) {
            r.failed++;
            r.errors.add(t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            if (merged != null) merged.delete();
        }
        return r;
    }

    private static void extractZip(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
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

    private static void extractCompressed(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
        String base = stripCompressSuffix(f.getName());
        // tar inside?
        boolean isTar = base.toLowerCase(Locale.US).endsWith(".tar");
        if (isTar) {
            extractTar(new TarArchiveInputStream(openCompressed(f)), outDir, only, r);
            return;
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
    public static final String[] COMPRESS_FORMATS = {"7z", "zip", "tar", "tar.gz", "tar.bz2", "tar.xz"};

    /**
     * Compress src into dest. Directories are walked recursively. Returns the number
     * of files written. With splitBytes > 0 the archive is chunked into
     * dest.001, dest.002, … and the single file is removed.
     */
    public static int compress(List<File> src, File dest, CompressOpts o, CompressProgress cb) throws Exception {
        int count;
        if ("7z".equals(o.format)) count = write7z(src, dest, o, cb);
        else if ("zip".equals(o.format)) count = writeZip(src, dest, o, cb);
        else if (o.format.startsWith("tar")) count = writeTar(src, dest, o, cb);
        else throw new IOException("Unknown format: " + o.format);
        if (o.splitBytes > 0) splitIntoVolumes(dest, o.splitBytes);
        return count;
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

    private static InputStream openCompressed(File f) throws IOException {        String e = ext(f);
        if (e.equals("gz") || e.equals("tgz")) return new GzipCompressorInputStream(new BufferedInputStream(new FileInputStream(f)), true);
        if (e.equals("bz2")) return new BZip2CompressorInputStream(new BufferedInputStream(new FileInputStream(f)), true);
        if (e.equals("xz")) return new XZInputStream(new BufferedInputStream(new FileInputStream(f)));
        return new BufferedInputStream(new FileInputStream(f));
    }

    private static String stripCompressSuffix(String name) {
        String n = name;
        String lower = n.toLowerCase(Locale.US);
        for (String s : new String[]{".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".gz", ".bz2", ".xz"}) {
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
