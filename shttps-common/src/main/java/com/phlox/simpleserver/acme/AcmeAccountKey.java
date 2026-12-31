package com.phlox.simpleserver.acme;

import com.phlox.simpleserver.tls.EcKeys;
import com.phlox.simpleserver.tls.IssuedCertificate;

import org.jetbrains.annotations.Nullable;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/** The key pair that is the account at the authority, and its signatures (JWS with ES256). */
final class AcmeAccountKey {
    private static final int NUMBER_LENGTH = 32;

    private final KeyPair keys;
    /** The public key; the members in the order the thumbprint needs, so not left to a JSON library. */
    final String jwk;

    private AcmeAccountKey(KeyPair keys) {
        this.keys = keys;
        ECPublicKey publicKey = (ECPublicKey) keys.getPublic();
        jwk = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + base64Url(toFixedLength(publicKey.getW().getAffineX())) +
                "\",\"y\":\"" + base64Url(toFixedLength(publicKey.getW().getAffineY())) + "\"}";
    }

    static AcmeAccountKey generate() throws GeneralSecurityException {
        return new AcmeAccountKey(EcKeys.generate());
    }

    /** @return null if this is not what {@link #encode} has returned */
    static @Nullable AcmeAccountKey decode(@Nullable String encoded) {
        int separator = encoded == null ? -1 : encoded.indexOf(':');
        if (separator < 0) return null;
        PrivateKey privateKey = IssuedCertificate.decodeKey(encoded.substring(0, separator));
        if (privateKey == null) return null;
        try {
            return new AcmeAccountKey(new KeyPair(KeyFactory.getInstance(EcKeys.KEY_ALGORITHM).generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(encoded.substring(separator + 1)))), privateKey));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    /** Both keys, because there is no simple way from the private to the public one. */
    String encode() {
        Base64.Encoder encoder = Base64.getEncoder();
        return encoder.encodeToString(keys.getPrivate().getEncoded()) + ":" +
                encoder.encodeToString(keys.getPublic().getEncoded());
    }

    /** What has to be shown to the authority for a token of its: the hash of the key authorization. */
    byte[] getProof(String token) throws GeneralSecurityException {
        return sha256(token + "." + base64Url(sha256(jwk)));
    }

    String sign(String text) throws GeneralSecurityException {
        return base64Url(toPlainSignature(EcKeys.sign(keys.getPrivate(), text.getBytes(StandardCharsets.US_ASCII))));
    }

    static String base64Url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    private static byte[] sha256(String text) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * From a DER sequence of two numbers to the numbers alone. Newer platforms can do that
     * themselves, Android 8 cannot.
     */
    private static byte[] toPlainSignature(byte[] der) {
        int rStart = 4;//sequence, its length (always below 128 here), integer, its length
        int rLength = der[3];
        int sStart = rStart + rLength + 2;
        int sLength = der[sStart - 1];
        byte[] result = new byte[2 * NUMBER_LENGTH];
        byte[] r = toFixedLength(new BigInteger(Arrays.copyOfRange(der, rStart, rStart + rLength)));
        byte[] s = toFixedLength(new BigInteger(Arrays.copyOfRange(der, sStart, sStart + sLength)));
        System.arraycopy(r, 0, result, 0, NUMBER_LENGTH);
        System.arraycopy(s, 0, result, NUMBER_LENGTH, NUMBER_LENGTH);
        return result;
    }

    private static byte[] toFixedLength(BigInteger number) {
        byte[] bytes = number.toByteArray();//may have a zero in front or be short
        byte[] result = new byte[NUMBER_LENGTH];
        int count = Math.min(bytes.length, NUMBER_LENGTH);
        System.arraycopy(bytes, bytes.length - count, result, NUMBER_LENGTH - count, count);
        return result;
    }
}
