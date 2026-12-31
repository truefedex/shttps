package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.TAG_SEQUENCE;
import static com.phlox.simpleserver.tls.Der.der;
import static com.phlox.simpleserver.tls.Der.oid;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;

/** Keys on the curve P-256: every client knows it, and making one takes no time. */
public final class EcKeys {
    public static final String KEY_ALGORITHM = "EC";
    private static final String CURVE = "secp256r1";
    private static final String SIGNATURE_ALGORITHM = "SHA256withECDSA";
    /** The same in a certificate. */
    static final byte[] SIGNATURE_ALGORITHM_ID = der(TAG_SEQUENCE, oid(1, 2, 840, 10045, 4, 3, 2));

    private EcKeys() {}

    public static KeyPair generate() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance(KEY_ALGORITHM);
        generator.initialize(new ECGenParameterSpec(CURVE));
        return generator.generateKeyPair();
    }

    /** ECDSA with SHA-256; the signature is a DER sequence of two numbers. */
    public static byte[] sign(PrivateKey key, byte[] data) throws GeneralSecurityException {
        Signature signature = Signature.getInstance(SIGNATURE_ALGORITHM);
        signature.initSign(key);
        signature.update(data);
        return signature.sign();
    }

    public static boolean isPair(PublicKey publicKey, PrivateKey privateKey) {
        try {
            byte[] probe = {1, 2, 3, 4};
            Signature verifier = Signature.getInstance(SIGNATURE_ALGORITHM);
            verifier.initVerify(publicKey);
            verifier.update(probe);
            return verifier.verify(sign(privateKey, probe));
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}
