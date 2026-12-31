package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.TAG_OCTET_STRING;
import static com.phlox.simpleserver.tls.Der.TAG_OID;
import static com.phlox.simpleserver.tls.Der.TAG_SEQUENCE;
import static com.phlox.simpleserver.tls.Der.oid;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PBEParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Private keys protected by a password. The platforms can do this by themselves in part only:
 * no Android up to 16 understands PBES2 in a file, which is what OpenSSL has written for years.
 * <p>
 * All methods throw {@link NoSuchAlgorithmException} for what is not supported, another
 * {@link GeneralSecurityException} for what is most likely a wrong password, and an
 * {@link IllegalArgumentException} for a broken file.
 */
final class EncryptedKeys {
    private static final byte[] PBES2 = oid(1, 2, 840, 113549, 1, 5, 13);
    private static final byte[] PBKDF2 = oid(1, 2, 840, 113549, 1, 5, 12);
    private static final byte[] HMAC_SHA1 = oid(1, 2, 840, 113549, 2, 7);
    private static final byte[] HMAC_SHA256 = oid(1, 2, 840, 113549, 2, 9);
    private static final byte[] HMAC_SHA384 = oid(1, 2, 840, 113549, 2, 10);
    private static final byte[] HMAC_SHA512 = oid(1, 2, 840, 113549, 2, 11);
    private static final byte[] AES_128 = oid(2, 16, 840, 1, 101, 3, 4, 1, 2);
    private static final byte[] AES_192 = oid(2, 16, 840, 1, 101, 3, 4, 1, 22);
    private static final byte[] AES_256 = oid(2, 16, 840, 1, 101, 3, 4, 1, 42);
    private static final byte[] TRIPLE_DES = oid(1, 2, 840, 113549, 3, 7);
    /** Far more than anybody uses; a phone would be busy with this for a while. */
    private static final int MAX_ITERATIONS = 10_000_000;

    private EncryptedKeys() {}

    /** "ENCRYPTED PRIVATE KEY": PKCS#8 around another PKCS#8. */
    static byte[] decryptPkcs8(byte[] encrypted, String password) throws GeneralSecurityException {
        DerReader info = DerReader.of(encrypted);
        DerReader algorithm = info.next(TAG_SEQUENCE);
        return decrypt(algorithm, info.next(TAG_OCTET_STRING).content(), password);
    }

    /** @param algorithm the AlgorithmIdentifier, which says how a key is made of the password as well */
    static byte[] decrypt(DerReader algorithm, byte[] data, String password) throws GeneralSecurityException {
        DerReader id = algorithm.next(TAG_OID);
        DerReader parameters = algorithm.next(TAG_SEQUENCE);
        if (id.is(PBES2)) return decryptPbes2(parameters, data, password);

        //the older ways, which put everything into one algorithm
        byte[] salt = parameters.next(TAG_OCTET_STRING).content();
        int iterations = checkIterations(parameters.next().intValue());
        String name = id.oidText();
        SecretKey key = SecretKeyFactory.getInstance(name).generateSecret(new PBEKeySpec(password.toCharArray()));
        Cipher cipher = Cipher.getInstance(name);
        cipher.init(Cipher.DECRYPT_MODE, key, new PBEParameterSpec(salt, iterations));
        return cipher.doFinal(data);
    }

    private static byte[] decryptPbes2(DerReader parameters, byte[] data, String password)
            throws GeneralSecurityException {
        DerReader derivation = parameters.next(TAG_SEQUENCE);
        DerReader encryption = parameters.next(TAG_SEQUENCE);
        if (!derivation.next(TAG_OID).is(PBKDF2)) throw new NoSuchAlgorithmException("Key derivation");
        DerReader derivationParameters = derivation.next(TAG_SEQUENCE);
        byte[] salt = derivationParameters.next(TAG_OCTET_STRING).content();
        int iterations = checkIterations(derivationParameters.next().intValue());
        String hash = "SHA1";//unless it says something else
        while (derivationParameters.hasNext()) {
            DerReader optional = derivationParameters.next();
            //the other one is the length of the key, which follows from the cipher
            if (optional.tag() == TAG_SEQUENCE) hash = getHash(optional.next(TAG_OID));
        }

        DerReader cipherId = encryption.next(TAG_OID);
        boolean des = cipherId.is(TRIPLE_DES);
        int keyBits;
        if (cipherId.is(AES_128)) keyBits = 128;
        else if (cipherId.is(AES_192) || des) keyBits = 192;
        else if (cipherId.is(AES_256)) keyBits = 256;
        else throw new NoSuchAlgorithmException("Cipher");
        byte[] iv = encryption.next(TAG_OCTET_STRING).content();

        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmac" + hash)
                .generateSecret(new PBEKeySpec(password.toCharArray(), salt, iterations, keyBits)).getEncoded();
        return decrypt(des ? "DESede" : "AES", key, iv, data);
    }

    private static String getHash(DerReader id) throws NoSuchAlgorithmException {
        if (id.is(HMAC_SHA1)) return "SHA1";
        if (id.is(HMAC_SHA256)) return "SHA256";
        if (id.is(HMAC_SHA384)) return "SHA384";
        if (id.is(HMAC_SHA512)) return "SHA512";
        throw new NoSuchAlgorithmException("Hash");
    }

    static int checkIterations(int iterations) throws NoSuchAlgorithmException {
        if (iterations < 1 || iterations > MAX_ITERATIONS) throw new NoSuchAlgorithmException("Iterations");
        return iterations;
    }

    /**
     * The way of OpenSSL before 1.0, still in use for "RSA PRIVATE KEY" and "EC PRIVATE KEY".
     *
     * @param info what follows "DEK-Info:", the cipher and its initialization vector
     */
    static byte[] decryptLegacy(byte[] encrypted, String info, String password) throws GeneralSecurityException {
        String[] parts = info.trim().split(",");
        if (parts.length != 2) throw new IllegalArgumentException("DEK-Info");
        String algorithm = "AES";
        int keyLength;
        switch (parts[0].trim()) {
            case "AES-128-CBC": keyLength = 16; break;
            case "AES-192-CBC": keyLength = 24; break;
            case "AES-256-CBC": keyLength = 32; break;
            case "DES-EDE3-CBC": keyLength = 24; algorithm = "DESede"; break;
            default: throw new NoSuchAlgorithmException("Cipher");
        }
        byte[] iv = parseHex(parts[1].trim());
        if (iv.length < 8) throw new IllegalArgumentException("DEK-Info");

        byte[] secret = password.getBytes(StandardCharsets.UTF_8);
        byte[] key = new byte[keyLength];
        byte[] block = new byte[0];
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        for (int filled = 0; filled < keyLength; filled += block.length) {
            md5.update(block);
            md5.update(secret);
            md5.update(iv, 0, 8);
            block = md5.digest();
            System.arraycopy(block, 0, key, filled, Math.min(block.length, keyLength - filled));
        }
        return decrypt(algorithm, key, iv, encrypted);
    }

    private static byte[] parseHex(String text) {
        byte[] result = new byte[text.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }

    private static byte[] decrypt(String algorithm, byte[] key, byte[] iv, byte[] data)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(algorithm + "/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, algorithm), new IvParameterSpec(iv));
        try {
            return cipher.doFinal(data);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }
}
