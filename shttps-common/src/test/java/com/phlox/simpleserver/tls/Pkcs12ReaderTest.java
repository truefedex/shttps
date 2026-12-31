package com.phlox.simpleserver.tls;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.Arrays;

/**
 * The files are those of {@link CertificateFilesTest} put into key stores by OpenSSL 3.2, and in one
 * case by Windows 11. The JDK can open most of them, so it tells what has to come out.
 */
public class Pkcs12ReaderTest {
    private static byte[] read(String name) throws IOException {
        try (InputStream in = Pkcs12ReaderTest.class.getResourceAsStream("/tls/" + name)) {
            return in.readAllBytes();
        }
    }

    private static KeyStore load(byte[] file, String password) throws Exception {
        KeyStore result = KeyStore.getInstance("PKCS12");
        result.load(new ByteArrayInputStream(file), password.toCharArray());
        return result;
    }

    private static Problem problemOf(byte[] file, String password) {
        return assertThrows(ImportException.class, () -> new CertificateFiles().addKeyStore(file, password)).problem;
    }

    /** Reads it without the help of the platform and compares. */
    private static void check(byte[] file, String password, String keyPassword, int chainLength) throws Exception {
        CertificateFiles files = new CertificateFiles();
        files.addKeyStore(file, password);
        KeyStore result = load(files.toKeyStore(keyPassword, "new"), "new");

        KeyStore expected = load(file, password);
        String alias = expected.aliases().nextElement(), newAlias = result.aliases().nextElement();
        Certificate[] chain = result.getCertificateChain(newAlias);
        assertEquals(chainLength, chain.length);
        assertArrayEquals(expected.getCertificateChain(alias), chain);
        assertEquals(expected.getKey(alias, keyPassword.toCharArray()), result.getKey(newAlias, "new".toCharArray()));
    }

    @ParameterizedTest
    @CsvSource({"rsa-openssl3,3", "ec-aes128-sha512,1", "ec-des3,1", "ec-windows,1"})
    void filesOfOthers(String name, int chainLength) throws Exception {
        byte[] file = read(name + ".p12");
        check(file, "secret", "secret", chainLength);
        for (String wrong : new String[]{"", "Secret", "secret "}) {
            assertEquals(Problem.WRONG_PASSWORD, problemOf(file, wrong));
        }
    }

    @Test
    void onlyTheKeyIsEncrypted() throws Exception {
        check(read("ec-nomac.p12"), "secret", "secret", 1);
        CertificateFiles files = new CertificateFiles();
        files.addKeyStore(read("ec-nomac.p12"), "wrong");//nothing to tell it by
        assertEquals(Problem.WRONG_PASSWORD,
                assertThrows(ImportException.class, () -> files.toKeyStore("wrong", "new")).problem);
    }

    @ParameterizedTest
    @CsvSource({"ec-plain,secret", "ec-utf8,пароль ü€"})
    void filesTheJdkHasTroubleWith(String name, String password) throws Exception {
        byte[] file = read(name + ".p12");
        CertificateFiles files = new CertificateFiles();
        files.addKeyStore(file, password);
        assertEquals(name.equals("ec-utf8"), files.needsPassword());
        Certificate certificate = load(files.toKeyStore(password, "new"), "new").getCertificate("shttps");
        assertEquals(load(read("ec-des3.p12"), "secret").getCertificate("1"), certificate);
        assertEquals(Problem.WRONG_PASSWORD, problemOf(file, "wrong"));
    }

    @Test
    void anEmptyPassword() throws Exception {
        CertificateFiles files = new CertificateFiles();
        files.addKeyStore(read("ec-empty.p12"), "");
        assertEquals(1, load(files.toKeyStore("", "new"), "new").getCertificateChain("shttps").length);
        assertEquals(Problem.WRONG_PASSWORD, problemOf(read("ec-empty.p12"), "secret"));
    }

    private static byte[] makeWithJdk(String password, String keyPassword) throws Exception {
        KeyStore source = load(read("rsa-openssl3.p12"), "secret");
        String alias = source.aliases().nextElement();
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        //what has no key is not in the way
        keyStore.setCertificateEntry("trusted", load(read("ec-des3.p12"), "secret").getCertificate("1"));
        keyStore.setKeyEntry("mine", source.getKey(alias, "secret".toCharArray()), keyPassword.toCharArray(),
                source.getCertificateChain(alias));
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        keyStore.store(file, password.toCharArray());
        return file.toByteArray();
    }

    @ParameterizedTest
    @ValueSource(strings = {"secret", "a very long one that needs more than a single block of the hash"})
    void filesOfTheJdk(String password) throws Exception {
        byte[] file = makeWithJdk(password, password);
        CertificateFiles files = new CertificateFiles();
        files.addKeyStore(file, password);
        KeyStore result = load(files.toKeyStore(password, "new"), "new");
        assertEquals(3, result.getCertificateChain("shttps").length);
        assertEquals(Problem.WRONG_PASSWORD, problemOf(file, password + "1"));
    }

    @Test
    void aKeyWithAPasswordOfItsOwn() throws Exception {
        CertificateFiles files = new CertificateFiles();
        files.addKeyStore(makeWithJdk("outer1", "inner2"), "outer1");
        assertTrue(files.needsPassword());
        assertEquals(Problem.WRONG_PASSWORD,
                assertThrows(ImportException.class, () -> files.toKeyStore("outer1", "new")).problem);
        assertNotNull(load(files.toKeyStore("inner2", "new"), "new").getKey("shttps", "new".toCharArray()));
    }

    @Test
    void aStoreWithoutAKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setCertificateEntry("a", load(read("ec-des3.p12"), "secret").getCertificate("1"));
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        keyStore.store(file, "secret".toCharArray());
        assertEquals(Problem.UNREADABLE, problemOf(file.toByteArray(), "secret"));
    }

    @Test
    void openingOneThePlatformKnowsOrNot() throws Exception {
        for (String name : new String[]{"ec-des3.p12", "rsa-openssl3.p12"}) {
            KeyStore keyStore = CertificateFiles.openKeyStore(read(name), "secret", "secret");
            assertTrue(keyStore.getKey(keyStore.aliases().nextElement(), "secret".toCharArray()) instanceof PrivateKey);
        }
        assertEquals(Problem.WRONG_PASSWORD, assertThrows(ImportException.class,
                () -> CertificateFiles.openKeyStore(read("ec-des3.p12"), "wrong", "wrong")).problem);
        assertEquals(Problem.UNREADABLE, assertThrows(ImportException.class,
                () -> CertificateFiles.openKeyStore(new byte[]{1, 2, 3}, "secret", "secret")).problem);
    }

    @Test
    void damagedFiles() throws Exception {
        //without encryption and the MAC, or nearly everything would be found by those
        DerReader pfx = DerReader.of(read("ec-plain.p12"));
        byte[] file = Der.der(Der.TAG_SEQUENCE, pfx.next().encoded(), pfx.next().encoded());
        new CertificateFiles().addKeyStore(file, "");
        for (int i = 0; i < file.length; i++) {
            for (int bit = 0; bit < 8; bit++) {
                byte[] damaged = file.clone();
                damaged[i] ^= (byte) (1 << bit);
                try {
                    new CertificateFiles().addKeyStore(damaged, "");
                } catch (ImportException expected) {
                    //or it was in a place that does not matter
                }
            }
            byte[] shorter = Arrays.copyOf(file, i);
            assertThrows(ImportException.class, () -> new CertificateFiles().addKeyStore(shorter, ""));
        }
    }
}
