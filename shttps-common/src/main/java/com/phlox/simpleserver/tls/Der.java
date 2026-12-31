package com.phlox.simpleserver.tls;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Writes the little of DER that certificates and requests for them are made of. */
final class Der {
    static final int TAG_BOOLEAN = 0x01;
    static final int TAG_INTEGER = 0x02;
    static final int TAG_BIT_STRING = 0x03;
    static final int TAG_OCTET_STRING = 0x04;
    static final int TAG_OID = 0x06;
    static final int TAG_UTF8_STRING = 0x0c;
    static final int TAG_UTC_TIME = 0x17;
    static final int TAG_GENERALIZED_TIME = 0x18;
    static final int TAG_SEQUENCE = 0x30;
    static final int TAG_SET = 0x31;
    static final int TAG_SAN_DNS = 0x82;
    static final int TAG_SAN_IP = 0x87;
    static final int TAG_VERSION = 0xa0;
    static final int TAG_EXTENSIONS = 0xa3;
    /** Of a certificate request; the same tag as {@link #TAG_VERSION} in a certificate. */
    static final int TAG_ATTRIBUTES = 0xa0;

    private Der() {}

    static byte[] extension(byte[] id, boolean critical, byte[] value) {
        byte[] wrapped = der(TAG_OCTET_STRING, value);
        return critical ? der(TAG_SEQUENCE, id, der(TAG_BOOLEAN, new byte[]{(byte) 0xff}), wrapped)
                : der(TAG_SEQUENCE, id, wrapped);
    }

    /** RFC 5280: a two digit year until 2049, a four digit one from then on. */
    static byte[] time(Instant instant) {
        ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
        boolean shortYear = utc.getYear() >= 1950 && utc.getYear() < 2050;
        String text = DateTimeFormatter.ofPattern(shortYear ? "yyMMddHHmmss'Z'" : "yyyyMMddHHmmss'Z'", Locale.ROOT)
                .format(utc);
        return der(shortYear ? TAG_UTC_TIME : TAG_GENERALIZED_TIME, text.getBytes(StandardCharsets.US_ASCII));
    }

    static byte[] oid(int first, int second, int... rest) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(first * 40 + second);
        for (int arc : rest) {
            int shift = 28;
            while (shift > 0 && (arc >> shift) == 0) shift -= 7;
            for (; shift > 0; shift -= 7) body.write(0x80 | ((arc >> shift) & 0x7f));
            body.write(arc & 0x7f);
        }
        return der(TAG_OID, body.toByteArray());
    }

    /** One DER element: the tag, the length of all the parts together, the parts. */
    static byte[] der(int tag, byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) length += part.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(length + 6);
        out.write(tag);
        if (length < 0x80) {
            out.write(length);
        } else {
            int lengthBytes = 1;
            while (length >> (8 * lengthBytes) != 0) lengthBytes++;
            out.write(0x80 | lengthBytes);
            for (int i = lengthBytes - 1; i >= 0; i--) out.write(length >> (8 * i));
        }
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }
}
