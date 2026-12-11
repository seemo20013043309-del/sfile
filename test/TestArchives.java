package com.suleiman.sfile;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class TestArchives {
  static File tree;
  static int pass = 0, fail = 0;

  public static void main(String[] a) throws Exception {
    tree = new File("/tmp/jt2/tree");
    buildTree();
    List<File> src = Collections.singletonList(tree);

    // 1. 7z normal -> extract with p7zip
    run("7z normal vs p7zip", () -> {
      Archives.CompressOpts o = o("7z", 5, null, 0);
      int n = Archives.compress(src, f("/tmp/jt2/t.7z"), o, null);
      assertEquals(7, n);
      delDir(new File("/tmp/jt2/out1"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/t.7z"), f("/tmp/jt2/out1"), null, null);
      assertEquals(0, r.failed);
      diff(tree, new File("/tmp/jt2/out1/tree"));
    });

    // 2. 7z AES-256 ultra with password -> p7zip -p extracts
    run("7z AES ultra + password vs p7zip", () -> {
      Archives.CompressOpts o = o("7z", 9, "hunter2", 0);
      Archives.compress(src, f("/tmp/jt2/enc.7z"), o, null);
      Process p = new ProcessBuilder("7z", "x", "-phunter2", "-o/tmp/jt2/out2", "-y", "/tmp/jt2/enc.7z").redirectErrorStream(true).start();
      String out = new String(p.getInputStream().readAllBytes());
      assertEquals(0, p.waitFor());
      diff(tree, new File("/tmp/jt2/out2/tree"));
    });

    // 3. p7zip creates AES 7z -> our engine extracts with password
    run("p7zip AES 7z -> our extract", () -> {
      Process p = new ProcessBuilder("7z", "a", "-phunter2", "/tmp/jt2/penc.7z", "/tmp/jt2/tree").redirectErrorStream(true).start();
      assertEquals(0, p.waitFor());
      delDir(new File("/tmp/jt2/out3"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/penc.7z"), f("/tmp/jt2/out3"), null, "hunter2");
      assertEquals(0, r.failed);
      System.out.println("   out3 layout: " + new java.io.File("/tmp/jt2/out3").exists() + " files=" + count(new File("/tmp/jt2/out3")));
      diff(tree, findTree(new File("/tmp/jt2/out3")));
    });

    // 4. our engine on encrypted archive without password -> PasswordRequiredException surfaces
    run("no-password error on encrypted 7z", () -> {
      Archives.Result r = Archives.extract(f("/tmp/jt2/penc.7z"), f("/tmp/jt2/out4"), null, null);
      if (r.failed == 0) throw new AssertionError("expected failure");
      String e = r.errors.get(0).toLowerCase();
      if (!e.contains("password") && !e.contains("encrypt")) throw new AssertionError("wrong error: " + r.errors.get(0));
    });

    // 5. wrong password fails cleanly (0-byte entries carry no encrypted stream,
    //    so they extract under any password; nothing non-empty may come out)
    run("wrong password fails", () -> {
      delDir(new File("/tmp/jt2/out5"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/penc.7z"), f("/tmp/jt2/out5"), null, "nope");
      if (r.errors.isEmpty()) throw new AssertionError("wrong password not reported: files=" + r.files);
      for (File k : new File[]{f("/tmp/jt2/out5/tree/a.txt"), f("/tmp/jt2/out5/tree/sub/b.txt"), f("/tmp/jt2/out5/tree/sub/deep/binary.dat")})
        if (k.exists() && k.length() > 0) throw new AssertionError("wrong password extracted data: " + k);
    });

    // 6. zip levels + roundtrip
    run("zip ultra roundtrip", () -> {
      Archives.CompressOpts o = o("zip", 9, null, 0);
      Archives.compress(src, f("/tmp/jt2/t.zip"), o, null);
      delDir(new File("/tmp/jt2/out6"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/t.zip"), f("/tmp/jt2/out6"), null, null);
      assertEquals(0, r.failed);
      diff(tree, new File("/tmp/jt2/out6/tree"));
    });

    // 7. tar.gz / tar.bz2 / tar.xz roundtrips
    for (String fmt : new String[]{"tar", "tar.gz", "tar.bz2", "tar.xz"}) {
      final String ff = fmt;
      run(fmt + " roundtrip", () -> {
        Archives.CompressOpts o = o(ff, 5, null, 0);
        Archives.compress(src, f("/tmp/jt2/t." + ff), o, null);
        delDir(new File("/tmp/jt2/out_" + ff));
        Archives.Result r = Archives.extract(f("/tmp/jt2/t." + ff), f("/tmp/jt2/out_" + ff), null, null);
        assertEquals(0, r.failed);
        diff(tree, new File("/tmp/jt2/out_" + ff + "/tree"));
      });
    }

    // 8. split volumes: create 7z split at 2KB, our merge+extract roundtrip
    run("split 7z merge roundtrip", () -> {
      Archives.CompressOpts o = o("7z", 0, null, 256);
      Archives.compress(src, f("/tmp/jt2/split.7z"), o, null);
      if (f("/tmp/jt2/split.7z.002").length() == 0) throw new AssertionError("no second volume");
      if (f("/tmp/jt2/split.7z").exists()) throw new AssertionError("whole file not removed");
      delDir(new File("/tmp/jt2/out8"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/split.7z.001"), f("/tmp/jt2/out8"), null, null);
      assertEquals(0, r.failed);
      diff(tree, new File("/tmp/jt2/out8/tree"));
    });

    // 9. p7zip extracts our split volumes
    run("p7zip extracts our split", () -> {
      Process p = new ProcessBuilder("7z", "x", "-o/tmp/jt2/out9", "-y", "/tmp/jt2/split.7z.001").redirectErrorStream(true).start();
      String out = new String(p.getInputStream().readAllBytes());
      assertEquals(0, p.waitFor());
      diff(tree, new File("/tmp/jt2/out9/tree"));
    });

    // 10. zip no-compression level
    run("zip no compression", () -> {
      Archives.CompressOpts o = o("zip", 0, null, 0);
      Archives.compress(src, f("/tmp/jt2/store.zip"), o, null);
      delDir(new File("/tmp/jt2/out10"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/store.zip"), f("/tmp/jt2/out10"), null, null);
      assertEquals(0, r.failed);
      diff(tree, new File("/tmp/jt2/out10/tree"));
    });

    // ---- new formats ----

    // 11. single-file compressors: gz/bz2/xz/lzma/lz4 roundtrip, name keeps the extension
    for (String fmt : new String[]{"gz", "bz2", "xz", "lzma", "lz4"}) {
      final String ff = fmt;
      run("single-file " + ff + " roundtrip", () -> {
        Archives.CompressOpts o = o(ff, 6, null, 0);
        Archives.compress(Collections.singletonList(f("/tmp/jt2/tree/a.txt")), f("/tmp/jt2/sf/a.txt." + ff), o, null);
        delDir(new File("/tmp/jt2/outsf_" + ff));
        Archives.Result r = Archives.extract(f("/tmp/jt2/sf/a.txt." + ff), f("/tmp/jt2/outsf_" + ff), null, null);
        assertEquals(0, r.failed);
        assertEquals("hello archive roundtrip\n", new String(Files.readAllBytes(new File("/tmp/jt2/outsf_" + ff + "/a.txt").toPath()), "UTF-8"));
      });
    }

    // 12. multi-file with a single compressor -> tar wrapper (tar.lz4 / tar.gz via gz format)
    run("multi-file tar.lz4 roundtrip", () -> {
      Archives.CompressOpts o = o("lz4", 0, null, 0);
      Archives.compress(src, f("/tmp/jt2/tree.tar.lz4"), o, null);
      delDir(new File("/tmp/jt2/outtlz4"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/tree.tar.lz4"), f("/tmp/jt2/outtlz4"), null, null);
      assertEquals(0, r.failed);
      diff(tree, new File("/tmp/jt2/outtlz4/tree"));
    });

    // 13. cpio created by python (newc) -> our extract
    run("cpio extract", () -> {
      new File("/tmp/jt2/sf").mkdirs();
      Process p = new ProcessBuilder("python3", "/tmp/jt2/mkcpio.py", "/tmp/jt2/sf/t.cpio").redirectErrorStream(true).start();
      String outp = new String(p.getInputStream().readAllBytes());
      assertEquals(0, p.waitFor());
      delDir(new File("/tmp/jt2/outcpio"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.cpio"), f("/tmp/jt2/outcpio"), null, null);
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outcpio")));
    });

    // 14. cpio.gz -> our extract (decompress then cpio)
    run("cpio.gz extract", () -> {
      Process p = new ProcessBuilder("gzip", "-c", "/tmp/jt2/sf/t.cpio").redirectOutput(new File("/tmp/jt2/sf/t.cpio.gz")).start();
      assertEquals(0, p.waitFor());
      delDir(new File("/tmp/jt2/outcpiogz"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.cpio.gz"), f("/tmp/jt2/outcpiogz"), null, null);
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outcpiogz")));
    });

    // 15. ar created by binutils ar -> our extract
    run("ar extract", () -> {
      Process p = new ProcessBuilder("ar", "rc", "/tmp/jt2/sf/t.ar", "/tmp/jt2/tree/a.txt", "/tmp/jt2/tree/empty.txt").start();
      assertEquals(0, p.waitFor());
      delDir(new File("/tmp/jt2outar"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.ar"), f("/tmp/jt2/outar"), null, null);
      assertEquals(0, r.failed);
      assertEquals("hello archive roundtrip\n", new String(Files.readAllBytes(new File("/tmp/jt2/outar/a.txt").toPath()), "UTF-8"));
    });

    // 16. deb is an ar: detect via extension
    run("deb detect + extract", () -> {
      Files.copy(new File("/tmp/jt2/sf/t.ar").toPath(), new File("/tmp/jt2/sf/t.deb").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      assertEquals("ar", Archives.kind(f("/tmp/jt2/sf/t.deb")));
      delDir(new File("/tmp/jt2/outdeb"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.deb"), f("/tmp/jt2/outdeb"), null, null);
      assertEquals(0, r.failed);
      assertEquals(2, r.files);
    });

    // 17. jar created by the JDK jar tool -> extract as zip
    run("jar extract", () -> {
      Process p = new ProcessBuilder("jar", "cf", "/tmp/jt2/sf/t.jar", "-C", "/tmp/jt2", "tree").start();
      assertEquals(0, p.waitFor());
      assertEquals("zip", Archives.kind(f("/tmp/jt2/sf/t.jar")));
      delDir(new File("/tmp/jt2/outjar"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.jar"), f("/tmp/jt2/outjar"), null, null);
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outjar")));
    });

    // 18. zip with a cbz name -> detected as zip
    run("cbz (zip alias) extract", () -> {
      Files.copy(f("/tmp/jt2/store.zip").toPath(), f("/tmp/jt2/sf/t.cbz").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      assertEquals("zip", Archives.kind(f("/tmp/jt2/sf/t.cbz")));
      delDir(new File("/tmp/jt2/outcbz"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.cbz"), f("/tmp/jt2/outcbz"), null, null);
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outcbz")));
    });

    // 19. rar5 (junrar) -> our extract
    run("rar5 extract", () -> {
      assertEquals("rar", Archives.kind(f("/tmp/jt2/rar5.rar")));
      delDir(new File("/tmp/jt2/outrar5"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/rar5.rar"), f("/tmp/jt2/outrar5"), null, null);
      assertEquals(0, r.failed);
      assertEquals(2, r.files);
    });

    // 20. snappy framed roundtrip (engine-level, via compressor classes)
    run("snappy extract", () -> {
      // create with commons-compress FramedSnappyCompressorOutputStream
      java.lang.reflect.Constructor<?> c = Class.forName("org.apache.commons.compress.compressors.snappy.FramedSnappyCompressorOutputStream")
              .getConstructor(OutputStream.class);
      try (OutputStream out = (OutputStream) c.newInstance(new FileOutputStream("/tmp/jt2/sf/t.sz"));
           InputStream in = new FileInputStream("/tmp/jt2/tree/a.txt")) {
        byte[] buf = new byte[4096]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      }
      assertEquals("snappy", Archives.kind(f("/tmp/jt2/sf/t.sz")));
      delDir(new File("/tmp/jt2/outsnap"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/t.sz"), f("/tmp/jt2/outsnap"), null, null);
      assertEquals(0, r.failed);
      assertEquals("hello archive roundtrip\n", new String(Files.readAllBytes(new File("/tmp/jt2/outsnap/t").toPath()), "UTF-8"));
    });

    // 21. encrypted zips: ZipCrypto and WinZip AES-256, made by p7zip
    run("zip ZipCrypto extract", () -> {
      Process p = new ProcessBuilder("7z", "a", "-tzip", "-phunter2", "-mem=ZipCrypto", "/tmp/jt2/sf/enc1.zip", "/tmp/jt2/tree").redirectErrorStream(true).start();
      String outp = new String(p.getInputStream().readAllBytes());
      assertEquals(0, p.waitFor());
      assertEquals(true, Archives.isEncrypted(f("/tmp/jt2/sf/enc1.zip")));
      delDir(new File("/tmp/jt2/outzc"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/enc1.zip"), f("/tmp/jt2/outzc"), null, "hunter2");
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outzc")));
    });

    run("zip AES-256 extract", () -> {
      Process p = new ProcessBuilder("7z", "a", "-tzip", "-phunter2", "-mem=AES256", "/tmp/jt2/sf/enc2.zip", "/tmp/jt2/tree").redirectErrorStream(true).start();
      String outp = new String(p.getInputStream().readAllBytes());
      assertEquals(0, p.waitFor());
      assertEquals(true, Archives.isEncrypted(f("/tmp/jt2/sf/enc2.zip")));
      delDir(new File("/tmp/jt2/outaes"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/enc2.zip"), f("/tmp/jt2/outaes"), null, "hunter2");
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outaes")));
    });

    run("encrypted zip wrong password fails", () -> {
      delDir(new File("/tmp/jt2/outwp"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/sf/enc1.zip"), f("/tmp/jt2/outwp"), null, "wrong");
      if (r.files > 0) throw new AssertionError("wrong password extracted " + r.files + " files");
      if (r.errors.isEmpty()) throw new AssertionError("no error reported");
    });

    run("7z isEncrypted detection", () -> {
      assertEquals(true, Archives.isEncrypted(f("/tmp/jt2/penc.7z")));
      assertEquals(false, Archives.isEncrypted(f("/tmp/jt2/t.7z")));
    });

    // 32. our engine creates AES-256 zip -> our engine extracts with password
    run("zip AES-256 create -> our extract", () -> {
      Archives.CompressOpts o = o("zip", 5, "hunter2", 0);
      int n = Archives.compress(src, f("/tmp/jt2/encw.zip"), o, null);
      assertEquals(7, n);
      assertEquals(true, Archives.isEncrypted(f("/tmp/jt2/encw.zip")));
      delDir(new File("/tmp/jt2/outz"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/encw.zip"), f("/tmp/jt2/outz"), null, "hunter2");
      assertEquals(0, r.failed);
      diff(tree, findTree(new File("/tmp/jt2/outz")));
    });

    // 33. 7-Zip reads our AES zip
    run("our AES zip vs 7z", () -> {
      delDir(new File("/tmp/jt2/outz7"));
      Process p = new ProcessBuilder("7z", "x", "-phunter2", "-o/tmp/jt2/outz7", "-y", "/tmp/jt2/encw.zip").redirectErrorStream(true).start();
      String out = new String(p.getInputStream().readAllBytes());
      assertEquals(0, p.waitFor());
      diff(tree, findTree(new File("/tmp/jt2/outz7")));
    });

    // 34. wrong password on our AES zip fails, nothing extracts
    run("our AES zip wrong password fails", () -> {
      delDir(new File("/tmp/jt2/outzw"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/encw.zip"), f("/tmp/jt2/outzw"), null, "nope");
      if (r.errors.isEmpty()) throw new AssertionError("wrong password accepted: files=" + r.files);
      String e = String.join(" ", r.errors).toLowerCase();
      if (!e.contains("password")) throw new AssertionError("wrong error: " + e);
      File leak = new File("/tmp/jt2/outzw/tree/a.txt");
      if (leak.exists() && leak.length() > 0) throw new AssertionError("plaintext leaked");
    });

    // 35. no password -> PasswordRequiredException surfaces
    run("our AES zip no-password error", () -> {
      delDir(new File("/tmp/jt2/outzn"));
      Archives.Result r = Archives.extract(f("/tmp/jt2/encw.zip"), f("/tmp/jt2/outzn"), null, null);
      if (r.failed == 0) throw new AssertionError("expected failure");
      String e = r.errors.get(0).toLowerCase();
      if (!e.contains("password") && !e.contains("encrypt")) throw new AssertionError("wrong error: " + r.errors.get(0));
    });

    // 36. empty + binary + unicode files round-trip through the AES zip
    run("our AES zip edge files", () -> {
      assertEquals(4, count(findTree(new File("/tmp/jt2/outz"))));
    });

    System.out.println("PASS=" + pass + " FAIL=" + fail);
    System.exit(fail == 0 ? 0 : 1);
  }

  interface Task { void go() throws Exception; }
  static void run(String name, Task t) {
    try { t.go(); pass++; System.out.println("OK   " + name); }
    catch (Throwable e) { fail++; System.out.println("FAIL " + name + " -> " + e); }
  }

  static int count(File d) { if (d == null || !d.exists()) return 0; int n = 0; for (File k : d.listFiles()) n += k.isDirectory() ? count(k) : 1; return n; }
  static File findTree(File d) {
    if (d.isDirectory()) {
      if (d.getName().equals("tree")) return d;
      File[] kids = d.listFiles();
      if (kids != null) for (File k : kids) { File r = findTree(k); if (r != null) return r; }
    }
    return null;
  }
  static void assertEquals(Object want, Object got) { if (!want.equals(got)) throw new AssertionError("want " + want + " got " + got); }
  static File f(String s) { return new File(s); }
  static void buildTree() throws Exception {
    new File(tree, "sub/deep").mkdirs();
    w(new File(tree, "a.txt"), "hello archive roundtrip\n");
    w(new File(tree, "sub/b.txt"), "nested content with unicode: حمادة ✓\n");
    byte[] bin = new byte[300_000];
    for (int i = 0; i < bin.length; i++) bin[i] = (byte) (i * 31 % 251);
    Files.write(new File(tree, "sub/deep/binary.dat").toPath(), bin);
    w(new File(tree, "empty.txt"), "");
  }
  static void w(File f, String s) throws Exception { Files.write(f.toPath(), s.getBytes("UTF-8")); }
  static void diff(File a, File b) throws Exception {
    Process p = new ProcessBuilder("diff", "-r", a.getPath(), b.getPath()).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes());
    if (p.waitFor() != 0) throw new AssertionError("diff: " + out);
  }
  static void delDir(File d) {
    if (d.isDirectory()) for (File k : d.listFiles()) delDir(k);
    d.delete();
  }
  static Archives.CompressOpts o(String fmt, int level, String pw, long split) {
    Archives.CompressOpts o = new Archives.CompressOpts();
    o.format = fmt; o.level = level; o.password = pw; o.splitBytes = split;
    return o;
  }
}
