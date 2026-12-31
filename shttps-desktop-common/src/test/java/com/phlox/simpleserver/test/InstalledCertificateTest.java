package com.phlox.simpleserver.test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.phlox.server.SHTTPSConfigImpl;
import com.phlox.simpleserver.tls.CertificateFiles;
import com.phlox.simpleserver.tls.GeneratedCertificate;
import com.phlox.simpleserver.tls.SelfSignedCertificate;
import com.phlox.simpleserver.tls.ServerKeyStore;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;

/** Certificates from files, as the desktop application installs them. */
public class InstalledCertificateTest {
    @TempDir
    Path directory;
    private SHTTPSConfigImpl config;
    private SelfSignedCertificate certificate;

    @BeforeEach
    void setUp() throws Exception {
        config = new SHTTPSConfigImpl(directory.resolve("config.json").toFile());
        certificate = GeneratedCertificate.getOrCreate(config);
    }

    private void assertServed() throws Exception {
        ServerKeyStore used = ServerKeyStore.of(config);
        assertEquals(ServerKeyStore.Source.INSTALLED, used.source);
        String alias = used.keyStore.aliases().nextElement();
        assertEquals(certificate.certificate, used.keyStore.getCertificate(alias));
        assertEquals(certificate.privateKey, used.keyStore.getKey(alias, used.keyPassword.toCharArray()));
    }

    private Path writeKeyStore(String type, String storePassword, String keyPassword) throws Exception {
        KeyStore keyStore = KeyStore.getInstance(type);
        keyStore.load(null, null);
        keyStore.setKeyEntry("a", certificate.privateKey, keyPassword.toCharArray(),
                new Certificate[]{certificate.certificate});
        Path file = directory.resolve("mine." + type.toLowerCase());
        try (OutputStream out = Files.newOutputStream(file)) {
            keyStore.store(out, storePassword.toCharArray());
        }
        return file;
    }

    @Test
    void aJksFileWithTwoPasswords() throws Exception {
        config.setTLSCert(writeKeyStore("JKS", "outer1", "inner2").toString().getBytes());
        config.setTLSKeystorePassword("outer1");
        config.setTLSKeyPassword("inner2");
        assertNotNull(config.getTLSCert());
        assertServed();
        config.setTLSKeyPassword("outer1");
        assertNull(config.getTLSCert(), "with the wrong password");
    }

    @Test
    void aConvertedOneLeavesTheFileOfTheUserAlone() throws Exception {
        Path own = writeKeyStore("PKCS12", "secret", "secret");
        byte[] before = Files.readAllBytes(own);
        config.setTLSCert(own.toString().getBytes());
        config.setTLSKeystorePassword("secret");
        config.setTLSKeyPassword("secret");

        CertificateFiles files = new CertificateFiles();
        files.add(certificate.certificate.getEncoded());
        files.add(certificate.privateKey.getEncoded());
        for (int i = 0; i < 2; i++) {//the second time it replaces its own
            String password = CertificateFiles.createStorePassword();
            config.installConvertedTLSCert(files.toKeyStore(null, password), password);
            assertServed();
        }
        assertArrayEquals(before, Files.readAllBytes(own));
        assertFalse(new File(directory.toFile(), SHTTPSConfigImpl.IMPORTED_TLS_CERT_FILE_NAME + ".tmp").exists());

        config = new SHTTPSConfigImpl(directory.resolve("config.json").toFile());
        assertServed();
    }
}
