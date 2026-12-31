package com.phlox.simpleserver.tls;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.phlox.simpleserver.SHTTPSConfigAndroid;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.KeyStore;

/**
 * Key stores as a backup of a desktop may bring them. Before Android 14 the platform does not open
 * those of OpenSSL 3, so it is to be run on such a version and on a recent one.
 */
@RunWith(AndroidJUnit4.class)
public class InstalledCertificateAndroidTest {
    private static final String PREFERENCES = "installed_certificate_test";
    /** In the test resources of shttps-common; made by OpenSSL 3, except for that of Windows. */
    private static final String[] FILES = {"rsa-openssl3", "ec-windows", "ec-aes128-sha512", "ec-des3"};

    private Context context;
    private SHTTPSConfigAndroid config;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        config = new SHTTPSConfigAndroid(context, PREFERENCES, null);
    }

    @After
    public void tearDown() {
        context.deleteSharedPreferences(PREFERENCES);
    }

    private static byte[] read(String name) throws IOException {
        try (InputStream in = InstalledCertificateAndroidTest.class.getResourceAsStream("/tls/" + name + ".p12")) {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) > 0; ) result.write(buffer, 0, count);
            return result.toByteArray();
        }
    }

    @Test
    public void restoredFilesAreServed() throws Exception {
        for (String name : FILES) {
            config.installTLSCertBytes(read(name));
            config.setTLSKeystorePassword("secret");
            ServerKeyStore used = ServerKeyStore.of(config);
            assertEquals(name, ServerKeyStore.Source.INSTALLED, used.source);
            String alias = used.keyStore.aliases().nextElement();
            assertNotNull(name, used.keyStore.getKey(alias, used.keyPassword.toCharArray()));
            assertEquals(name, name.startsWith("rsa") ? 3 : 1, used.keyStore.getCertificateChain(alias).length);

            config.setTLSKeystorePassword("wrong");
            assertNull(name, config.getTLSCert());
        }
    }

    /** Only the platform reads BER, so for such a file a wrong password has to be told by its own error. */
    @Test
    public void anIndefiniteLength() throws Exception {
        byte[] der = read("ec-des3");
        assertEquals("two bytes of length", (byte) 0x82, der[1]);
        byte[] file = new byte[der.length];//two bytes less in front, two more at the end
        file[0] = der[0];
        file[1] = (byte) 0x80;
        System.arraycopy(der, 4, file, 2, der.length - 4);
        assertEquals(CertificateFiles.Problem.UNREADABLE, assertThrows(CertificateFiles.ImportException.class,
                () -> new CertificateFiles().addKeyStore(file, "wrong")).problem);

        config.installTLSCertBytes(file);
        config.setTLSKeystorePassword("secret");
        assertNotNull(config.getTLSCert());
        config.setTLSKeystorePassword("wrong");
        assertNull(config.getTLSCert());
    }

    /** Also what the platform would open, so that nothing depends on its version. */
    @Test
    public void ourOwnReader() throws Exception {
        for (String name : FILES) {
            CertificateFiles files = new CertificateFiles();
            files.addKeyStore(read(name), "secret");
            KeyStore result = KeyStore.getInstance("PKCS12");
            result.load(new ByteArrayInputStream(files.toKeyStore("secret", "new")), "new".toCharArray());
            assertNotNull(name, result.getKey(result.aliases().nextElement(), "new".toCharArray()));
            assertEquals(name, CertificateFiles.Problem.WRONG_PASSWORD,
                    assertThrows(CertificateFiles.ImportException.class,
                            () -> new CertificateFiles().addKeyStore(read(name), "wrong")).problem);
        }
    }
}
