package com.phlox.simpleserver.tls;

import java.math.BigInteger;
import java.util.Arrays;

/** Walks through DER, the counterpart of {@link Der}. */
final class DerReader {
    private final byte[] data;
    private final int start;
    private final int contentStart;
    private final int end;
    /** Where the next child begins. */
    private int position;

    private DerReader(byte[] data, int start, int limit) {
        if (limit - start < 2) throw new IllegalArgumentException("Truncated");
        int at = start + 1;
        int length = data[at++] & 0xff;
        if (length > 0x7f) {
            int count = length & 0x7f;
            //zero is the indefinite length, which DER does not have
            if (count == 0 || count > 3 || limit - at < count) throw new IllegalArgumentException("Length");
            length = 0;
            while (count-- > 0) length = length << 8 | data[at++] & 0xff;
        }
        if (length > limit - at) throw new IllegalArgumentException("Truncated");
        this.data = data;
        this.start = start;
        this.contentStart = at;
        this.position = at;
        this.end = at + length;
    }

    /**
     * @return the one element the data consists of
     * @throws IllegalArgumentException if it is anything else, as all the other methods do
     */
    static DerReader of(byte[] data) {
        DerReader result = new DerReader(data, 0, data.length);
        if (result.end != data.length) throw new IllegalArgumentException("Something follows");
        return result;
    }

    int tag() {
        return data[start] & 0xff;
    }

    boolean hasNext() {
        return position < end;
    }

    DerReader next() {
        DerReader child = new DerReader(data, position, end);
        position = child.end;
        return child;
    }

    DerReader next(int tag) {
        DerReader child = next();
        if (child.tag() != tag) throw new IllegalArgumentException("Tag " + child.tag() + " instead of " + tag);
        return child;
    }

    byte[] content() {
        return Arrays.copyOfRange(data, contentStart, end);
    }

    /** With tag and length. */
    byte[] encoded() {
        return Arrays.copyOfRange(data, start, end);
    }

    boolean is(byte[] encoded) {
        return Arrays.equals(encoded(), encoded);
    }

    int intValue() {
        BigInteger value = new BigInteger(content());
        if (value.bitLength() > 31) throw new IllegalArgumentException("Too large");
        return value.intValue();
    }

    /** An object identifier the way the platform takes it for the name of an algorithm. */
    String oidText() {
        StringBuilder result = new StringBuilder();
        long arc = 0;
        for (byte b : content()) {
            arc = arc << 7 | b & 0x7f;
            if (b < 0) continue;
            if (result.length() == 0) {
                long first = Math.min(arc / 40, 2);
                result.append(first).append('.').append(arc - first * 40);
            } else {
                result.append('.').append(arc);
            }
            arc = 0;
        }
        return result.toString();
    }
}
