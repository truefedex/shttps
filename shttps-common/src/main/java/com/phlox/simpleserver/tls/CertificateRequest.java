package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.*;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;

/** Asks an authority for a certificate (PKCS#10). */
public final class CertificateRequest {
    private CertificateRequest() {}

    /** @return the request for one ASCII host name, DER encoded */
    public static byte[] create(String host, KeyPair keys) throws GeneralSecurityException {
        byte[] extensions = der(TAG_SEQUENCE,
                //subjectAltName
                extension(oid(2, 5, 29, 17), false, der(TAG_SEQUENCE,
                        der(TAG_SAN_DNS, host.getBytes(StandardCharsets.US_ASCII)))));
        byte[] toBeSigned = der(TAG_SEQUENCE,
                der(TAG_INTEGER, new byte[]{0}),
                der(TAG_SEQUENCE),//no subject: the authority goes by the alternative names
                keys.getPublic().getEncoded(),
                der(TAG_ATTRIBUTES, der(TAG_SEQUENCE,
                        oid(1, 2, 840, 113549, 1, 9, 14),//extensionRequest
                        der(TAG_SET, extensions))));
        return der(TAG_SEQUENCE, toBeSigned, EcKeys.SIGNATURE_ALGORITHM_ID,
                der(TAG_BIT_STRING, new byte[]{0}, EcKeys.sign(keys.getPrivate(), toBeSigned)));
    }
}
