# Sfile

A fast, modern Android file manager with real remote storage support.
Built on-device, no Gradle — a single `build.sh` (aapt2 → ecj → d8 → sign).

## Features

- **Local storage** — browse, copy/move, rename, delete, multi-select, search,
  sort, grid/list views, breadcrumbs, file details, share/open with other apps.
- **Remote storage** — FTP, SFTP, SMB2/3 and WebDAV: browse, download, upload,
  rename, delete, create folders, with progress and cancellation. Credentials
  are encrypted at rest with Android Keystore (AES-256/GCM) and never logged.
- **LAN discovery** — scans the local network for SMB/FTP/SFTP/WebDAV servers.
- **Access from PC** — read-only HTTP share over Wi-Fi, token-protected URL.
- **Storage Analyzer** — category breakdown, largest files and folders,
  duplicate candidates, empty folders, old files. Never deletes anything.
- **Recycle Bin** — safe deletes with restore and permanent-erase confirmation.
- **Archive support** — zip, tar.gz, 7z, rar reading via built-in engines.
- Light/dark themes, accent colors, density settings.

## Building

Requires Android SDK build tools (`aapt2`, `d8`, `zipalign`, `apksigner`) and a
Java 17 runtime with ECJ. The signing keystore is intentionally not in the
repository — provide your own:

```sh
keytool -genkeypair -keystore filepilot.keystore -alias filepilot \
  -keyalg RSA -keysize 2048 -validity 10000
./build.sh          # produces build/app.apk
```

## Layout

```
java/com/suleiman/sfile/   app source (one class per screen/component)
res/                       resources
libs/                      bundled jars (JSch for SFTP, jcifs for SMB)
build.sh                   the whole build: compile, dex, package, sign
app.properties             package id, versions, sdk levels
```

## Notes

- WebDAV speaks HTTP/1.1 over raw sockets because Android's
  `HttpURLConnection` rejects `PROPFIND`/`MKCOL`/`MOVE`.
- No JVM decompilers run on-device (W^X); the app works purely with
  framework APIs and the two bundled libraries.

---
Made by Suleiman. Built with Mistral Vibe.
