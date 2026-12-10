# Sfile — file manager for Android (built on this phone, no Gradle)

Package: `com.suleiman.sfile` · version 1.4 (code 5) · minSdk 26 · targetSdk 34
Built: 2026-12-10 · signed `CN=File Pilot` (project keystore below)

## Why this exists
User asked for an app like File Manager + (`com.alphainventor.filemanager` 3.8.2, a Morphe
re-sign worked on earlier with Craft Anything). This is a from-scratch, plain-Java Android
app — no AndroidX, no Kotlin, no third-party SDKs, no ads, no analytics.

## Toolchain (this sandbox)
Java 21 is broken here (`Failed to mark memory page as executable`). Java 17 works.
`javac` from 17 is not installed, so the build compiles with **ecj**:

- compiler: `java -jar /root/.buddy/work/tools/ecj.jar -source 8 -target 8`
- platform jar: `/root/.buddy/work/tools/android-34.jar`
- d8/apksigner: `/root/.buddy/work/tools/android-15/` (scripts run on Java 17)
- aapt2: `/usr/bin/aapt2`, zipalign: `/usr/bin/zipalign`
- Build: `./build.sh` → `build/app.apk`

## Keystore
`filepilot.keystore`, alias `filepilot`, password in `filepilot.pass`.

## Source layout
```
AndroidManifest.xml
res/values/strings.xml, res/drawable/ic_launcher.xml
java/com/suleiman/sfile/
  MainActivity.java        home dashboard + browser + all file ops + open routing
  SettingsActivity.java    settings screen
  SettingsStore.java       SharedPreferences wrapper
  HttpShareServer.java     read-only LAN web server (token in every URL)
  FileContentProvider.java content:// provider for open-with / share
  Mime.java                mime types, format classifiers, sizes, dates, icons
  Archives.java            zip / rar / 7z / tar / gz / bz2 / xz list + extract, zip create
  ArchiveActivity.java     archive browser, extract all / here / one entry
  TextViewerActivity.java  text + docx / xlsx / pptx reader (OOXML unzipped)
  ImageViewerActivity.java image viewer, pinch zoom, prev/next in folder
  PdfViewerActivity.java   PDF renderer (framework PdfRenderer)
  MediaActivity.java       audio player (MediaPlayer) and video player (VideoView)
libs/                      junrar 8.1.2, commons-compress 1.20, xz 1.9, slf4j 2.0.13 (+nop)
```

## Libraries (bundled in the APK, all pure Java, no native code)
- `junrar-8.1.2` — RAR 4 **and** RAR 5 reading. (7.5.5 rejects RAR5: don't downgrade.)
- `commons-compress-1.20` — 7z, tar, gzip, bzip2. **1.26.x needs commons-io for its
  SevenZFile.Builder**, so it is pinned to 1.20 which still has `new SevenZFile(File)`.
- `xz-1.9` — LZMA2 streams inside 7z and `.xz` files.
- `slf4j-api` + `slf4j-nop` — junrar logs through slf4j; the nop provider keeps logcat
  quiet. Its `META-INF/services` line is injected into the APK by `build.sh`.
- `build.sh` strips `META-INF/` and `module-info.class` from the jars before d8 (d8 chokes
  on multi-release jars) and passes them as extra d8 inputs, so the classes land in
  classes.dex (~990 KB).

## Features
- Home dashboard: used/free storage, % used, category tiles, bookmarks, tools.
- Categories: Images, Audio, Videos, Documents, Apps (APK) — recursive scan, newest first.
- **APK rows show the app's real launcher icon and label (1.4)**: icon + label are read
  out of the .apk with `getPackageArchiveInfo` + `ApplicationInfo.loadIcon` (sourceDir and
  publicSourceDir set to the archive path), decoded on a 2-thread pool, cached per path and
  shown in every list, including the Apps category.
- New files: newest 200 files under internal storage.
- Browser: sort (6 modes), search (BFS, 500 hits / 60k dirs cap), hidden-file toggle.
- File ops: open, open with…, share, rename, delete, details, copy path.
- **Copy / cut (rebuilt in 1.4)**:
  - multi-item clipboard, kept in SharedPreferences so it survives rotation, theme change
    and an app restart (dead paths are dropped on restore)
  - clipboard strip above the list: `📋 3 items cut → Download` with *Paste here*,
    *Copy to… / Move to…* and ✕ to clear
  - second strip for multi-select: long-press a row (or More ▸ Select items) enters
    selection mode, taps toggle rows, then Copy / Cut / Delete / Done on the selected set
  - paste asks *Keep both / Replace / Skip those* when names collide, shows per-item
    progress, refuses to copy a folder into itself or its own subfolder, and moves
    across storage with rename-then-copy+delete
  - *Copy to…* / *Move to…* opens a folder picker that walks the tree before transferring
- **Archives (new in 1.3)**: tap or long-press a zip/rar/7z/tar/tar.gz/tgz/gz/bz2/xz →
  archive browser (entry list, sizes, count) with *Extract all → <name>*, *Extract here*
  and long-press-one-to-extract. Every extracted path is canonicalised and refused if it
  would land outside the target folder (zip-slip guard, verified).
- **Viewers (new in 1.3)**:
  - images (jpg/png/webp/gif/bmp/heic): in-app, pinch zoom, drag, ◀ ▶ through the folder
  - PDF: in-app page renderer
  - audio (mp3/m4a/aac/ogg/flac/wav/opus…): in-app player with seek bar
  - video (mp4/mkv/webm/avi/mov/3gp…): in-app VideoView player with media controls
  - text/code/json/csv/log/md…: in-app text viewer, selectable, 2 MB cap
  - docx / xlsx / pptx: text extracted from the OOXML inside the zip, in-app
  - legacy .doc/.xls/.ppt, everything else: system chooser via `content://` provider
- Recycle Bin: deletes move to `files/trash` with a `.path` sidecar; Restore / Delete
  permanently from the item menu. Settings toggles + Empty Recycle Bin.
- Bookmarks: add from Settings, long-press folder menu, or More menu.
- Storage analyzer: top-level folder sizes, used/free.
- Access from network: read-only HTTP server, random 8-char token, port 8787, stop button.
- Settings: theme (system/light/dark), hidden files, recycle toggles, nav bar, size unit
  (auto/KB/MB/GB), date format, bookmarks, all-files-access shortcut, about.

## Verified
- Archive engine, headless on Linux with the same classes the APK ships (Java 17):
  - zip, 7z, tar.gz, gz, bz2, xz: list + extract, byte-identical output (md5 checked)
  - rar4 (tika.rar, 9 files incl. subfolder) and **rar5**: list + extract OK
  - `../../escaped.txt` entry → `Blocked`, nothing written outside the target
- APK: `aapt2 dump badging` = `com.suleiman.sfile` code 4 / 1.3, targetSdk 34; manifest
  carries all 7 activities; classes.dex contains junrar 8.1.2, SevenZFile, all viewers.
- On device (earlier builds): installs in place same signature, launches, real storage
  numbers, Images scan 801 files, browsed `/storage/emulated/0`, created a file, Settings.
- 1.4: APK compiles clean, dex carries the clipboard/selection/icon code. NOT exercised on
  device yet (phone locked at build time): the new clipboard strips, conflict dialog,
  folder picker, and APK icon decoding still need a real run.
- NOT yet exercised on device for 1.3: extracting a real archive from the UI and each
  viewer (engine itself was verified headless).

## Test in under a minute
1. Put a zip/rar/7z in Download → tap it → archive opens with the entry list → *Extract all*.
2. Tap an image → in-app viewer, pinch to zoom, ◀ ▶ to move through the folder.
3. Tap an mp3 / mp4 → in-app player starts; tap a PDF → pages render in-app.
4. Long-press a throwaway file → Delete → Home → Recycle Bin → long-press → Restore.

## 1.5 (code 6) — APK-listing crash hunt
- Crash report from the user: "There is crash when it see apks file". No stack trace was
  available, so two things were done:
  1. **Crash logging**: `CrashLog.install()` (called first thing in `MainActivity.onCreate`)
     writes any uncaught exception with time, thread and full stack to
     `/sdcard/Android/data/com.suleiman.sfile/files/last-crash.txt`. Read it after a crash:
     `adb shell cat /sdcard/Android/data/com.suleiman.sfile/files/last-crash.txt`.
  2. **The likely cause, fixed**: APK icons were kept as full-size `Drawable`s in an
     unbounded `HashMap`. The Apps (APK) category scans up to 800 files, so opening it
     decoded ~800 launcher icons at full resolution and held them forever → out of memory.
     Now every icon is rendered once into a small (~40dp) bitmap and kept in an `LruCache`
     bounded to max(4 MB, min(16 MB, heap/10)); eviction just re-decodes.
- Also hardened, so a bad APK can no longer take the app down:
  - `isApk` uses `isFile()` (not `!isDirectory()`), so nothing odd slips through
  - unreadable/empty (<64 B) .apk files are skipped and remembered in `apkFailed`
  - `icon == 0` and any `Resources` throw → generic default icon instead
  - label from `getApplicationLabel`, dropped when it is just the package name
  - `iconPool.execute` wrapped (pool shutdown while a row is being drawn)
  - the whole per-row body of `FileAdapter.getView` is guarded: a failing row degrades to a
    plain name + size instead of a crash
- Builds clean (471418 B), dex carries `CrashLog`, `toSmallBitmap`, `apkFailed`.
- NOT installed yet: phone was locked at build time. Install `Downloads/Buddy/Sfile-1.5.apk`
  (or let Buddy install it), open a folder with .apk files and the Apps category, then check
  the list shows real icons/labels and no crash; if it still dies, pull last-crash.txt.
