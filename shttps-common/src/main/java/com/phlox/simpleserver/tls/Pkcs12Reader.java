package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.TAG_INTEGER;
import static com.phlox.simpleserver.tls.Der.TAG_OCTET_STRING;
import static com.phlox.simpleserver.tls.Der.TAG_OID;
import static com.phlox.simpleserver.tls.Der.TAG_SEQUENCE;
import static com.phlox.simpleserver.tls.Der.oid;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What is in a PKCS#12 file (RFC 7292), for the platforms whose own key store cannot open it: that of
 * Android before 14 does not know the encryption that OpenSSL 3 and current JDKs use.
 * <p>
 * Throws the same exceptions as {@link EncryptedKeys}.
 */
final class Pkcs12Reader {
    /** [0], around something else and in place of the tag of an OCTET STRING. */
    private static final int TAG_CONTENT = 0xa0, TAG_ENCRYPTED_CONTENT = 0x80;
    private static final byte[] DATA = oid(1, 2, 840, 113549, 1, 7, 1);
    private static final byte[] ENCRYPTED_DATA = oid(1, 2, 840, 113549, 1, 7, 6);
    private static final byte[] KEY_BAG = oid(1, 2, 840, 113549, 1, 12, 10, 1, 1);
    private static final byte[] ENCRYPTED_KEY_BAG = oid(1, 2, 840, 113549, 1, 12, 10, 1, 2);
    private static final byte[] CERTIFICATE_BAG = oid(1, 2, 840, 113549, 1, 12, 10, 1, 3);
    private static final byte[] X509_CERTIFICATE = oid(1, 2, 840, 113549, 1, 9, 22, 1);
    private static final byte[] SHA1 = oid(1, 3, 14, 3, 2, 26);
    private static final byte[] SHA256 = oid(2, 16, 840, 1, 101, 3, 4, 2, 1);
    private static final byte[] SHA384 = oid(2, 16, 840, 1, 101, 3, 4, 2, 2);
    private static final byte[] SHA512 = oid(2, 16, 840, 1, 101, 3, 4, 2, 3);
    /** Says that a derived key is for a MAC. */
    private static final byte MAC_KEY = 3;

    final List<byte[]> certificates = new ArrayList<>();
    /** PKCS#8, the first one if there are several, or null. */
    byte[] key;
    /** With a password of its own, which nearly always is that of the file. */
    boolean keyEncrypted;

    private final String password;

    Pkcs12Reader(byte[] file, String password) throws GeneralSecurityException {
        this.password = password;
        DerReader pfx = DerReader.of(file);
        pfx.next(TAG_INTEGER);
        DerReader contentInfo = pfx.next(TAG_SEQUENCE);
        //the alternative is a signature
        if (!contentInfo.next(TAG_OID).is(DATA)) throw new NoSuchAlgorithmException("Content");
        byte[] content = contentInfo.next(TAG_CONTENT).next(TAG_OCTET_STRING).content();
        //without it, a wrong password is noticed when something is decrypted
        if (pfx.hasNext()) checkMac(pfx.next(TAG_SEQUENCE), content);

        DerReader parts = DerReader.of(content);
        while (parts.hasNext()) readPart(parts.next(TAG_SEQUENCE));
    }

    private void readPart(DerReader contentInfo) throws GeneralSecurityException {
        DerReader type = contentInfo.next(TAG_OID);
        DerReader content = contentInfo.next(TAG_CONTENT);
        if (type.is(DATA)) {
            readBags(content.next(TAG_OCTET_STRING).content());
        } else if (type.is(ENCRYPTED_DATA)) {
            DerReader encryptedData = content.next(TAG_SEQUENCE);
            encryptedData.next(TAG_INTEGER);
            DerReader info = encryptedData.next(TAG_SEQUENCE);
            info.next(TAG_OID);
            DerReader algorithm = info.next(TAG_SEQUENCE);
            byte[] decrypted = EncryptedKeys.decrypt(algorithm, info.next(TAG_ENCRYPTED_CONTENT).content(), password);
            try {
                readBags(decrypted);
            } catch (IllegalArgumentException e) {
                throw new InvalidKeyException("Decrypted to nonsense");
            }
        } else {
            throw new NoSuchAlgorithmException("Content");
        }
    }

    private void readBags(byte[] safeContents) {
        DerReader bags = DerReader.of(safeContents);
        while (bags.hasNext()) {
            DerReader bag = bags.next(TAG_SEQUENCE);
            DerReader type = bag.next(TAG_OID);
            DerReader value = bag.next(TAG_CONTENT).next();
            boolean encrypted = type.is(ENCRYPTED_KEY_BAG);
            if (encrypted || type.is(KEY_BAG)) {
                if (key != null) continue;
                key = value.encoded();
                keyEncrypted = encrypted;
            } else if (type.is(CERTIFICATE_BAG) && value.next(TAG_OID).is(X509_CERTIFICATE)) {
                certificates.add(value.next(TAG_CONTENT).next(TAG_OCTET_STRING).content());
            }
        }
    }

    private void checkMac(DerReader macData, byte[] content) throws GeneralSecurityException {
        DerReader digestInfo = macData.next(TAG_SEQUENCE);
        String hash = getHash(digestInfo.next(TAG_SEQUENCE).next(TAG_OID));
        byte[] expected = digestInfo.next(TAG_OCTET_STRING).content();
        byte[] salt = macData.next(TAG_OCTET_STRING).content();
        int iterations = macData.hasNext() ? EncryptedKeys.checkIterations(macData.next(TAG_INTEGER).intValue()) : 1;

        //with a zero at the end
        byte[] secret = (password + '\0').getBytes(StandardCharsets.UTF_16BE);
        if (MessageDigest.isEqual(expected, getMac(hash, secret, salt, iterations, content))) return;
        //some programs mean this by an empty password
        if (password.isEmpty() &&
                MessageDigest.isEqual(expected, getMac(hash, new byte[0], salt, iterations, content))) return;
        throw new InvalidKeyException("Wrong password");
    }

    private static String getHash(DerReader id) throws NoSuchAlgorithmException {
        if (id.is(SHA1)) return "SHA1";
        if (id.is(SHA256)) return "SHA256";
        if (id.is(SHA384)) return "SHA384";
        if (id.is(SHA512)) return "SHA512";
        throw new NoSuchAlgorithmException("Hash");
    }

    /** Appendix B of the RFC, of which one round is enough for a key as long as the hash. */
    private static byte[] getMac(String hash, byte[] secret, byte[] salt, int iterations, byte[] content)
            throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance(hash.replace("SHA", "SHA-"));
        int block = digest.getDigestLength() > 32 ? 128 : 64;
        for (int i = 0; i < block; i++) digest.update(MAC_KEY);
        digest.update(repeat(salt, block));
        digest.update(repeat(secret, block));
        byte[] key = digest.digest();
        for (int i = 1; i < iterations; i++) key = digest.digest(key);

        Mac mac = Mac.getInstance("Hmac" + hash);
        mac.init(new SecretKeySpec(key, "Hmac" + hash));
        return mac.doFinal(content);
    }

    /** Until whole blocks are filled. */
    private static byte[] repeat(byte[] data, int block) {
        ByteBuffer result = ByteBuffer.allocate((data.length + block - 1) / block * block);
        while (result.hasRemaining()) result.put(data, 0, Math.min(data.length, result.remaining()));
        return result.array();
    }
}
