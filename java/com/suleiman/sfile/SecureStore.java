package com.suleiman.sfile;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts small secrets (remote-server passwords) at rest with an AES-256/GCM key
 * held in the Android Keystore. Ciphertext is stored in app preferences, the key
 * never leaves the hardware-backed store. Nothing here is ever logged.
 */
final class SecureStore {

    private static final String KS_ALIAS = "sfile_remote_key";
    private static final String TRANSFORM = "AES/GCM/NoPadding";

    private SecureStore() { }

    static String encrypt(Context ctx, String plain) {
        if (plain == null) plain = "";
        try {
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes("UTF-8"));
            byte[] out = new byte[1 + iv.length + ct.length];
            out[0] = (byte) iv.length;
            System.arraycopy(iv, 0, out, 1, iv.length);
            System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
            return Base64.encode(out);
        } catch (Throwable t) {
            // Fail closed: never store a secret in the clear.
            return "";
        }
    }

    static String decrypt(Context ctx, String enc) {
        if (enc == null || enc.isEmpty()) return "";
        try {
            byte[] all = Base64.decode(enc);
            int ivLen = all[0] & 0xFF;
            if (ivLen <= 0 || ivLen >= all.length) return "";
            GCMParameterSpec spec = new GCMParameterSpec(128, all, 1, ivLen);
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.DECRYPT_MODE, key(), spec);
            byte[] pt = c.doFinal(all, 1 + ivLen, all.length - 1 - ivLen);
            return new String(pt, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(KS_ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KS_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return kg.generateKey();
    }

    /** Minimal Base64 without android.util dependency surprises in unit contexts. */
    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    static final class Base64 {
        static String encode(byte[] b) {
            StringBuilder sb = new StringBuilder(((b.length + 2) / 3) * 4);
            for (int i = 0; i < b.length; i += 3) {
                int v = (b[i] & 0xFF) << 16 | ((i + 1 < b.length ? b[i + 1] & 0xFF : 0) << 8) | (i + 2 < b.length ? b[i + 2] & 0xFF : 0);
                sb.append(B64[(v >> 18) & 63]).append(B64[(v >> 12) & 63]);
                sb.append(i + 1 < b.length ? B64[(v >> 6) & 63] : '=');
                sb.append(i + 2 < b.length ? B64[v & 63] : '=');
            }
            return sb.toString();
        }

        static byte[] decode(String s) {
            s = s.trim();
            int pad = 0;
            while (s.endsWith("=")) { s = s.substring(0, s.length() - 1); pad++; }
            int len = (s.length() * 6) / 8 - pad;
            byte[] out = new byte[len];
            int bit = 0, val = 0, oi = 0;
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                int idx = -1;
                for (int j = 0; j < B64.length; j++) if (B64[j] == ch) { idx = j; break; }
                if (idx < 0) throw new IllegalArgumentException("bad base64");
                val = (val << 6) | idx;
                bit += 6;
                if (bit >= 8) {
                    bit -= 8;
                    if (oi < len) out[oi++] = (byte) ((val >> bit) & 0xFF);
                }
            }
            return out;
        }
    }

    static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }
}
