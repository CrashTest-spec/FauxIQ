package au.local.foxtellive;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Tokens stay on this TV, encrypted by a non-exportable Android Keystore key. */
final class TokenStore {
    private static final String KEY_ALIAS = "foxtel-live-account";
    private final SharedPreferences prefs;
    TokenStore(Context context) { prefs = context.getSharedPreferences("accounts", Context.MODE_PRIVATE); }
    private static synchronized SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null || !create) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    private void write(String name, String value) throws IOException {
        String previous = prefs.getString(name, null);
        if (prefs.edit().putString(name, value).commit()) return;
        // SharedPreferences can still update its in-memory copy when a disk write fails.
        prefs.edit().putString(name, previous).commit();
        throw new IOException("Could not save account changes on this TV");
    }
    synchronized void save(String brand, String token) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        String encrypted = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(cipher.doFinal(token.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        write(brand + "-token", encrypted);
    }
    synchronized String load(String brand) {
        try {
            String[] pieces = prefs.getString(brand + "-token", "").split(":"); if (pieces.length != 2) return "";
            SecretKey existing = key(false);
            if (existing == null) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, existing, new GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception error) { return ""; }
    }
    synchronized void clear(String brand) {
        if (!prefs.edit().remove(brand + "-token").commit()) {
            android.util.Log.w("FauxtelAuth", "Could not persist account sign-out");
        }
    }
    synchronized String deviceId(String brand) throws IOException {
        String id = prefs.getString(brand + "-device", "");
        if (id.isEmpty()) {
            String generated = UUID.randomUUID().toString();
            id = brand.equals("SBS") ? generated : generated.replace("-", "").substring(0, 10);
            write(brand + "-device", id);
        }
        return id;
    }
}
