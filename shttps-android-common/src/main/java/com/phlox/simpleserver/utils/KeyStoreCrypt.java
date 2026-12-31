package com.phlox.simpleserver.utils;

import android.content.Context;
import android.security.KeyPairGeneratorSpec;

import com.phlox.server.platform.Base64;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.InvalidAlgorithmParameterException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;

import javax.crypto.Cipher;

public class KeyStoreCrypt {
    /** What PKCS#1 v1.5 padding takes of every block at least. */
    private static final int PKCS1_PADDING_SIZE = 11;

    private final Context context;
    private final KeyStore keyStore;

    public KeyStoreCrypt(Context context) {
        this.context = context;
        this.keyStore = initKeyStore();
    }

    public byte[] encryptBytes(byte[] value, String keyAlias) throws Exception {
        RSAPublicKey publicKey;
        if (keyStore.containsAlias(keyAlias)) {
            KeyStore.PrivateKeyEntry privateKeyEntry = (KeyStore.PrivateKeyEntry)keyStore.getEntry(keyAlias, null);
            publicKey = (RSAPublicKey) privateKeyEntry.getCertificate().getPublicKey();
        } else {
            KeyPair keyPair = generateKeyPair(keyAlias);
            publicKey = (RSAPublicKey) keyPair.getPublic();
        }

        Cipher input = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        input.init(Cipher.ENCRYPT_MODE, publicKey);

        //RSA takes no more than the key size minus the padding at once, so a longer value is
        //encrypted block by block. What fits into one block looks the way it always did
        int maxBlockSize = (publicKey.getModulus().bitLength() + 7) / 8 - PKCS1_PADDING_SIZE;
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        int offset = 0;
        do {
            int length = Math.min(maxBlockSize, value.length - offset);
            outputStream.write(input.doFinal(value, offset, length));
            offset += length;
        } while (offset < value.length);

        return outputStream.toByteArray();
    }

    public byte[] decryptBytes(byte[] vals, String keyAlias) throws Exception {
        KeyStore.PrivateKeyEntry privateKeyEntry = (KeyStore.PrivateKeyEntry)keyStore.getEntry(keyAlias, null);
        PrivateKey privateKey = privateKeyEntry.getPrivateKey();
        Cipher output = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        output.init(Cipher.DECRYPT_MODE, privateKey);
        int blockSize = (((RSAPublicKey) privateKeyEntry.getCertificate().getPublicKey())
                .getModulus().bitLength() + 7) / 8;
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        for (int offset = 0; offset < vals.length; offset += blockSize) {
            outputStream.write(output.doFinal(vals, offset, Math.min(blockSize, vals.length - offset)));
        }
        return outputStream.toByteArray();
    }

    public String encryptBytesB64(byte[] value, String keyAlias) throws Exception {
        return Base64.encodeToString(encryptBytes(value, keyAlias));
    }

    public byte[] decryptBytesB64(String encryptedBase64, String keyAlias) throws Exception {
        byte[] vals = Base64.decode(encryptedBase64);
        return decryptBytes(vals, keyAlias);
    }

    public String encrypt(String value, String keyAlias) throws Exception {
        return encryptBytesB64(value.getBytes("utf-8"), keyAlias);
    }

    public String decrypt(String value, String keyAlias) throws Exception {
        return new String(decryptBytesB64(value, keyAlias),"utf-8");
    }

    private KeyStore initKeyStore() {
        try {
            KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
            keyStore.load(null);
            return keyStore;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private KeyPair generateKeyPair(String alias) throws NoSuchAlgorithmException, NoSuchProviderException, InvalidAlgorithmParameterException {
        KeyPairGeneratorSpec spec = new KeyPairGeneratorSpec.Builder(context)
                .setAlias(alias)
                .setSubject(new javax.security.auth.x500.X500Principal("CN=" + alias))
                .setSerialNumber(BigInteger.ONE)
                .setStartDate(new java.util.Date(System.currentTimeMillis() - 1000 * 60 * 60 * 24))//yesterday
                .setEndDate(new java.util.Date(System.currentTimeMillis() + 1000L * 60 * 60 * 24 * 365 * 1000))//1000 years
                .build();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        generator.initialize(spec);

        return generator.generateKeyPair();
    }

    public KeyStore getKeyStore() {
        return keyStore;
    }
}
