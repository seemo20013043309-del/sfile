# Sfile 2.0 — session notes (hi-397b95), WebDAV + crash resolution

## WebDAV client — DONE, verified end to end
- Android's HttpURLConnection rejects PROPFIND/MKCOL/MOVE ("Expected one of
  [OPTIONS, GET, HEAD, POST, PUT, DELETE, TRACE, PATCH]") — so does the JVM.
  WebDavClient.java was rewritten over raw sockets: HTTP/1.1, Connection: close,
  Content-Length + chunked decoding, Basic auth, https via SSLSocket.
- Bugs found and fixed via JVM test (RunDav vs python DAV server :5005):
  1. Empty basePath + root path produced a double-space request line -> 400.
     Fix: fullPath/destPath default to "/" and always get a leading "/".
  2. MOVE Destination was built as host + basePath + name, which with an empty
     basePath concatenated to "hostdav-ren.txt" (file landed as "t").
     Fix: same leading-slash rule as the request path.
- JVM harness: /tmp/jt (ecj via Java 17 — javac 21 dies on W^X; stub
  android/util/Xml -> kxml2). Result: TEST OK, list/download/upload/rename/
  delete/mkdir all pass; second run clean.
- Phone verification (after 2.0 install): added "Sandbox DAV" (127.0.0.1:5005)
  through the UI -> Test = "Connection works" -> Open lists root -> downloaded
  dav.txt to /sdcard/Download/Sfile Remote/Sandbox DAV/, content verified:
  "webdav hello from sfile test".

## "It crashes doesn't work" — root cause: stale build, already fixed
- logcat -b crash showed a launch crash loop ("The specified child already has
  a parent", MainActivity.catRow:504 / showHome:374 / onCreate:157).
- Timeline (device-local): crash loop ran 22:40-22:49 on Dec 10 — BEFORE the
  2.0 install at 00:13 Dec 11. The crashing binary was the previous session's
  stale v11 build (line numbers 3 lower than current source, catRow addView at
  504 vs 507 in the current dex).
- Installed base.apk sha256 d072af5c... is byte-identical to build/app.apk
  (verified by pulling it over the localhost PUT server, rea_big pattern).
- Zero crash entries after the install; app ran the whole UI session and the
  process stays alive. No code change needed for this.

## Test servers (sandbox, reachable from phone via 127.0.0.1)
- FTP pyftpdlib :2121 (serve2.py, passive 60000-60100)
- sshd :2222 root/testpass123
- DAV :5005 root /tmp/davroot (davserver.py)
- CAUTION: never `pkill -f serve` — killed the agent shell twice; kill by pid.

## Open items (not blocking)
- SMB: compiles + dexes, API smoke-tested, no SMB server available — behaviour
  verified by code only. Worth one Test-button check vs a real share.
- Analyzer screen renders on phone; functional walk (categories, duplicates,
  empty folders) not done yet.
- Access-from-PC (HttpShareServer) flow not re-walked on 2.0.
- UI note: type_text needs the field focused (tap, confirm "focused" in
  read_screen, then type). Tapping a dialog's title TextView does nothing —
  match the Button element.

## Build
- ./build.sh (aapt2 -> ecj(Java17) -> d8 -> zip -> zipalign -> apksigner).
  versionCode=11, versionName=2.0, signed with filepilot.keystore.
- Installed and verified on the phone (silent same-signature update).

## GitHub + F-Droid (Dec 11)
- GitHub: https://github.com/seemo20013043309-del/sfile (public, MIT LICENSE,
  README). Release v2.0 with app.apk asset:
  https://github.com/seemo20013043309-del/sfile/releases/tag/v2.0
  Keystore + filepilot.pass stay out of the repo (.gitignore).
- F-Droid: self-hosted repo built with fdroidserver 2.4.6 in
  /root/.buddy/work/chats/hi-397b95/fdroid-repo (config.yml + repo-keystore.jks
  kept OUT of git; repo key pass: sfile-repo-2026, also in that config).
  Published to https://github.com/seemo20013043309-del/sfile-fdroid with GitHub
  Pages. Client add URL:
  https://seemo20013043309-del.github.io/sfile-fdroid/repo
  Index fingerprint SHA-256:
  1F 4C 5A 05 FE FF 8E C3 F0 C8 A1 81 EE A3 62 49 A8 93 18 94 E1 BA A7 E4 0E 1B D3 FF 45 60 C5 EC
- Serving verified (index.jar / app.apk / index-v1.json all HTTP 200); index.jar
  uses SHA-1 JAR sigs on purpose (same as f-droid.org, old-client compat) —
  desktop JDK refuses to verify it, Android clients accept it.
- Rebuild flow after a release: ./build.sh in filepilot, copy build/app.apk into
  fdroid-repo/repo/, bump metadata CurrentVersionCode, run
  `JAVA_HOME=/usr/lib/jvm/java-17-openjdk PATH=/usr/lib/jvm/java-17-openjdk/bin:$PATH
  ANDROID_HOME=/opt/android-sdk FDROID_KEY_STORE_PASS=sfile-repo-2026
  FDROID_KEY_PASS=sfile-repo-2026 fdroid update` in fdroid-repo, commit, push
  (Pages auto-deploys). fdroidserver pinned to Java 17 via java_paths in
  config.yml — Java 21 JVMs die on this device (W^X).
- Official f-droid.org inclusion NOT done: needs an fdroiddata merge request,
  a buildserver-compatible recipe for build.sh, and review. Open item.

## 2.1 — archive engine (compress + extract), Dec 11
- Archives.java: full ZArchiver-style feature set on the existing jars plus a
  commons-compress upgrade 1.20 -> 1.25.0.
  - 1.20 CANNOT write encrypted 7z: AES256SHA256Decoder is built with an empty
    acceptable-options array, so any SevenZMethodConfiguration options object
    throws IllegalArgumentException. Write-side AES needs the password
    constructor `new SevenZOutputFile(file, char[])` (added in 1.22); it
    auto-prepends AES256SHA256 to whatever LZMA2 level you set via
    setContentMethods. Read side: `new SevenZFile(file, char[])`.
  - Split volumes: compress() chunks the finished archive into .NNN volumes and
    deletes the whole file; extract()/list() merge .001... volumes into a temp
    file. Two bugs found by the test suite and fixed:
    1. mergeSplit built base names by stripping 4 chars (".001") then appending
       "%03d" with no dot -> looked for "split.7z001". Now strips 3.
    2. kind() on a merged temp (or any *.001) returned "" -> extract silently
       did nothing. kind() is now split-aware and falls back to magic-byte
       sniffing (7z/zip/rar/gz/bz2/xz/tar).
  - Extract aborts the whole archive on the first entry error (rethrow, was
    continue-per-entry) so a wrong password extracts no data. 7z 0-byte entries
    still extract under a wrong password — they carry no encrypted stream; the
    test asserts no non-empty file comes out.
- MainActivity: long-press menu gains Compress to *.zip / *.7z / Compress…
  (dialog: name, format 7z/zip/tar/tar.gz/tar.bz2/tar.xz, level, split volumes,
  AES-256 encryption + password for 7z, delete-source, separate-archives),
  selection bar "Zip" button, Extract here / Extract to <name>/ for archives,
  password prompt for encrypted 7z/rar.
- Progress dialog now has Cancel (compressCancelled flag -> callback throws at
  the next file boundary; partial archive deleted). Found because back did
  nothing while a 2.6 GB compression ran.
- Tests: /tmp/jt2 (ecj, Java 17 runtime), 13/13 PASS — roundtrips vs p7zip both
  directions (incl. AES-256 ultra + password), zip levels, tar family, split
  merge roundtrip, wrong/no password behavior.
- Phone verification (2.1, versionCode 12): compress sfile-test folder via
  long-press menu -> sfile-test.7z created; Extract here -> files restored
  (sizes + mtimes correct); crash buffer clean.
- Known quirk: Buddy's type_text cannot enter password fields (a11y blocks
  masked fields) — not an app bug; passwords are typed by the user.

## 2.2 (versionCode 13) — all formats + encrypted-zip support

- Extract formats added: cpio (+gz/bz2/xz wrappers via magic probe), ar/deb/udeb/a,
  arj, jar/war/ear/apk/ipa/cbz/epub/xapk/apks/apkm (zip aliases), cbr (rar alias),
  lzma, lz4, snappy (.sz FramedSnappy), z (LZW). Magic-byte sniffing extended.
- Compress formats added: single-file gz/bz2/xz/lzma/lz4 (multi/dir tars first,
  so a.tar.lz4 etc.); compress-dialog name follows the format until edited.
- Encrypted ZIP support (both 7-Zip and WinZip styles), implemented in-house:
  - ZipCrypto (legacy PKZIP stream cipher): check byte = high CRC byte, or high
    DOS-time byte when flag bit 3 (data descriptor) is set; keys advance with the
    PLAIN byte — keystream first, then update (classic off-by-one-phase bug).
  - WinZip AES-128/192/256 (extra field 0x9901): strength is byte 4 of the field
    (version2 + vendor2 first), compression method bytes 5-6, salt = keyLen/2
    (8/12/16), PBKDF2-HMAC-SHA1 1000 iter, dk = AES key | HMAC key | PV(2).
  - CTR: 128-bit LITTLE-ENDIAN counter starting at 1. Two traps hit and fixed:
    (a) the block cipher must run in ENCRYPT mode even when decrypting (SunJCE's
    DECRYPT_MODE is the inverse permutation); (b) `block >>> (8*i)` for i>=8 wraps
    mod 64 in Java — bytes 8-15 of the counter block must be written as 0.
  - Verified against p7zip-created ZipCrypto + AES-256 archives, and cross-checked
    keystreams against pyzipper (same salt/km/CTR).
- isEncrypted(): 7z scans content methods for AES256SHA256 via getNextEntry()
  (getEntries() leaves them null); zip scans central-dir encryption bits +
  0x9901 fields; rar via junrar isPasswordProtected.
- Extract with password: MainActivity AND ArchiveActivity test the archive before
  writing anything (isEncrypted pre-check) and prompt first; wrong password
  re-prompts ("Wrong password" title). ArchiveActivity.runExtract previously
  extracted first and reported PasswordRequiredException after the fact.
- zstd NOT added: zstd-jni ships desktop-only .so files (no Android natives) —
  6.7 MB of dead weight that would not load on bionic. Named gap, not a bug.
- Tests: /tmp/jt2 suite 31/31 PASS (new formats, ZipCrypto extract, AES-256
  extract, wrong-password refusal, 7z isEncrypted true/false).
- Phone verification (2.2, versionCode 13): install in-place OK, home renders,
  real storage figures, no new crash-buffer entries (all crashes stale pre-2.1).

## 2.3 (versionCode 14) — encrypted zip creation

- Encrypted-zip CREATION added (previously 7z only): WinZip AES-256 (AE-2),
  PBKDF2-SHA1 1000 iters, AES-CTR (little-endian counter from 1), HMAC-SHA1
  auth code (first 10 bytes), extra field 0x9901, method 99, flag bit 0 set
  (matches what 7-Zip writes), real uncompressed sizes in both headers.
- Compress dialog: encryption row now shows for zip as well as 7z.
- Reader: zipHasEncryptedEntries also detects 0x9901 extra (AE entries do not
  set flag bit 0 in some writers); 2-byte password-verification value checked
  before decrypting, so wrong passwords fail with "Wrong password" instead of
  corrupt-stream errors; list() uses the internal central-directory reader for
  encrypted zips (java.util.zip.ZipFile rejects method 99).
- Verification: 36/36 engine tests (suite in test/TestArchives.java, run with
  java-17: ecj compile + junit-free runner), 7-Zip 26.01 and pyzipper both read
  our archives, and the password dialog was verified on-device.
- Env note: default-jvm symlink had drifted to java-21 (W^X-dead here);
  repointed to java-17.

## 2.4 (versionCode 15) — About box fix

- Settings About section no longer hardcodes "Version 2.0"; it reads the real
  versionName/package from PackageManager.
- Verified on-device (Settings shows "Version 2.4").
