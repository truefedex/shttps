package com.phlox.simpleserver.tls;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * The certificate Let's Encrypt has issued to this server, as it is kept in the config. Obtaining it
 * is the business of the {@code acme} package.
 * <p>
 * It is kept when the user goes back to the self-signed one, because there is a limit to how many
 * are issued.
 */
public final class IssuedCertificate {
    private static final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(IssuedCertificate.class);

    /** The certificate of the server first, then those that lead to one the clients know. */
    public final List<X509Certificate> chain;
    public final PrivateKey privateKey;
    /** The address of the authority. A certificate of the test environment is no use anywhere else. */
    public final String directory;

    public IssuedCertificate(List<X509Certificate> chain, PrivateKey privateKey, String directory) {
        this.chain = Collections.unmodifiableList(new ArrayList<>(chain));
        this.privateKey = privateKey;
        this.directory = directory;
    }

    public X509Certificate getCertificate() {
        return chain.get(0);
    }

    /** Whether the server would use the stored one right now. Cheap: does not touch the key. */
    public static boolean isInUse(SHTTPSConfig config) {
        if (!config.isAcmeEnabled() || config.getTLSCertBytes() != null) return false;
        IssuedCertificate stored = peek(config);
        return stored != null && !stored.isExpired(Instant.now());
    }

    public boolean isExpired(Instant now) {
        //like for the self-signed one, only the end counts
        return !getCertificate().getNotAfter().toInstant().isAfter(now);
    }

    /** What is stored, expired or not, without looking at the key: it is null here. */
    public static @Nullable IssuedCertificate peek(SHTTPSConfig config) {
        String text = config.getAcmeCert();
        if (text == null || text.isEmpty()) return null;
        try {
            JSONObject json = new JSONObject(text);
            JSONArray encoded = json.getJSONArray("chain");
            List<X509Certificate> chain = new ArrayList<>();
            for (int i = 0; i < encoded.length(); i++) {
                chain.add(SelfSignedCertificate.parse(Base64.getDecoder().decode(encoded.getString(i))));
            }
            return chain.isEmpty() ? null : new IssuedCertificate(chain, null, json.optString("directory"));
        } catch (JSONException | GeneralSecurityException | IllegalArgumentException e) {
            logger.e("The stored certificate is unreadable", e);
            return null;
        }
    }

    /** @return what is stored, or null if there is nothing or the key is missing or another one. */
    public static @Nullable IssuedCertificate load(SHTTPSConfig config) {
        IssuedCertificate stored = peek(config);
        if (stored == null) return null;
        PrivateKey key = decodeKey(config.getAcmeKey());
        if (key == null || !EcKeys.isPair(stored.getCertificate().getPublicKey(), key)) {
            logger.e("The key of the certificate is missing or belongs to another one");
            return null;
        }
        return new IssuedCertificate(stored.chain, key, stored.directory);
    }

    /** @throws IOException if it cannot be read back: encrypting the key may fail on Android */
    public void store(SHTTPSConfig config) throws GeneralSecurityException, IOException {
        Base64.Encoder encoder = Base64.getEncoder();
        JSONArray encoded = new JSONArray();
        for (X509Certificate certificate : chain) encoded.put(encoder.encodeToString(certificate.getEncoded()));
        JSONObject json = new JSONObject();
        try {
            json.put("directory", directory);
            json.put("chain", encoded);
        } catch (JSONException e) {
            throw new IOException(e);
        }
        String key = encoder.encodeToString(privateKey.getEncoded());
        config.setAcmeKey(key);
        if (!key.equals(config.getAcmeKey())) throw new IOException("The key could not be stored");
        config.setAcmeCert(json.toString());
    }

    public static @Nullable PrivateKey decodeKey(@Nullable String encoded) {
        if (encoded == null || encoded.isEmpty()) return null;
        try {
            return KeyFactory.getInstance(EcKeys.KEY_ALGORITHM)
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            //without the exception: its message may quote the key
            logger.e("A private key is unreadable: " + e.getClass().getName());
            return null;
        }
    }

    KeyStore toKeyStore(String password) throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("shttps", privateKey, password.toCharArray(), chain.toArray(new Certificate[0]));
        return keyStore;
    }
}
