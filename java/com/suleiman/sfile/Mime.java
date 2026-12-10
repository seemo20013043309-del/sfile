package com.suleiman.sfile;

import android.webkit.MimeTypeMap;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small helpers shared by the activity and the servers. */
public final class Mime {

    private Mime() {}

    private static String ext(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) return name.substring(dot + 1).toLowerCase(Locale.US);
        return "";
    }

    public static String typeOf(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.US);
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (m != null) return m;
            switch (ext) {
                case "apk": return "application/vnd.android.package-archive";
                case "xapk": return "application/vnd.android.package-archive";
                case "zip": return "application/zip";
                case "7z": return "application/x-7z-compressed";
                case "rar": return "application/x-rar-compressed";
                case "tar": return "application/x-tar";
                case "gz": return "application/gzip";
                case "bz2": return "application/x-bzip2";
                case "xz": return "application/x-xz";
                case "md": return "text/markdown";
                case "json": return "application/json";
                case "log": return "text/plain";
                case "csv": return "text/csv";
                case "ini": case "cfg": case "conf": case "properties": return "text/plain";
                case "java": case "kt": case "py": case "js": case "ts": case "sh": case "c": case "cpp":
                case "h": case "css": case "yaml": case "yml": case "bat": return "text/plain";
                case "doc": return "application/msword";
                case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                case "xls": return "application/vnd.ms-excel";
                case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                case "ppt": return "application/vnd.ms-powerpoint";
                case "pptx": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
                case "odt": return "application/vnd.oasis.opendocument.text";
                case "ods": return "application/vnd.oasis.opendocument.spreadsheet";
                case "odp": return "application/vnd.oasis.opendocument.presentation";
                case "epub": return "application/epub+zip";
                case "mkv": return "video/x-matroska";
                case "avi": return "video/x-msvideo";
                case "flac": return "audio/flac";
                case "opus": return "audio/opus";
                case "m4a": return "audio/mp4";
                case "heic": return "image/heic";
                case "heif": return "image/heif";
                case "svg": return "image/svg+xml";
                default: break;
            }
        }
        return "application/octet-stream";
    }

    // ------------------------------------------------------------ format groups

    public static boolean isArchive(File f) { return Archives.isArchive(f); }

    public static boolean isImage(File f) {
        switch (ext(f)) {
            case "jpg": case "jpeg": case "png": case "webp": case "gif": case "bmp":
            case "heic": case "heif": case "wbmp": return true;
            default: return false;
        }
    }

    public static boolean isAudio(File f) {
        switch (ext(f)) {
            case "mp3": case "m4a": case "aac": case "ogg": case "opus": case "flac":
            case "wav": case "amr": case "mid": case "midi": case "oga": case "wma": return true;
            default: return false;
        }
    }

    public static boolean isVideo(File f) {
        switch (ext(f)) {
            case "mp4": case "mkv": case "webm": case "avi": case "mov": case "3gp":
            case "m4v": case "ts": case "flv": case "wmv": return true;
            default: return false;
        }
    }

    public static boolean isPdf(File f) { return ext(f).equals("pdf"); }

    /** Office documents: modern OOXML is read as text in-app, old binary ones go out. */
    public static boolean isOffice(File f) {
        switch (ext(f)) {
            case "doc": case "docx": case "xls": case "xlsx": case "ppt": case "pptx":
            case "odt": case "ods": case "odp": case "rtf": return true;
            default: return false;
        }
    }

    /** Binary Office formats no pure-Java reader here can render: send them to a real app. */
    public static boolean isLegacyOffice(File f) {
        switch (ext(f)) {
            case "doc": case "xls": case "ppt": return true;
            default: return false;
        }
    }

    /** Files the in-app text viewer should try. */
    public static boolean isText(File f) {
        switch (ext(f)) {
            case "txt": case "md": case "markdown": case "log": case "json": case "xml": case "csv":
            case "html": case "htm": case "css": case "js": case "ts": case "java": case "kt":
            case "py": case "sh": case "c": case "cpp": case "h": case "yaml": case "yml":
            case "ini": case "cfg": case "conf": case "properties": case "srt": case "vtt":
            case "sql": case "bat": case "gradle": case "pro": return true;
            default: return false;
        }
    }

    // -------------------------------------------------------------- formatting

    public static String humanSize(long bytes) {
        if (bytes < 0) return "?";
        if (bytes < 1024) return bytes + " B";
        double v = bytes;
        String[] units = {"KB", "MB", "GB", "TB"};
        int u = -1;
        while (v >= 1024 && u < units.length - 1) {
            v /= 1024;
            u++;
        }
        return String.format(Locale.US, "%.1f %s", v, units[u]);
    }

    public static String date(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    private static final String[] ICONS = {"\uD83D\uDCC1", "\uD83D\uDCC4"};

    public static String iconFor(File f) {
        if (f.isDirectory()) return ICONS[0];
        String n = f.getName().toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
                || n.endsWith(".gif") || n.endsWith(".bmp") || n.endsWith(".heic")) return "\uD83D\uDDBC";
        if (n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".ogg") || n.endsWith(".flac")
                || n.endsWith(".wav") || n.endsWith(".opus") || n.endsWith(".aac")) return "\uD83C\uDFB5";
        if (n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".avi")
                || n.endsWith(".3gp") || n.endsWith(".mov")) return "\uD83C\uDFAC";
        if (n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z") || n.endsWith(".tar")
                || n.endsWith(".gz") || n.endsWith(".xz") || n.endsWith(".bz2")) return "\uD83D\uDCE6";
        if (n.endsWith(".apk") || n.endsWith(".xapk") || n.endsWith(".apks")) return "\u2699";
        if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".log") || n.endsWith(".json")
                || n.endsWith(".xml") || n.endsWith(".html") || n.endsWith(".csv")) return "\uD83D\uDCDD";
        if (n.endsWith(".pdf")) return "\uD83D\uDCD5";
        if (n.endsWith(".doc") || n.endsWith(".docx") || n.endsWith(".xls") || n.endsWith(".xlsx")
                || n.endsWith(".ppt") || n.endsWith(".pptx")) return "\uD83D\uDCC4";
        return ICONS[1];
    }
}
