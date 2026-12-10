package com.suleiman.sfile;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * One connected remote session. Every provider (FTP, SFTP, WebDAV, SMB)
 * implements this; the browser UI talks only to this interface so each
 * storage backend stays independently maintainable.
 */
interface RemoteClient extends AutoCloseable {

    /** One entry of a remote directory listing. */
    class Entry {
        public String name = "";
        public String path = "";
        public boolean dir = false;
        public long size = 0;
        public long modified = 0;
    }

    /** Transfer progress sink; called on the transfer thread. */
    interface Progress {
        void onProgress(long done, long total);
        boolean cancelled();
    }

    /** List a remote directory. Path "" or "/" means the connection root. */
    List<Entry> list(String path) throws Exception;

    /** Download a remote file to a local file. */
    void download(String remotePath, File local, Progress p) throws Exception;

    /** Upload a local file to a remote path. */
    void upload(File local, String remotePath, Progress p) throws Exception;

    /** Open a remote file for reading (used for streaming views if needed). */
    InputStream read(String remotePath) throws Exception;

    /** Open a remote file for writing (upload streams). */
    OutputStream write(String remotePath) throws Exception;

    void mkdir(String path) throws Exception;

    /** Delete a file or a directory (recursive for directories). */
    void delete(String path) throws Exception;

    void rename(String from, String to) throws Exception;

    /** Quick connectivity check; appends a human-readable reason to err on failure. */
    boolean test(StringBuilder err);

    /** Human label for the connection type, e.g. "SFTP". */
    String typeLabel();

    @Override void close();
}
