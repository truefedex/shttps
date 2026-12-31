package com.phlox.server.responses;

import com.phlox.server.utils.Utils;

import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;

/**
 * A response whose body is still being produced while it is sent, so nobody knows its length:
 * database rows, the output of a script, an archive. The server makes one out of what the handler
 * returned; handlers just return a {@link Response} without a Content-Length.
 */
public final class StreamedResponse extends Response {
    /**
     * How much is read before the head is written. The connection buffers its output by the same
     * amount, so waiting for it holds back nothing that would have been on its way already.
     */
    static final int LOOKAHEAD = 8192;

    private boolean chunked = false;
    private boolean gzipped = false;

    private StreamedResponse(Response response, InputStream stream) {
        super(response.code, response.phrase, stream);
        headers = response.headers;
        customData = response.customData;
    }

    /**
     * Whether the server has to find out where the body of {@code response} ends: the handler gave
     * no length, and did not frame the body itself either.
     */
    public static boolean isNeededFor(@NotNull Response response) {
        return response.getStream() != null &&
                !response.headers.containsKey(HEADER_CONTENT_LENGTH) &&
                !response.headers.containsKey(HEADER_TRANSFER_ENCODING);
    }

    /**
     * Reads the beginning of the body. One that turns out to be short is complete at that point and
     * becomes an ordinary response with a Content-Length, which is what most of them are.
     *
     * @throws IOException if the body could not be produced; nothing has been sent by then, and
     * the stream is closed
     */
    public static @NotNull Response of(@NotNull Response response) throws IOException {
        InputStream stream = response.getStream();
        if (stream instanceof ByteArrayInputStream) {
            response.setContentLength(((ByteArrayInputStream) stream).available());
            return response;
        }
        byte[] beginning = new byte[LOOKAHEAD];
        int count = 0;
        boolean complete = false;
        boolean failed = true;
        try {
            while (count < LOOKAHEAD && !complete) {
                int read = stream.read(beginning, count, LOOKAHEAD - count);
                if (read == -1) {
                    complete = true;
                } else {
                    count += read;
                }
            }
            failed = false;
        } finally {
            if (complete || failed) {
                stream.close();
            }
        }
        InputStream start = new ByteArrayInputStream(beginning, 0, count);
        if (!complete) {
            return new StreamedResponse(response, new SequenceInputStream(start, stream));
        }
        Response whole = new Response(response.code, response.phrase, start);
        whole.headers = response.headers;
        whole.customData = response.customData;
        whole.setContentLength(count);
        return whole;
    }

    /** Has the body sent in chunks. Without it only the end of the connection ends the body. */
    public void sendChunked() {
        chunked = true;
        headers.put(HEADER_TRANSFER_ENCODING, "chunked");
    }

    /** {@code response} with its body gzipped on its way out, whatever length was announced. */
    static StreamedResponse gzipped(Response response) {
        StreamedResponse streamed = new StreamedResponse(response, response.getStream());
        streamed.sendGzipped();
        return streamed;
    }

    /** Has the body gzipped on its way out; the headers are the caller's business. */
    void sendGzipped() {
        gzipped = true;
    }

    /**
     * {@inheritDoc}
     * <p>
     * A body that fails half way ends in an exception and without its last chunk. The connection
     * has to be closed then, and the client can tell that it did not get everything.
     */
    @Override
    public void writeOut(OutputStream output) throws IOException {
        String header = makeResponseHeader();
        output.write(header.getBytes(StandardCharsets.UTF_8));
        try (InputStream body = getStream()) {
            ChunkedOutputStream chunks = chunked ? new ChunkedOutputStream(output) : null;
            OutputStream destination = chunked ? chunks : output;
            if (gzipped) {
                GzipEncoding.compress(body, destination, Deflater.BEST_SPEED);
            } else {
                Utils.copyStream(body, destination);
            }
            if (chunks != null) {
                chunks.finish();
            }
        }
    }
}
