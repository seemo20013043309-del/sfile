package com.suleiman.sfile;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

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
        if (e.equals("zip") || e.equals("rar") || e.equals("7z") || e.equals("tar")) return e;
        if (e.equals("gz") || e.equals("bz2") || e.equals("xz")) return e;
        return "";
    }

    // ------------------------------------------------------------------ listing

    public static List<Entry> list(File f) throws Exception {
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
            try (Archive a = new Archive(f)) {
                for (FileHeader h : a.getFileHeaders()) {
                    out.add(new Entry(h.getFileName(), h.getFullUnpackSize(), h.isDirectory()));
                }
            }
        } else if (k.equals("7z")) {
            try (SevenZFile z = new SevenZFile(f)) {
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
    }

    // ---------------------------------------------------------------- extracting

    public static Result extractAll(File archive, File outDir) {
        return extract(archive, outDir, null);
    }

    /** extract=null means everything; otherwise only entries whose name is in the set. */
    public static Result extract(File archive, File outDir, java.util.Set<String> only) {
        Result r = new Result();
        if (!outDir.exists() && !outDir.mkdirs()) {
            r.failed++;
            r.errors.add("Cannot create " + outDir.getAbsolutePath());
            return r;
        }
        String k = kind(archive);
        try {
            if (k.equals("zip")) extractZip(archive, outDir, only, r);
            else if (k.equals("rar")) extractRar(archive, outDir, only, r);
            else if (k.equals("7z")) extract7z(archive, outDir, only, r);
            else if (k.equals("tar")) extractTar(new TarArchiveInputStream(new BufferedInputStream(new FileInputStream(archive))), outDir, only, r);
            else if (k.equals("gz") || k.equals("bz2") || k.equals("xz")) extractCompressed(archive, outDir, only, r);
        } catch (Throwable t) {
            r.failed++;
            r.errors.add(t.getClass().getSimpleName() + ": " + t.getMessage());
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
                } catch (Exception ex) { r.failed++; r.errors.add(e.getName() + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extractRar(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
        try (Archive a = new Archive(f)) {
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
                } catch (Exception ex) { r.failed++; r.errors.add(name + ": " + ex.getMessage()); }
            }
        }
    }

    private static void extract7z(File f, File outDir, java.util.Set<String> only, Result r) throws Exception {
        try (SevenZFile z = new SevenZFile(f)) {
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
                } catch (Exception ex) { r.failed++; r.errors.add(e.getName() + ": " + ex.getMessage()); }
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
                } catch (Exception ex) { r.failed++; r.errors.add(e.getName() + ": " + ex.getMessage()); }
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

    private static InputStream openCompressed(File f) throws IOException {
        String e = ext(f);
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
