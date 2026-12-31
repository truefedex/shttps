package com.phlox.server.responses;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Writes a body in the {@code chunked} transfer coding (RFC 9112 7.1).
 * <p>
 * The body is only complete once {@link #finish()} has been called. Closing does nothing on
 * purpose: a body that broke off must not end like one that did not, as the missing last chunk is
 * all that tells the client so.
 */
final class ChunkedOutputStream extends OutputStream {
    private static final byte[] LINE_BREAK = {'\r', '\n'};
    private static final byte[] LAST_CHUNK = "0\r\n\r\n".getBytes(StandardCharsets.US_ASCII);

    private final OutputStream output;
    //data often comes a few bytes at a time, and each chunk has a cost of its own
    private final byte[] buffer = new byte[8192];
    private int count = 0;

    ChunkedOutputStream(OutputStream output) {
        this.output = output;
    }

    @Override
    public void write(int b) throws IOException {
        if (count == buffer.length) {
            writeChunk();
        }
        buffer[count++] = (byte) b;
    }

    @Override
    public void write(byte @NotNull [] data, int offset, int length) throws IOException {
        while (length > 0) {
            if (count == buffer.length) {
                writeChunk();
            }
            int part = Math.min(length, buffer.length - count);
            System.arraycopy(data, offset, buffer, count, part);
            count += part;
            offset += part;
            length -= part;
        }
    }

    @Override
    public void flush() throws IOException {
        writeChunk();
        output.flush();
    }

    /** Writes what is left and the chunk that ends the body. */
    void finish() throws IOException {
        writeChunk();
        output.write(LAST_CHUNK);
    }

    private void writeChunk() throws IOException {
        if (count == 0) {
            return;//an empty chunk would be the last one
        }
        output.write(Integer.toHexString(count).getBytes(StandardCharsets.US_ASCII));
        output.write(LINE_BREAK);
        output.write(buffer, 0, count);
        output.write(LINE_BREAK);
        count = 0;
    }
}
