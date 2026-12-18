package dev.local.predict;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

final class DecisionSettings {
    private static final String ALIAS = "nexttap.decision";
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("decision", Context.MODE_PRIVATE);
    }

    private static SecretKey secret(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS) && create) {
            KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
            return generator.generateKey();
        }
        return (SecretKey)store.getKey(ALIAS, null);
    }

    static String read(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secret(false), new GCMParameterSpec(128,
                Base64.decode(p.getString("iv",""), Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(p.getString("token",""), Base64.NO_WRAP)),
                StandardCharsets.UTF_8);
    }

    static synchronized void save(Context c, int mode, String key, boolean clear) throws Exception {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor edit = p.edit();
        if (clear) edit.clear();
        else if (!key.isEmpty()) {
            if (!key.matches("[!-~]+")) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secret(true));
            edit.putString("token", Base64.encodeToString(cipher.doFinal(
                    key.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP))
                    .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
        } else if (mode != 0 && !p.contains("token")) throw new IllegalArgumentException();
        edit.putInt("mode", clear ? 0 : mode).putLong("revision", p.getLong("revision",0)+1)
                .remove("status").remove("attempt").apply();
    }
}
