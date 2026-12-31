package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Collections;
import java.util.Locale;

/**
 * A self-signed server certificate with its private key.
 * <p>
 * Neither Android nor the JDK has a public API that creates a certificate, but the format is small
 * enough to be written by hand; everything cryptographic is left to the platform. It has to run on
 * Android API 26 as well, which the compiler does not check here.
 */
public final class SelfSignedCertificate {
    /** Apple's systems refuse certificates that are valid for more than 825 days. */
    static final int VALID_DAYS = 820;
    /** Of the one for a validation, which is used for a minute. */
    private static final int VALIDATION_DAYS = 7;
    /** The clocks of the clients may be behind. */
    private static final int BACKDATED_DAYS = 1;

    public final X509Certificate certificate;
    public final PrivateKey privateKey;

    SelfSignedCertificate(X509Certificate certificate, PrivateKey privateKey) {
        this.certificate = certificate;
        this.privateKey = privateKey;
    }

    /**
     * @param dnsNames  ASCII host names the certificate is for
     * @param addresses IP addresses it is for
     */
    static SelfSignedCertificate generate(Collection<String> dnsNames, Collection<InetAddress> addresses,
                                          Instant now) throws GeneralSecurityException, IOException {
        return generate(dnsNames, addresses, now, VALID_DAYS, new byte[0]);
    }

    /**
     * What the authority wants to see when it validates a name through port 443 (RFC 8737): only
     * that name, and what it has asked for in an extension no other certificate has.
     *
     * @param digest the SHA-256 of the key authorization
     */
    public static SelfSignedCertificate forValidation(String host, byte[] digest, Instant now)
            throws GeneralSecurityException, IOException {
        return generate(Collections.singletonList(host), Collections.emptyList(), now, VALIDATION_DAYS,
                //acmeIdentifier
                extension(oid(1, 3, 6, 1, 5, 5, 7, 1, 31), true, der(TAG_OCTET_STRING, digest)));
    }

    private static SelfSignedCertificate generate(Collection<String> dnsNames, Collection<InetAddress> addresses,
                                                  Instant now, int validDays, byte[] additionalExtension)
            throws GeneralSecurityException, IOException {
        KeyPair keys = EcKeys.generate();

        //positive, never zero and 16 bytes long: browsers reject two certificates that share issuer and serial
        BigInteger serial = new BigInteger(127, new SecureRandom()).setBit(126);
        //a name of its own as well, because NSS (Firefox) compares every certificate of one name with
        //all the others it has seen
        String commonName = "SHTTPS " + serial.toString(16).substring(0, 8);

        byte[] name = der(TAG_SEQUENCE, der(TAG_SET, der(TAG_SEQUENCE,
                oid(2, 5, 4, 3), der(TAG_UTF8_STRING, commonName.getBytes(StandardCharsets.UTF_8)))));
        byte[] validity = der(TAG_SEQUENCE,
                time(now.minus(BACKDATED_DAYS, ChronoUnit.DAYS)),
                time(now.plus(validDays, ChronoUnit.DAYS)));

        ByteArrayOutputStream alternativeNames = new ByteArrayOutputStream();
        for (String dnsName : dnsNames) {
            alternativeNames.write(der(TAG_SAN_DNS, dnsName.getBytes(StandardCharsets.US_ASCII)));
        }
        for (InetAddress address : addresses) {
            alternativeNames.write(der(TAG_SAN_IP, address.getAddress()));
        }

        byte[] extensions = der(TAG_EXTENSIONS, der(TAG_SEQUENCE,
                //basicConstraints: not a CA, so that whoever gets hold of the key of a certificate
                //the user has decided to trust cannot issue others with it
                extension(oid(2, 5, 29, 19), true, der(TAG_SEQUENCE)),
                //keyUsage: digitalSignature, the first of the bits
                extension(oid(2, 5, 29, 15), true, der(TAG_BIT_STRING, new byte[]{7, (byte) 0x80})),
                //extKeyUsage: serverAuth
                extension(oid(2, 5, 29, 37), false,
                        der(TAG_SEQUENCE, oid(1, 3, 6, 1, 5, 5, 7, 3, 1))),
                //subjectAltName
                extension(oid(2, 5, 29, 17), false,
                        der(TAG_SEQUENCE, alternativeNames.toByteArray())),
                additionalExtension));

        byte[] toBeSigned = der(TAG_SEQUENCE,
                der(TAG_VERSION, der(TAG_INTEGER, new byte[]{2})),//X.509 v3
                der(TAG_INTEGER, serial.toByteArray()),
                EcKeys.SIGNATURE_ALGORITHM_ID, name, validity, name,
                keys.getPublic().getEncoded(),
                extensions);
        byte[] signature = EcKeys.sign(keys.getPrivate(), toBeSigned);
        byte[] encoded = der(TAG_SEQUENCE, toBeSigned, EcKeys.SIGNATURE_ALGORITHM_ID,
                der(TAG_BIT_STRING, new byte[]{0}, signature));
        return new SelfSignedCertificate(parse(encoded), keys.getPrivate());
    }

    static X509Certificate parse(byte[] encoded) throws GeneralSecurityException {
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(encoded));
    }

    /** Whether the private key is the one the certificate was made for. */
    boolean isKeyMatching() {
        return EcKeys.isPair(certificate.getPublicKey(), privateKey);
    }

    /** A key store in memory with nothing but this certificate, its key protected by {@code password}. */
    public KeyStore toKeyStore(String password) throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("shttps", privateKey, password.toCharArray(), new Certificate[]{certificate});
        return keyStore;
    }

    /** The SHA-256 fingerprint in the form browsers show it: {@code AB:CD:...}. */
    public static String getFingerprint(X509Certificate certificate) throws GeneralSecurityException {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
        StringBuilder result = new StringBuilder(hash.length * 3);
        for (byte b : hash) {
            if (result.length() > 0) result.append(':');
            result.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return result.toString();
    }
}
