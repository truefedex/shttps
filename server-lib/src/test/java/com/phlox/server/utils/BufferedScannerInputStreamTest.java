package com.phlox.server.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

public class BufferedScannerInputStreamTest {

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static ScannerInputStream of(String data, int bufferSize, int maxChunk) {
        return new BufferedScannerInputStream(new ShortReads(bytes(data), maxChunk, null), bufferSize);
    }

    /** Everything there is, section by section, with where each ended. */
    private static String sections(ScannerInputStream input, byte[] delimiter) throws IOException {
        StringBuilder result = new StringBuilder();
        while (true) {
            ByteArrayOutputStream section = new ByteArrayOutputStream();
            boolean found = input.readUntilDelimiter(delimiter, section);
            result.append('[').append(section.toString("ISO-8859-1")).append(found ? "]" : "!");
            if (!found) {
                return result.toString();
            }
            //a line and a single byte in between, as after a boundary
            result.append('{').append(input.nextLine("ASCII")).append('}').append(input.read());
        }
    }

    @Test
    public void agreesWithTheUnbufferedScannerWhateverTheBlocks() throws Exception {
        Random random = new Random(20261227);
        String[] delimiters = {"\r\n", "\r\n--B", "\r\n--BB-B", "\r\r\n", "--", "\r\n--\r\n--B"};
        String alphabet = "\r\n-B\u00ff";
        for (int round = 0; round < 30_000; round++) {
            byte[] delimiter = bytes(delimiters[random.nextInt(delimiters.length)]);
            StringBuilder data = new StringBuilder();
            int pieces = random.nextInt(30);
            for (int i = 0; i < pieces; i++) {
                if (random.nextInt(6) == 0) {
                    data.append(new String(delimiter, StandardCharsets.ISO_8859_1));
                } else {
                    data.append(alphabet.charAt(random.nextInt(alphabet.length())));
                }
            }
            byte[] all = bytes(data.toString());
            String expected = sections(new ScannerInputStream(new ByteArrayInputStream(all)), delimiter);
            int bufferSize = 1 + random.nextInt(24);
            int maxChunk = 1 + random.nextInt(9);
            String actual = sections(new BufferedScannerInputStream(new ShortReads(all, maxChunk, random), bufferSize), delimiter);
            assertEquals(expected, actual, "data " + Arrays.toString(all) + ", delimiter " + Arrays.toString(delimiter)
                    + ", buffer " + bufferSize + ", chunks of up to " + maxChunk);
        }
    }

    @Test
    public void delimiterStartingInsideAFalseStart() throws Exception {
        for (int chunk = 1; chunk <= 12; chunk++) {
            assertEquals("[\r][\r\n--]!", sectionsOnly("\r\r\n--B\r\n--\r\n--B", "\r\n--B", chunk));
        }
    }

    private static String sectionsOnly(String data, String delimiter, int chunk) throws IOException {
        ScannerInputStream input = of(data, 4, chunk);
        StringBuilder result = new StringBuilder();
        boolean found;
        do {
            ByteArrayOutputStream section = new ByteArrayOutputStream();
            found = input.readUntilDelimiter(bytes(delimiter), section);
            result.append(found ? "[" + section.toString("ISO-8859-1") + "]" : section + "!");
        } while (found);
        return result.toString();
    }

    @Test
    public void delimiterLongerThanTheBuffer() throws Exception {
        String delimiter = "\r\n--" + "x".repeat(500);
        for (int chunk : new int[]{1, 7, 1000}) {
            ScannerInputStream input = of("data" + delimiter + "rest", 8, chunk);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertTrue(input.readUntilDelimiter(bytes(delimiter), out));
            assertEquals("data", out.toString("ISO-8859-1"));
            assertEquals('r', input.read());
        }
    }

    @Test
    public void lengthLimitIsExact() throws Exception {
        assertEquals("12345", of("12345\r\n", 3, 2).nextLine("ASCII", 5));
        assertThrows(ScannerInputStream.LimitExceededException.class, () -> of("123456\r\n", 3, 2).nextLine("ASCII", 5));
        assertThrows(ScannerInputStream.LimitExceededException.class, () -> of("123456\r\n", 100, 100).nextLine("ASCII", 5));
        assertThrows(ScannerInputStream.LimitExceededException.class, () -> of("x".repeat(100_000), 64, 64).nextLine("ASCII", 8192));
    }

    @Test
    public void otherReadsContinueWhereTheDelimiterEnded() throws Exception {
        ScannerInputStream input = of("a\r\nbcdefgh", 6, 100);
        assertEquals("a", input.nextLine());
        assertEquals(7, input.available());
        assertEquals('b', input.read());
        byte[] rest = new byte[20];
        int count = 0;
        for (int n; (n = input.read(rest, count, rest.length - count)) != -1; ) {
            count += n;
        }
        assertArrayEquals(bytes("cdefgh"), Arrays.copyOf(rest, count));
        assertEquals(-1, input.read());
    }

    @Test
    public void passesOnWhatHasArrivedWithoutWaitingForAFullBuffer() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream base = new InputStream() {
            private int reads = 0;

            @Override public int read() {
                throw new AssertionError("read byte by byte");
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (reads++ == 0) {
                    b[off] = 'a';
                    b[off + 1] = '\r';
                    return 2;
                }
                //by the second read only what may start the delimiter is still held back
                assertEquals("a", out.toString("ISO-8859-1"));
                return -1;
            }
        };
        assertFalse(new BufferedScannerInputStream(base, 1024).readUntilDelimiter(bytes("\r\n--B"), out));
    }

    /** Returns up to {@code maxChunk} bytes per read, a random number of them if there is a random. */
    private static class ShortReads extends InputStream {
        private final ByteArrayInputStream data;
        private final int maxChunk;
        private final Random random;

        ShortReads(byte[] data, int maxChunk, Random random) {
            this.data = new ByteArrayInputStream(data);
            this.maxChunk = maxChunk;
            this.random = random;
        }

        @Override public int read() {
            return data.read();
        }

        @Override public int read(byte[] b, int off, int len) {
            assertTrue(len > 0, "a read of nothing never ends");
            int chunk = random == null ? maxChunk : 1 + random.nextInt(maxChunk);
            return data.read(b, off, Math.min(len, chunk));
        }

        @Override public int available() {
            return data.available();
        }
    }
}
