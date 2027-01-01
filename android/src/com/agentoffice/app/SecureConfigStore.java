package com.agentoffice.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Android Keystore backed AES-GCM storage. The API key never touches localStorage;
 * only the ciphertext is written to app-private storage, and only a masked hint is ever
 * returned to the WebView. Keystore is never touched on a clean first launch: when the
 * per-seat file does not exist, load() returns an empty config immediately.
 */
public final class SecureConfigStore implements ConfigStore {
    private static final String TAG = "OfficeStore";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "office_config_aes_v1";
    private static final int VERSION = 1;
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final Object LOCK = new Object();

    private final File dir;

    public SecureConfigStore(Context context) {
        if (context == null) throw new IllegalArgumentException("context is null");
        File files = context.getFilesDir();
        if (files == null) throw new IllegalStateException("files dir unavailable");
        this.dir = new File(files, "office-config");
    }

    private File fileFor(String id) throws IOException {
        if (id == null || !id.matches("[a-z0-9_-]+")) throw new IOException("invalid config id");
        return new File(dir, id + ".dat");
    }

    private static SecretKey getOrCreateKey() throws Exception {
        synchronized (LOCK) {
            try {
                KeyStore ks = KeyStore.getInstance(KEYSTORE);
                ks.load(null);
                if (ks.containsAlias(ALIAS)) {
                    try {
                        KeyStore.Entry entry = ks.getEntry(ALIAS, null);
                        if (entry instanceof KeyStore.SecretKeyEntry) {
                            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
                        }
                    } catch (Exception e) {
                        Diag.w(TAG, "keystore entry read failed: " + e.getClass().getSimpleName());
                    }
                    // Alias exists but is unusable (stale/invalidated); clear it so it can be recreated.
                    try {
                        ks.deleteEntry(ALIAS);
                    } catch (Exception e) {
                        Diag.w(TAG, "keystore cleanup failed: " + e.getClass().getSimpleName());
                        throw new IOException("keystore cleanup failed", e);
                    }
                }
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
                kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build());
                return kg.generateKey();
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                Diag.w(TAG, "keystore init failed: " + e.getClass().getSimpleName());
                throw new IOException("keystore init failed: " + e.getClass().getSimpleName(), e);
            }
        }
    }

    @Override
    public JSONObject load(String id) throws Exception {
        synchronized (LOCK) {
            try {
                File file = fileFor(id);
                // Clean first launch: never touch Keystore when there is no saved config.
                if (!file.exists()) return new JSONObject();
                byte[] data = readFile(file);
                if (data.length < 1 + IV_LEN + 16 || data[0] != VERSION) {
                    throw new IOException("invalid config file");
                }
                byte[] iv = new byte[IV_LEN];
                System.arraycopy(data, 1, iv, 0, IV_LEN);
                byte[] cipherText = new byte[data.length - 1 - IV_LEN];
                System.arraycopy(data, 1 + IV_LEN, cipherText, 0, cipherText.length);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(TAG_BITS, iv));
                cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
                byte[] plain = cipher.doFinal(cipherText);
                return new JSONObject(new String(plain, StandardCharsets.UTF_8));
            } catch (Exception e) {
                Diag.w(TAG, "load failed: " + e.getClass().getSimpleName());
                throw e;
            }
        }
    }

    @Override
    public void save(String id, JSONObject cfg) throws Exception {
        synchronized (LOCK) {
            try {
                File file = fileFor(id);
                File parent = file.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("cannot create config directory");
                }
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
                cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
                byte[] cipherText = cipher.doFinal(cfg.toString().getBytes(StandardCharsets.UTF_8));
                byte[] iv = cipher.getIV();
                if (iv == null || iv.length != IV_LEN) throw new IOException("unexpected iv");

                ByteArrayOutputStream out = new ByteArrayOutputStream();
                out.write(VERSION);
                out.write(iv);
                out.write(cipherText);

                File tmp = new File(parent, id + ".dat.tmp");
                FileOutputStream fos = new FileOutputStream(tmp);
                try {
                    fos.write(out.toByteArray());
                    fos.getFD().sync();
                } finally {
                    try { fos.close(); } catch (IOException ignored) {}
                }
                if (!tmp.renameTo(file)) {
                    if (file.exists() && !file.delete()) {
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                        throw new IOException("cannot replace config file");
                    }
                    if (!tmp.renameTo(file)) {
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                        throw new IOException("cannot save config file");
                    }
                }
            } catch (Exception e) {
                Diag.w(TAG, "save failed: " + e.getClass().getSimpleName());
                throw e;
            }
        }
    }

    @Override
    public void clear(String id) throws Exception {
        synchronized (LOCK) {
            try {
                File file = fileFor(id);
                if (file.exists() && !file.delete()) throw new IOException("cannot delete config file");
            } catch (Exception e) {
                Diag.w(TAG, "clear failed: " + e.getClass().getSimpleName());
                throw e;
            }
        }
    }

    private static byte[] readFile(File file) throws IOException {
        long len = file.length();
        if (len < 0 || len > MAX_FILE_BYTES) throw new IOException("config file too large");
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) len);
        InputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                if (out.size() > MAX_FILE_BYTES) throw new IOException("config file too large");
            }
        } finally {
            try { in.close(); } catch (IOException ignored) {}
        }
        return out.toByteArray();
    }
}
