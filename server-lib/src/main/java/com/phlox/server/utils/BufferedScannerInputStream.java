package com.phlox.server.utils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * A {@link ScannerInputStream} that reads ahead, so that it can look for a delimiter in whole
 * blocks and write what precedes it in blocks too - byte by byte, a multipart upload runs at a
 * small fraction of the speed of a raw one.
 * <p>
 * Only for a stream that ends where the data to be scanned ends, such as a
 * {@link com.phlox.server.request.BodyInputStream}: over the connection itself it would swallow
 * what follows, the body or the next request. The deadline of the superclass, which is about
 * request heads, is not supported.
 */
public class BufferedScannerInputStream extends ScannerInputStream {
    private byte[] buffer;
    private int position = 0;
    private int limit = 0;

    public BufferedScannerInputStream(InputStream base, int bufferSize) {
        super(base);
        this.buffer = new byte[Math.max(bufferSize, 1)];
    }

    @Override
    public int read() throws IOException {
        if (position == limit && !fill()) {
            return -1;
        }
        return buffer[position++] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        if (position == limit) {
            return base.read(b, off, len);
        }
        int count = Math.min(len, limit - position);
        System.arraycopy(buffer, position, b, off, count);
        position += count;
        return count;
    }

    @Override
    public int available() throws IOException {
        return (limit - position) + base.available();
    }

    @Override
    void writeBack(byte[] buf, int offset, int len) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void startDeadlineOnNextByte(long timeoutMillis) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean readUntilDelimiter(byte[] delimiter, OutputStream output, long maxLength) throws IOException {
        if (buffer.length < delimiter.length * 2) {
            //the client chooses how long a boundary is: the start of one that is held back must
            //never fill the buffer, or there would be no room to read the rest of it into
            byte[] larger = new byte[delimiter.length * 2];
            System.arraycopy(buffer, position, larger, 0, limit - position);
            limit -= position;
            position = 0;
            buffer = larger;
        }
        long copied = 0;
        while (true) {
            int candidate = indexOfDelimiterOrItsStart(delimiter);
            int count = candidate - position;
            if (count > maxLength - copied) {
                throw new LimitExceededException("No delimiter within " + maxLength + " bytes");
            }
            if (count > 0) {
                output.write(buffer, position, count);
                copied += count;
                position = candidate;
            }
            if (limit - position >= delimiter.length) {
                position += delimiter.length;
                return true;
            }
            //what is left may be the start of the delimiter, the next block tells
            if (!fill()) {
                position = limit;
                return false;
            }
        }
    }

    /**
     * @return where the delimiter starts, or else where the buffered data ends with the start of
     * one, or else {@link #limit}
     */
    private int indexOfDelimiterOrItsStart(byte[] delimiter) {
        final byte[] data = buffer;
        final int end = limit;
        final byte first = delimiter[0];
        for (int i = position; i < end; i++) {
            if (data[i] != first) {
                continue;
            }
            int toCompare = Math.min(delimiter.length, end - i);
            int matched = 1;
            while (matched < toCompare && data[i + matched] == delimiter[matched]) {
                matched++;
            }
            if (matched == toCompare) {
                return i;
            }
        }
        return end;
    }

    /**
     * Adds what one read returns to the unread bytes, without waiting for the buffer to be full:
     * a slow client's data is passed on as it arrives.
     */
    private boolean fill() throws IOException {
        if (position > 0) {
            System.arraycopy(buffer, position, buffer, 0, limit - position);
            limit -= position;
            position = 0;
        }
        int count = base.read(buffer, limit, buffer.length - limit);
        if (count == -1) {
            return false;
        }
        limit += count;
        return true;
    }
}
