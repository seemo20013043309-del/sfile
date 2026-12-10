package com.suleiman.sfile;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Saved remote connections. Everything except the password lives in plain JSON;
 * passwords are encrypted by {@link SecureStore} before touching preferences and
 * are only decrypted when a client actually connects. Never logged.
 */
final class RemoteStore {

    /** One saved connection. */
    static class Conn {
        String id = "";
        String name = "";
        String type = "ftp";      // ftp | sftp | webdav | smb
        String host = "";
        int port = 0;             // 0 = protocol default
        String user = "";
        String password = "";     // plaintext in memory only
        String path = "";         // initial remote path, may be empty
        boolean anonymous = false;
        String keyPath = "";      // sftp private key (optional)

        String displayHost() {
            int p = port > 0 ? port : defaultPort(type);
            return host + ":" + p;
        }
    }

    static int defaultPort(String type) {
        if ("sftp".equals(type)) return 22;
        if ("webdav".equals(type)) return 80;
        if ("smb".equals(type)) return 445;
        return 21;
    }

    static boolean validType(String t) {
        return "ftp".equals(t) || "sftp".equals(t) || "webdav".equals(t) || "smb".equals(t);
    }

    private final SharedPreferences sp;

    RemoteStore(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences("sfile_remotes", Context.MODE_PRIVATE);
    }

    List<Conn> all() {
        List<Conn> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp.getString("conns", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                Conn c = fromJson(arr.getJSONObject(i));
                if (c != null) out.add(c);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    Conn byId(String id) {
        if (id == null) return null;
        for (Conn c : all()) if (id.equals(c.id)) return c;
        return null;
    }

    /** Insert or update (matched by id). Returns the saved connection. */
    Conn save(Conn c) {
        try {
            if (c.id == null || c.id.isEmpty()) {
                c.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toHexString((int) (Math.random() * 0xFFFF));
            }
            List<Conn> list = all();
            boolean replaced = false;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id.equals(c.id)) { list.set(i, c); replaced = true; break; }
            }
            if (!replaced) list.add(c);
            write(list);
            return c;
        } catch (Throwable t) {
            return c;
        }
    }

    void delete(String id) {
        List<Conn> list = all();
        List<Conn> keep = new ArrayList<>();
        for (Conn c : list) if (!c.id.equals(id)) keep.add(c);
        write(keep);
    }

    private void write(List<Conn> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Conn c : list) arr.put(toJson(c));
            sp.edit().putString("conns", arr.toString()).apply();
        } catch (Throwable ignored) { }
    }

    private JSONObject toJson(Conn c) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", c.id);
            o.put("name", c.name);
            o.put("type", c.type);
            o.put("host", c.host);
            o.put("port", c.port);
            o.put("user", c.user);
            o.put("pw", c.password.isEmpty() ? "" : SecureStore.encrypt(null, c.password));
            o.put("path", c.path);
            o.put("anon", c.anonymous);
            o.put("key", c.keyPath);
            return o;
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private Conn fromJson(JSONObject o) {
        try {
            Conn c = new Conn();
            c.id = o.optString("id");
            c.name = o.optString("name");
            c.type = o.optString("type", "ftp");
            if (!validType(c.type)) c.type = "ftp";
            c.host = o.optString("host");
            c.port = o.optInt("port");
            c.user = o.optString("user");
            c.password = SecureStore.decrypt(null, o.optString("pw"));
            c.path = o.optString("path");
            c.anonymous = o.optBoolean("anon");
            c.keyPath = o.optString("key");
            if (c.host.isEmpty()) return null;
            return c;
        } catch (Throwable t) {
            return null;
        }
    }
}
