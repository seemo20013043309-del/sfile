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
