package com.fnmusic.car;

import android.content.Context;
import android.security.KeyPairGeneratorSpec;
import android.util.Base64;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.util.Calendar;

import javax.crypto.Cipher;
import javax.security.auth.x500.X500Principal;

final class RememberedFnLogin {
    static final String PREFERENCE = "encryptedFnLogin";
    private static final String ALIAS = "fnmusic.login.v1";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String RSA = "RSA/ECB/PKCS1Padding";

    private RememberedFnLogin() {}

    // The NAS login endpoint uses a SHA-256 digest as the credential.
    static synchronized String save(Context context, String digest) throws Exception {
        KeyStore keys = openKeys();
        if (!keys.containsAlias(ALIAS)) {
            Calendar start = Calendar.getInstance();
            Calendar end = (Calendar) start.clone();
            end.add(Calendar.YEAR, 30);
            KeyPairGeneratorSpec spec = new KeyPairGeneratorSpec.Builder(context)
                    .setAlias(ALIAS)
                    .setSubject(new X500Principal("CN=fnmusic login"))
                    .setSerialNumber(BigInteger.ONE)
                    .setStartDate(start.getTime())
                    .setEndDate(end.getTime())
                    .setKeySize(2048)
                    .build();
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA", KEYSTORE);
            generator.initialize(spec);
            generator.generateKeyPair();
            keys = openKeys();
        }
        Cipher cipher = Cipher.getInstance(RSA);
        cipher.init(Cipher.ENCRYPT_MODE, keys.getCertificate(ALIAS).getPublicKey());
        return Base64.encodeToString(cipher.doFinal(digest.getBytes(StandardCharsets.US_ASCII)),
                Base64.NO_WRAP);
    }

    static synchronized String load(String encrypted) throws Exception {
        Cipher cipher = Cipher.getInstance(RSA);
        cipher.init(Cipher.DECRYPT_MODE, openKeys().getKey(ALIAS, null));
        return new String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)),
                StandardCharsets.US_ASCII);
    }

    private static KeyStore openKeys() throws Exception {
        KeyStore keys = KeyStore.getInstance(KEYSTORE);
        keys.load(null);
        return keys;
    }
}
