package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.TAG_INTEGER;
import static com.phlox.simpleserver.tls.Der.TAG_OCTET_STRING;
import static com.phlox.simpleserver.tls.Der.TAG_OID;
import static com.phlox.simpleserver.tls.Der.TAG_SEQUENCE;
import static com.phlox.simpleserver.tls.Der.der;
import static com.phlox.simpleserver.tls.Der.oid;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * A certificate the user has in files that are not key stores: PEM, DER or PKCS#7 (.p7b). Often there
 * are two of them, one with the certificate and its chain and one with the key, so files are added
 * until {@link #needsKey()} and {@link #needsCertificate()} are both false. What is in a file is told
 * by its content, since the extensions mean little: a .crt may be PEM as well as DER.
 * <p>
 * The result is a PKCS#12 key store, so that nothing else has to know about these formats.
 */
public final class CertificateFiles {
    public enum Problem {
        /** Neither a certificate nor a key in there. */
        UNREADABLE,
        /** Not RSA or EC, or encrypted in a way that is not known here. */
        UNSUPPORTED_KEY,
        WRONG_PASSWORD,
        /** None of the certificates belongs to the key. */
        KEY_MISMATCH
    }

    public static final class ImportException extends Exception {
        public final Problem problem;

        ImportException(Problem problem) {
            //without a cause: its message may quote the key
            super(problem.name());
            this.problem = problem;
        }
    }

    private enum KeyFormat {
        PKCS8,
        ENCRYPTED_PKCS8,
        /** RSAPrivateKey or ECPrivateKey without anything around it that says which of them. */
        BARE
    }

    private static final int JKS_MAGIC = 0xfeedfeed;
    private static final String BEGIN = "-----BEGIN ";
    private static final String DASHES = "-----";
    private static final String DEK_INFO = "DEK-Info:";
    private static final byte[] RSA = oid(1, 2, 840, 113549, 1, 1, 1);
    private static final byte[] EC = oid(1, 2, 840, 10045, 2, 1);

    private final List<X509Certificate> certificates = new ArrayList<>();
    private byte[] key;
    private KeyFormat keyFormat;
    /** The cipher of a key that is encrypted as a whole, else null. */
    private String keyEncryption;

    /** Java's own kind of key store, which Android cannot open. */
    public static boolean isJks(byte[] file) {
        return file.length > 4 && ByteBuffer.wrap(file).getInt() == JKS_MAGIC;
    }

    /** Whether the file is for this class; what is not may be a key store. */
    public static boolean isSupported(byte[] file) {
        if (isPem(file)) return true;
        try {
            return !isKeyStore(DerReader.of(file));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isPem(byte[] file) {
        return toText(file).contains(BEGIN);
    }

    private static String toText(byte[] file) {
        return new String(file, StandardCharsets.ISO_8859_1);
    }

    /** PKCS#12 begins with its version, which is 3; that of the keys is 0 or 1. */
    private static boolean isKeyStore(DerReader element) {
        DerReader first = element.next();
        return first.tag() == TAG_INTEGER && first.intValue() > 1;
    }

    /** Takes over what is in the file. A key replaces the one there was. */
    public void add(byte[] file) throws ImportException {
        int certificatesBefore = certificates.size();
        byte[] keyBefore = key;
        try {
            if (isPem(file)) addPem(toText(file));
            else addDer(file);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ImportException(Problem.UNREADABLE);
        }
        if (certificates.size() == certificatesBefore && key == keyBefore) {
            throw new ImportException(Problem.UNREADABLE);
        }
    }

    /**
     * Takes over what is in a PKCS#12 key store. That is for those which the platform's own
     * {@link KeyStore} does not open. One it does open may be {@link Problem#UNREADABLE} here, as only
     * DER is understood and some programs write BER. Too slow for a UI thread.
     *
     * @param password that of the file; {@link #toKeyStore} wants that of the key, usually the same
     */
    public void addKeyStore(byte[] file, String password) throws ImportException {
        Pkcs12Reader content;
        try {
            content = new Pkcs12Reader(file, password);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ImportException(getProblem(e));
        }
        try {
            for (byte[] certificate : content.certificates) addCertificates(certificate);
        } catch (GeneralSecurityException e) {
            throw new ImportException(Problem.UNREADABLE);
        }
        if (content.key != null) {
            setKey(content.key, content.keyEncrypted ? KeyFormat.ENCRYPTED_PKCS8 : KeyFormat.PKCS8, null);
        }
        if (needsKey() || needsCertificate()) throw new ImportException(Problem.UNREADABLE);
    }

    /**
     * Opens a PKCS#12 key store, also if the platform cannot.
     *
     * @param keyPassword that of the key, with which it can be taken out of the result
     */
    public static KeyStore openKeyStore(byte[] file, String storePassword, String keyPassword)
            throws ImportException, GeneralSecurityException, IOException {
        KeyStore result = KeyStore.getInstance("PKCS12");
        try {
            result.load(new ByteArrayInputStream(file), storePassword.toCharArray());
            return result;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            CertificateFiles files = new CertificateFiles();
            try {
                files.addKeyStore(file, storePassword);
            } catch (ImportException ours) {
                ours.addSuppressed(e);
                throw ours;
            }
            result = KeyStore.getInstance("PKCS12");
            result.load(new ByteArrayInputStream(files.toKeyStore(keyPassword, keyPassword)),
                    keyPassword.toCharArray());
            return result;
        }
    }

    private void addPem(String text) throws GeneralSecurityException, ImportException {
        int at = 0;
        while ((at = text.indexOf(BEGIN, at)) >= 0) {
            int typeStart = at + BEGIN.length();
            int typeEnd = text.indexOf(DASHES, typeStart);
            if (typeEnd < 0) return;
            String type = text.substring(typeStart, typeEnd);
            int bodyStart = typeEnd + DASHES.length();
            int bodyEnd = text.indexOf("-----END " + type + DASHES, bodyStart);
            if (bodyEnd < 0) throw new IllegalArgumentException("Truncated");
            addPemBlock(type, text.substring(bodyStart, bodyEnd));
            at = bodyEnd + 1;
        }
    }

    private void addPemBlock(String type, String body) throws GeneralSecurityException, ImportException {
        switch (type) {
            case "CERTIFICATE":
            case "X509 CERTIFICATE":
            case "PKCS7":
                addCertificates(decode(body));
                break;
            case "PRIVATE KEY":
                setKey(decode(body), KeyFormat.PKCS8, null);
                break;
            case "ENCRYPTED PRIVATE KEY":
                setKey(decode(body), KeyFormat.ENCRYPTED_PKCS8, null);
                break;
            case "RSA PRIVATE KEY":
            case "EC PRIVATE KEY":
                String encryption = null;
                int info = body.indexOf(DEK_INFO);
                if (info >= 0) {
                    int lineEnd = body.indexOf('\n', info);
                    if (lineEnd < 0) throw new IllegalArgumentException("DEK-Info");
                    encryption = body.substring(info + DEK_INFO.length(), lineEnd);
                    body = body.substring(lineEnd);
                }
                setKey(decode(body), KeyFormat.BARE, encryption);
                break;
            default:
                //that of OpenSSH for one
                if (type.endsWith("PRIVATE KEY")) throw new ImportException(Problem.UNSUPPORTED_KEY);
                //parameters, public keys, requests: nothing to be missed
        }
    }

    private static byte[] decode(String base64) {
        return Base64.getMimeDecoder().decode(base64);
    }

    private void addDer(byte[] file) throws GeneralSecurityException {
        DerReader element = DerReader.of(file);
        DerReader first = element.next();
        if (first.tag() == TAG_INTEGER) {
            if (first.intValue() > 1) throw new IllegalArgumentException("A key store");
            boolean named = element.next().tag() == TAG_SEQUENCE;
            setKey(file, named ? KeyFormat.PKCS8 : KeyFormat.BARE, null);
        } else if (first.tag() == TAG_SEQUENCE && first.hasNext() && first.next().tag() == TAG_OID) {
            setKey(file, KeyFormat.ENCRYPTED_PKCS8, null);
        } else {
            addCertificates(file);
        }
    }

    /** One certificate, or a PKCS#7 container with several. */
    private void addCertificates(byte[] der) throws GeneralSecurityException {
        for (Certificate c : CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(der))) {
            if (c instanceof X509Certificate && !certificates.contains(c)) certificates.add((X509Certificate) c);
        }
    }

    private void setKey(byte[] key, KeyFormat format, @Nullable String encryption) {
        this.key = key;
        this.keyFormat = format;
        this.keyEncryption = encryption;
    }

    public boolean needsKey() {
        return key == null;
    }

    public boolean needsCertificate() {
        return certificates.isEmpty();
    }

    public boolean needsPassword() {
        return keyFormat == KeyFormat.ENCRYPTED_PKCS8 || keyEncryption != null;
    }

    /** For a key store made here, whose password nobody has to know. */
    public static String createStorePassword() {
        return new BigInteger(130, new SecureRandom()).toString(32);
    }

    /**
     * Too slow for a UI thread if there is a password.
     *
     * @param keyPassword   that of the key, ignored if it has none
     * @param storePassword of the result, both for the store and for the key in it
     */
    public byte[] toKeyStore(@Nullable String keyPassword, String storePassword)
            throws ImportException, GeneralSecurityException, IOException {
        if (needsKey() || needsCertificate()) throw new IllegalStateException("Incomplete");
        byte[] plainKey = needsPassword() ? decryptKey(keyPassword == null ? "" : keyPassword) : key;
        if (keyFormat != KeyFormat.BARE) checkAlgorithm(plainKey);

        X509Certificate certificate = null;
        PrivateKey privateKey = null;
        for (X509Certificate candidate : certificates) {
            PrivateKey parsed = getKeyOf(candidate, plainKey);
            //the old one may still be in the file next to the renewed one
            if (parsed != null && (certificate == null ||
                    candidate.getNotAfter().after(certificate.getNotAfter()))) {
                certificate = candidate;
                privateKey = parsed;
            }
        }
        if (certificate == null) throw new ImportException(Problem.KEY_MISMATCH);

        char[] password = storePassword.toCharArray();
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("shttps", privateKey, password, getChain(certificate).toArray(new Certificate[0]));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        keyStore.store(result, password);
        return result.toByteArray();
    }

    private byte[] decryptKey(String password) throws ImportException {
        try {
            byte[] result = keyEncryption != null ? EncryptedKeys.decryptLegacy(key, keyEncryption, password)
                    : EncryptedKeys.decryptPkcs8(key, password);
            //one wrong password in 256 passes for a good one so far
            if (!isKey(result)) throw new ImportException(Problem.WRONG_PASSWORD);
            return result;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ImportException(getProblem(e));
        }
    }

    /** What an exception of {@link EncryptedKeys} or {@link Pkcs12Reader} means. */
    private static Problem getProblem(Exception e) {
        if (e instanceof NoSuchAlgorithmException) return Problem.UNSUPPORTED_KEY;
        return e instanceof GeneralSecurityException ? Problem.WRONG_PASSWORD : Problem.UNREADABLE;
    }

    private static boolean isKey(byte[] decrypted) {
        try {
            return DerReader.of(decrypted).next().tag() == TAG_INTEGER;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void checkAlgorithm(byte[] pkcs8) throws ImportException {
        try {
            DerReader info = DerReader.of(pkcs8);
            info.next(TAG_INTEGER);
            DerReader id = info.next(TAG_SEQUENCE).next(TAG_OID);
            if (!id.is(RSA) && !id.is(EC)) throw new ImportException(Problem.UNSUPPORTED_KEY);
        } catch (IllegalArgumentException e) {
            throw new ImportException(Problem.UNREADABLE);
        }
    }

    /** @return the key if it is the one of this certificate, else null */
    private @Nullable PrivateKey getKeyOf(X509Certificate certificate, byte[] plainKey) {
        try {
            String algorithm = certificate.getPublicKey().getAlgorithm();
            if (!algorithm.equals("RSA") && !algorithm.equals("EC")) return null;
            byte[] pkcs8 = plainKey;
            if (keyFormat == KeyFormat.BARE) {
                //what is missing, down to the curve, is what the certificate says about its key
                byte[] algorithmId = DerReader.of(certificate.getPublicKey().getEncoded())
                        .next(TAG_SEQUENCE).encoded();
                pkcs8 = der(TAG_SEQUENCE, der(TAG_INTEGER, new byte[]{0}), algorithmId,
                        der(TAG_OCTET_STRING, plainKey));
            }
            PrivateKey result = KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));

            byte[] probe = {1, 2, 3, 4};
            Signature signature = Signature.getInstance(algorithm.equals("RSA") ? "SHA256withRSA" : "SHA256withECDSA");
            signature.initSign(result);
            signature.update(probe);
            byte[] signed = signature.sign();
            signature.initVerify(certificate.getPublicKey());
            signature.update(probe);
            return signature.verify(signed) ? result : null;
        } catch (GeneralSecurityException | RuntimeException e) {
            //a key of the other kind; some providers throw unchecked exceptions for those
            return null;
        }
    }

    /** Files hold the certificates in any order, but clients expect each to be followed by its issuer. */
    private List<X509Certificate> getChain(X509Certificate certificate) {
        List<X509Certificate> chain = new ArrayList<>();
        X509Certificate last = certificate;
        while (last != null) {
            chain.add(last);
            X509Certificate issuer = null;
            for (X509Certificate candidate : certificates) {
                if (!chain.contains(candidate) && isIssuedBy(last, candidate)) {
                    issuer = candidate;
                    break;
                }
            }
            last = issuer;
        }
        return chain;
    }

    private static boolean isIssuedBy(X509Certificate certificate, X509Certificate issuer) {
        if (!certificate.getIssuerX500Principal().equals(issuer.getSubjectX500Principal())) return false;
        try {
            //authorities have several certificates of one name
            certificate.verify(issuer.getPublicKey());
            return true;
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}
