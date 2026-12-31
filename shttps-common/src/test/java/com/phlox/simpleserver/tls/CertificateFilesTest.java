package com.phlox.simpleserver.tls;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.tls.CertificateFiles.ImportException;
import com.phlox.simpleserver.tls.CertificateFiles.Problem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * With files made by OpenSSL 3.2 for the purpose: root.pem has issued intermediate.pem, and that
 * rsa.pem and ec.pem (P-384). The password is always "secret", and the keys are of no use anywhere.
 */
public class CertificateFilesTest {
    private static final String STORE_PASSWORD = "store";

    /** With the line ends of Unix, whatever Git has made of them. */
    private static byte[] read(String name) throws IOException {
        try (InputStream in = CertificateFilesTest.class.getResourceAsStream("/tls/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII).replace("\r", "")
                    .getBytes(StandardCharsets.US_ASCII);
        }
    }

    private static byte[] withWindowsLineEnds(byte[] file) {
        return new String(file, StandardCharsets.US_ASCII).replace("\n", "\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** What is in the first block of a PEM file. */
    private static byte[] der(String name) throws IOException {
        String text = new String(read(name), StandardCharsets.US_ASCII);
        return Base64.getMimeDecoder().decode(text.replaceFirst("(?s).*?-----BEGIN [^-]*-----(.*?)-----END.*", "$1"));
    }

    private static byte[] join(byte[]... files) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        for (byte[] file : files) result.write(file);
        return result.toByteArray();
    }

    private static CertificateFiles files(byte[]... contents) throws ImportException {
        CertificateFiles files = new CertificateFiles();
        for (byte[] content : contents) {
            assertTrue(CertificateFiles.isSupported(content));
            files.add(content);
        }
        return files;
    }

    /** The names in the chain, after checking that the key can be used. */
    private static List<String> convert(CertificateFiles files, String keyPassword) throws Exception {
        assertFalse(files.needsKey());
        assertFalse(files.needsCertificate());
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(new ByteArrayInputStream(files.toKeyStore(keyPassword, STORE_PASSWORD)),
                STORE_PASSWORD.toCharArray());
        String alias = keyStore.aliases().nextElement();
        assertNotNull(keyStore.getKey(alias, STORE_PASSWORD.toCharArray()));
        List<String> names = new ArrayList<>();
        for (Certificate c : keyStore.getCertificateChain(alias)) {
            names.add(((X509Certificate) c).getSubjectX500Principal().getName().substring("CN=".length()));
        }
        return names;
    }

    private static Problem problemOf(CertificateFiles files, String keyPassword) {
        return assertThrows(ImportException.class, () -> files.toKeyStore(keyPassword, STORE_PASSWORD)).problem;
    }

    @ParameterizedTest
    @CsvSource({"rsa.pem,rsa-pkcs8.key", "rsa.pem,rsa-pkcs1.key", "ec.pem,ec-pkcs8.key", "ec.pem,ec-sec1.key"})
    void aCertificateAndAKey(String certificate, String key) throws Exception {
        for (boolean keyFirst : new boolean[]{false, true}) {
            byte[] first = read(keyFirst ? key : certificate), second = read(keyFirst ? certificate : key);
            CertificateFiles files = files(first);
            assertEquals(keyFirst, files.needsCertificate());
            assertEquals(!keyFirst, files.needsKey());
            files.add(second);
            assertFalse(files.needsPassword());
            assertEquals(List.of("home.example.org"), convert(files, null));
        }
        assertEquals(List.of("home.example.org"), convert(files(join(read(certificate), read(key))), null), "one file");
    }

    @ParameterizedTest
    @CsvSource({"rsa.pem,rsa-pkcs8.key", "rsa.p7b,rsa-pkcs1.key", "rsa.pem,rsa-pbes2-aes256.key",
            "rsa.pem,rsa-pkcs1-aes256.key", "rsa.pem,rsa-pkcs1-des3.key", "ec.pem,ec-sec1.key", "ec.pem,ec-sec1-aes128.key"})
    void withWindowsLineEnds(String certificate, String key) throws Exception {
        CertificateFiles files = files(withWindowsLineEnds(read(certificate)), withWindowsLineEnds(read(key)));
        assertEquals("home.example.org", convert(files, files.needsPassword() ? "secret" : null).get(0));
    }

    @ParameterizedTest
    @CsvSource({"rsa.pem,rsa-pkcs8.key", "rsa.pem,rsa-pkcs1.key", "ec.pem,ec-pkcs8.key"})
    void theSameInDer(String certificate, String key) throws Exception {
        assertEquals(List.of("home.example.org"), convert(files(der(certificate), der(key)), null));
    }

    @Test
    void aBareEcKeyInDer() throws Exception {
        //the first block of ec-sec1.key is the curve
        String text = new String(read("ec-sec1.key"), StandardCharsets.US_ASCII);
        byte[] key = Base64.getMimeDecoder().decode(text.replaceFirst(
                "(?s).*-----BEGIN EC PRIVATE KEY-----(.*)-----END.*", "$1"));
        assertEquals(List.of("home.example.org"), convert(files(der("ec.pem"), key), null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rsa-pbes2-aes256.key", "rsa-pbes1-des3.key", "rsa-pkcs1-aes256.key", "rsa-pkcs1-des3.key",
            "ec-pbes2-aes128-sha512.key", "ec-pbes2-des3-sha1.key", "ec-sec1-aes128.key"})
    void anEncryptedKey(String key) throws Exception {
        CertificateFiles files = files(read(key.startsWith("rsa") ? "rsa.pem" : "ec.pem"), read(key));
        assertTrue(files.needsPassword());
        assertEquals(Problem.WRONG_PASSWORD, problemOf(files, null));
        //enough of them for one that seems to be right until the key is looked at
        for (int i = 0; i < (key.contains("pkcs1") ? 600 : 3); i++) {
            assertEquals(Problem.WRONG_PASSWORD, problemOf(files, "wrong" + i));
        }
        assertEquals(List.of("home.example.org"), convert(files, "secret"), "after a wrong one");
    }

    @Test
    void anEncryptedKeyInDer() throws Exception {
        CertificateFiles files = files(der("rsa.pem"), der("rsa-pbes2-aes256.key"));
        assertTrue(files.needsPassword());
        assertEquals(List.of("home.example.org"), convert(files, "secret"));
    }

    @Test
    void theChainIsPutInOrder() throws Exception {
        List<String> expected = List.of("home.example.org", "Test Intermediate", "Test Root");
        byte[] root = read("root.pem"), intermediate = read("intermediate.pem"), key = read("rsa-pkcs8.key");
        assertEquals(expected, convert(files(join(root, read("rsa.pem"), intermediate, key)), null));
        assertEquals(expected, convert(files(join(read("rsa.pem"), intermediate, root), key), null));
        assertEquals(expected.subList(0, 2), convert(files(key, join(read("rsa.pem"), intermediate)), null));
        assertEquals(expected.subList(0, 1), convert(files(join(root, read("rsa.pem")), key), null), "a gap");
    }

    @Test
    void pkcs7() throws Exception {
        List<String> expected = List.of("home.example.org", "Test Intermediate", "Test Root");
        assertEquals(expected, convert(files(read("rsa.p7b"), read("rsa-pkcs8.key")), null));
        assertEquals(expected, convert(files(der("rsa.p7b"), read("rsa-pkcs8.key")), null));
    }

    @Test
    void ofTwoCertificatesForOneKeyTheOneThatLastsLonger() throws Exception {
        TestAuthority authority = new TestAuthority();
        KeyPair keys = EcKeys.generate();
        Instant now = Instant.now();
        X509Certificate old = authority.issue(keys.getPublic(), "old", now.minusSeconds(999_999), now.minusSeconds(9));
        X509Certificate renewed = authority.issue(keys.getPublic(), "new", now, now.plusSeconds(999_999));
        for (List<X509Certificate> order : List.of(List.of(old, renewed), List.of(renewed, old))) {
            CertificateFiles files = files(order.get(0).getEncoded(), order.get(1).getEncoded(),
                    keys.getPrivate().getEncoded());
            assertEquals("new", convert(files, null).get(0));
        }
    }

    @Test
    void windowsLineEndsAndTextInBetween() throws Exception {
        String text = "Bag Attributes\n    friendlyName: home\n" + new String(read("rsa.pem"), StandardCharsets.US_ASCII)
                + "Bag Attributes: <No Attributes>\n" + new String(read("rsa-pkcs1-aes256.key"), StandardCharsets.US_ASCII);
        byte[] file = text.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
        assertEquals(List.of("home.example.org"), convert(files(file), "secret"));
    }

    @Test
    void whatCannotBeUsed() throws Exception {
        assertEquals(Problem.KEY_MISMATCH, problemOf(files(read("rsa.pem"), read("ec-pkcs8.key")), null));
        assertEquals(Problem.KEY_MISMATCH, problemOf(files(read("rsa.pem"), read("ec-sec1.key")), null));
        assertEquals(Problem.KEY_MISMATCH, problemOf(files(read("intermediate.pem"), read("rsa-pkcs8.key")), null));
        assertEquals(Problem.UNSUPPORTED_KEY, problemOf(files(read("rsa.pem"), read("ed25519.key")), null));
        assertEquals(Problem.UNSUPPORTED_KEY, problemOf(files(read("ec.pem"), read("ec-scrypt.key")), "secret"));
    }

    @ParameterizedTest
    @CsvSource({
            "-----BEGIN OPENSSH PRIVATE KEY-----\\nAAAA\\n-----END OPENSSH PRIVATE KEY-----, UNSUPPORTED_KEY",
            "-----BEGIN PUBLIC KEY-----\\nAAAA\\n-----END PUBLIC KEY-----, UNREADABLE",
            "-----BEGIN CERTIFICATE-----\\nAAAA\\n-----END CERTIFICATE-----, UNREADABLE",
            "-----BEGIN CERTIFICATE-----\\nAAAA, UNREADABLE",
            "-----BEGIN , UNREADABLE",
            "Hello, UNREADABLE",
            "'', UNREADABLE"})
    void whatIsNoCertificate(String text, Problem expected) {
        byte[] file = text.replace("\\n", "\n").getBytes(StandardCharsets.US_ASCII);
        CertificateFiles files = new CertificateFiles();
        assertEquals(expected, assertThrows(ImportException.class, () -> files.add(file)).problem);
        assertTrue(files.needsKey() && files.needsCertificate());
    }

    @Test
    void aBrokenFileIsReportedAndNothingElse() throws Exception {
        for (String name : new String[]{"rsa.pem", "rsa.p7b", "rsa-pkcs8.key", "rsa-pkcs1.key", "ec-pbes2-aes128-sha512.key"}) {
            byte[] good = der(name);
            for (int length = 0; length < good.length; length += 7) {
                byte[] truncated = Arrays.copyOf(good, length);
                assertFalse(CertificateFiles.isSupported(truncated), name + " " + length);
                assertThrows(ImportException.class, () -> new CertificateFiles().add(truncated));
            }
            for (int i = 0; i < good.length; i += 5) {
                byte[] damaged = good.clone();
                damaged[i] ^= 0x55;
                CertificateFiles.isSupported(damaged);
                try {
                    CertificateFiles files = new CertificateFiles();
                    files.add(damaged);
                    files.add(read(!files.needsKey() ? name.startsWith("ec") ? "ec.pem" : "rsa.pem" : "rsa-pkcs8.key"));
                    //not the iterations: the damage may turn them into millions
                    if (!files.needsPassword()) files.toKeyStore("secret", STORE_PASSWORD);
                } catch (ImportException expected) {
                    //or it was in a place that does not matter
                }
            }
        }
    }

    @Test
    void keyStoresAreLeftToOthers() throws Exception {
        for (String type : new String[]{"PKCS12", "JKS"}) {
            KeyStore keyStore = KeyStore.getInstance(type);
            keyStore.load(null, null);
            ByteArrayOutputStream file = new ByteArrayOutputStream();
            keyStore.store(file, "secret".toCharArray());
            assertFalse(CertificateFiles.isSupported(file.toByteArray()), type);
            assertEquals(type.equals("JKS"), CertificateFiles.isJks(file.toByteArray()));
            assertThrows(ImportException.class, () -> new CertificateFiles().add(file.toByteArray()));
        }
        assertFalse(CertificateFiles.isJks(new byte[]{(byte) 0xfe}));
    }

    @Test
    void oidsAsText() {
        for (int[] oid : new int[][]{{1, 2, 840, 113549, 1, 12, 1, 3}, {2, 5, 4, 3}, {2, 16, 840, 1}, {0, 9}}) {
            byte[] encoded = Der.oid(oid[0], oid[1], Arrays.copyOfRange(oid, 2, oid.length));
            String expected = String.join(".", Arrays.stream(oid).mapToObj(Integer::toString).toList());
            assertEquals(expected, DerReader.of(encoded).oidText());
            assertArrayEquals(encoded, DerReader.of(encoded).encoded());
        }
    }
}
