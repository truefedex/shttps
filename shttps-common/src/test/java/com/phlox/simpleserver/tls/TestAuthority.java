package com.phlox.simpleserver.tls;

import static com.phlox.simpleserver.tls.Der.*;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** An authority of our own: reads requests without the code that writes them, and issues certificates. */
public final class TestAuthority {
    private static final byte[] KEY_ID = {1, 2, 3, 4, 5, 6, 7, 8};
    private static final byte[] NAME = name("Test CA");

    private final KeyPair keys;
    public final X509Certificate certificate;
    private int serial = 0x80;//with a zero in front, as half of the real ones

    public TestAuthority() throws Exception {
        keys = EcKeys.generate();
        certificate = issue(keys.getPublic(), NAME, Instant.now().minusSeconds(86_400),
                Instant.now().plusSeconds(3650 * 86_400L), der(TAG_SEQUENCE,
                        extension(oid(2, 5, 29, 19), true, der(TAG_SEQUENCE, der(TAG_BOOLEAN, new byte[]{(byte) 0xff})))));
    }

    /** What a request asks for, its signature checked. */
    public static final class Request {
        public final PublicKey publicKey;
        public final List<String> names = new ArrayList<>();

        public Request(byte[] encoded) throws Exception {
            List<byte[]> parts = children(encoded);
            List<byte[]> info = children(parts.get(0));
            publicKey = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(info.get(2)));
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initVerify(publicKey);
            signature.update(parts.get(0));
            byte[] bits = content(parts.get(2));
            if (!signature.verify(Arrays.copyOfRange(bits, 1, bits.length))) throw new IllegalArgumentException("signature");
            List<byte[]> attribute = children(children(info.get(3)).get(0));
            byte[] extension = children(children(attribute.get(1)).get(0)).get(0);
            List<byte[]> fields = children(extension);
            if (!Arrays.equals(fields.get(0), new byte[]{6, 3, 0x55, 0x1d, 0x11})) throw new IllegalArgumentException("SAN");
            for (byte[] name : children(content(fields.get(1)))) {
                if (name[0] != (byte) 0x82) throw new IllegalArgumentException("not a DNS name");
                names.add(new String(content(name), StandardCharsets.US_ASCII));
            }
        }
    }

    public X509Certificate issue(PublicKey key, String host, Instant from, Instant to) throws Exception {
        return issue(key, name(host), from, to, der(TAG_SEQUENCE,
                extension(oid(2, 5, 29, 35), false, der(TAG_SEQUENCE, der(0x80, KEY_ID))),
                extension(oid(2, 5, 29, 17), false, der(TAG_SEQUENCE,
                        der(TAG_SAN_DNS, host.getBytes(StandardCharsets.US_ASCII))))));
    }

    private X509Certificate issue(PublicKey key, byte[] subject, Instant from, Instant to, byte[] extensions)
            throws Exception {
        byte[] toBeSigned = der(TAG_SEQUENCE, der(TAG_VERSION, der(TAG_INTEGER, new byte[]{2})),
                der(TAG_INTEGER, BigInteger.valueOf(serial++).toByteArray()), EcKeys.SIGNATURE_ALGORITHM_ID, NAME,
                der(TAG_SEQUENCE, time(from), time(to)), subject, key.getEncoded(),
                der(TAG_EXTENSIONS, extensions));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(
                der(TAG_SEQUENCE, toBeSigned, EcKeys.SIGNATURE_ALGORITHM_ID,
                        der(TAG_BIT_STRING, new byte[]{0}, EcKeys.sign(keys.getPrivate(), toBeSigned)))));
    }

    public String toPemChain(X509Certificate issued) throws Exception {
        StringBuilder result = new StringBuilder();
        for (X509Certificate c : List.of(issued, certificate)) {
            //with an empty line in between, as Let's Encrypt does it
            if (result.length() > 0) result.append('\n');
            result.append("-----BEGIN CERTIFICATE-----\n")
                    .append(Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(c.getEncoded()))
                    .append("\n-----END CERTIFICATE-----\n");
        }
        return result.toString();
    }

    private static byte[] name(String text) {
        return der(TAG_SEQUENCE, der(TAG_SET, der(TAG_SEQUENCE,
                oid(2, 5, 4, 3), der(TAG_UTF8_STRING, text.getBytes(StandardCharsets.UTF_8)))));
    }

    private static int headerLength(byte[] data, int at) {
        int first = data[at + 1] & 0xff;
        return first < 0x80 ? 2 : 2 + (first & 0x7f);
    }

    private static int contentLength(byte[] data, int at) {
        int first = data[at + 1] & 0xff;
        if (first < 0x80) return first;
        int length = 0;
        for (int i = 0; i < (first & 0x7f); i++) length = length << 8 | data[at + 2 + i] & 0xff;
        return length;
    }

    private static byte[] content(byte[] element) {
        return Arrays.copyOfRange(element, headerLength(element, 0), element.length);
    }

    private static List<byte[]> children(byte[] element) {
        List<byte[]> result = new ArrayList<>();
        int at = headerLength(element, 0);
        while (at < element.length) {
            int end = at + headerLength(element, at) + contentLength(element, at);
            result.add(Arrays.copyOfRange(element, at, end));
            at = end;
        }
        return result;
    }
}
