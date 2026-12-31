package local.jellycast.tv;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class RememberedSession {
    private static final String ALIAS = "jellycast-viewer-session";
    private static final String SESSION = "rememberedViewer";
    private final SharedPreferences preferences;

    RememberedSession(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey)store.getKey(ALIAS, null);
        if (!create) throw new IllegalStateException("Missing viewer session key.");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    boolean save(String origin, String token) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true));
            cipher.updateAAD(origin.getBytes(StandardCharsets.UTF_8));
            byte[] value = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return preferences.edit().putString(SESSION, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
                + "." + Base64.encodeToString(value, Base64.NO_WRAP)).commit();
        } catch (Exception error) {
            return false;
        }
    }

    boolean hasStoredLogin() { return preferences.contains(SESSION); }

    String read(String origin) {
        String saved = preferences.getString(SESSION, "");
        if (saved.isEmpty()) return null;
        try {
            String[] parts = saved.split("\\.", 2);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            cipher.updateAAD(origin.getBytes(StandardCharsets.UTF_8));
            String token = new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
            if (!token.isEmpty() && token.length() <= 8192 && token.matches("[!-~]+")) return token;
        } catch (Exception ignored) {
        }
        clear();
        return null;
    }

    void clear() {
        preferences.edit().remove(SESSION).commit();
    }
}
