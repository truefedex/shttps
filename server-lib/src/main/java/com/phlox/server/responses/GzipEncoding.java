package com.phlox.server.responses;

import com.phlox.server.request.Request;
import com.phlox.server.utils.MultiMap;
import com.phlox.server.utils.Utils;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/**
 * The gzip content coding of responses.
 * <p>
 * The server runs {@link #apply} over every response. A body that is in memory as a whole is
 * compressed before the head is written and keeps a Content-Length; a {@link StreamedResponse}
 * (database rows, CGI output) is compressed on its way out. A stream whose length the handler has
 * announced goes out as it is, unless {@link Response#gzipWhileSending} says otherwise, as it does
 * for files. A handler that wants a response left alone says so the standard way, with
 * {@code Cache-Control: no-transform}.
 * <p>
 * A file has two representations then, and a client that resumes a download must not glue them
 * together. The gzipped one therefore offers no byte ranges and has a weak ETag, which If-Range
 * never matches; a range is always one of the plain file.
 */
public final class GzipEncoding {
    /** The name of the coding, as it appears in Accept-Encoding and Content-Encoding. */
    public static final String GZIP = "gzip";
    /** A body smaller than this fits into a packet or so either way, and a tiny one even grows. */
    public static final int MIN_SIZE = 1024;

    private static final String IDENTITY = "identity";

    private GzipEncoding() {}

    /**
     * Compresses the body of {@code response}, or arranges for that, if it is one of those named
     * above, worth compressing, and the client takes gzip.
     *
     * @return the response to send: a new one sharing the headers of {@code response}, or
     * {@code response} itself with its body untouched
     */
    public static @NotNull Response apply(@NotNull Response response, @NotNull Request request) {
        if (response.gzipWhileSending) {
            return applyToFile(response, request);
        }
        if (!mayBeEncoded(response)) {
            return response;
        }
        if (response instanceof StreamedResponse) {
            addVary(response.headers);
            if (isAcceptedBy(request)) {
                ((StreamedResponse) response).sendGzipped();
                describeAsGzipped(response.headers);
            }
            return response;
        }
        InputStream stream = response.getStream();
        if (!(stream instanceof ByteArrayInputStream)) {
            return response;
        }
        int size = ((ByteArrayInputStream) stream).available();
        if (size < MIN_SIZE) {
            return response;
        }
        //the uncompressed variant needs it as well: a cache must not give it to everybody
        addVary(response.headers);
        if (!isAcceptedBy(request)) {
            return response;
        }

        byte[] compressed;
        stream.mark(size);
        try {
            //the fastest level: this is done anew for every request, often by a phone, and the
            //higher ones take several times longer to save another tenth
            compressed = compress(stream, Deflater.BEST_SPEED);
        } catch (IOException e) {
            throw new UncheckedIOException(e);//memory to memory, there is nothing to fail
        }
        if (compressed.length >= size) {
            try {
                stream.reset();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return response;
        }

        Response encoded = new Response(response.code, response.phrase, new ByteArrayInputStream(compressed));
        encoded.headers = response.headers;
        encoded.customData = response.customData;
        encoded.setContentLength(compressed.length);
        describeAsGzipped(encoded.headers);
        return encoded;
    }

    /** Also for the responses to a file request that carry no body, or a part of one. */
    private static Response applyToFile(Response response, Request request) {
        MultiMap<String, String> headers = response.headers;
        if (headers.containsKey(Response.HEADER_CONTENT_ENCODING) || isTransformForbidden(headers)) {
            return response;
        }
        addVary(headers);
        if (!isAcceptedBy(request) || request.headers.containsKey(Request.HEADER_RANGE) ||
                //there a body without a length can break off unnoticed
                !Request.PROTOCOL_HTTP_1_1.equals(request.protocol)) {
            return response;
        }
        if (response.code == 304) {
            //what the client has is the gzipped file; a strong ETag would let it ask for ranges
            weakenETag(headers);
            return response;
        }
        //the type is asked for again because a header rule may have changed it
        if (response.code != 200 || !isCompressible(response.getContentType())) {
            return response;
        }
        headers.removeAll(Response.HEADER_CONTENT_LENGTH);
        headers.removeAll(Response.HEADER_ACCEPT_RANGES);
        describeAsGzipped(headers);
        //a HEAD request gets the same head, and there is no stream to wrap
        return response.getStream() == null ? response : StreamedResponse.gzipped(response);
    }

    private static void describeAsGzipped(MultiMap<String, String> headers) {
        headers.put(Response.HEADER_CONTENT_ENCODING, GZIP);
        weakenETag(headers);
    }

    private static void weakenETag(MultiMap<String, String> headers) {
        String etag = headers.get(Response.HEADER_ETAG);
        if (etag != null && !etag.startsWith("W/")) {
            //a strong validator promises identical bytes, which these no longer are
            headers.put(Response.HEADER_ETAG, "W/" + etag);
        }
    }

    private static boolean mayBeEncoded(Response response) {
        MultiMap<String, String> headers = response.headers;
        if (!isCompressible(response.getContentType()) || headers.containsKey(Response.HEADER_CONTENT_ENCODING)) {
            return false;
        }
        //byte ranges count bytes of the uncompressed content: a client that resumes a compressed
        //body would glue the two together
        if (response.code == 206 || headers.containsKey(Response.HEADER_CONTENT_RANGE) ||
                headers.containsKey(Response.HEADER_ACCEPT_RANGES)) {
            return false;
        }
        return !isTransformForbidden(headers);
    }

    private static boolean isTransformForbidden(MultiMap<String, String> headers) {
        for (String value : headers.getAll(Response.HEADER_CACHE_CONTROL)) {
            if (value != null && value.toLowerCase(Locale.ROOT).contains("no-transform")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the client takes gzip and does not prefer the content unencoded. One that sends no
     * Accept-Encoding at all is given what it has always been given.
     */
    public static boolean isAcceptedBy(@NotNull Request request) {
        float gzip = -1;
        float any = -1;
        float identity = -1;
        for (String header : request.headers.getAll(Request.HEADER_ACCEPT_ENCODING)) {
            for (String item : header.split(",")) {
                String[] parts = item.split(";");
                String coding = parts.length == 0 ? "" : parts[0].trim();
                if (coding.equalsIgnoreCase(GZIP) || coding.equalsIgnoreCase("x-gzip")) {
                    gzip = Math.max(gzip, weight(parts));
                } else if (coding.equals("*")) {
                    any = weight(parts);
                } else if (coding.equalsIgnoreCase(IDENTITY)) {
                    identity = weight(parts);
                }
            }
        }
        float weight = gzip >= 0 ? gzip : any;
        return weight > 0 && weight >= identity;
    }

    /** The {@code q} parameter of an Accept-Encoding item: 1 without one, 0 if it makes no sense. */
    private static float weight(String[] parts) {
        for (int i = 1; i < parts.length; i++) {
            String parameter = parts[i].trim();
            if (parameter.regionMatches(true, 0, "q=", 0, 2)) {
                try {
                    float weight = Float.parseFloat(parameter.substring(2).trim());
                    return weight >= 0 && weight <= 1 ? weight : 0;
                } catch (NumberFormatException e) {
                    return 0;
                }
            }
        }
        return 1;
    }

    /**
     * Whether content of this type shrinks when compressed: text in the wide sense. Images, video,
     * archives and anything unknown are compressed already or not worth the guess.
     *
     * @param contentType a Content-Type value, parameters and all
     */
    public static boolean isCompressible(@Nullable String contentType) {
        if (contentType == null) {
            return false;
        }
        int parameters = contentType.indexOf(';');
        String type = (parameters >= 0 ? contentType.substring(0, parameters) : contentType)
                .trim().toLowerCase(Locale.ROOT);
        if (type.equals("text/event-stream")) {
            return false;//events are worth something when they happen, not when a block is full
        }
        if (type.equals("text/texmacs")) {
            return false;//what MimeTypeMap makes of .ts, which is nearly always MPEG video
        }
        return type.startsWith("text/") ||
                type.equals("application/json") ||
                type.equals("application/javascript") ||
                type.equals("application/x-javascript") ||
                type.equals("application/xml") ||
                type.endsWith("+json") ||
                type.endsWith("+xml");//image/svg+xml included
    }

    /** Tells caches that the response depends on Accept-Encoding, unless it says so already. */
    public static void addVary(@NotNull MultiMap<String, String> headers) {
        List<String> values = headers.getAll(Response.HEADER_VARY);
        for (String value : values) {
            for (String name : value.split(",")) {
                name = name.trim();
                if (name.equals("*") || name.equalsIgnoreCase(Request.HEADER_ACCEPT_ENCODING)) {
                    return;
                }
            }
        }
        headers.add(Response.HEADER_VARY, "Accept-Encoding");
    }

    /**
     * @param level one of the {@link Deflater} levels
     * @return everything left in {@code input}, gzipped; the stream is not closed
     */
    public static byte @NotNull [] compress(@NotNull InputStream input, int level) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream(8192);
        compress(input, result, level);
        return result.toByteArray();
    }

    /**
     * Gzips everything left in {@code input} into {@code output}, closing neither. If it fails
     * half way, what has been written is visibly incomplete.
     */
    static void compress(InputStream input, OutputStream output, int level) throws IOException {
        LeveledGzipOutputStream gzip = new LeveledGzipOutputStream(output, level);
        try {
            Utils.copyStream(input, gzip);
            gzip.finish();
        } finally {
            gzip.release();
        }
    }

    /** {@link GZIPOutputStream} has no other way to choose the level. */
    private static final class LeveledGzipOutputStream extends GZIPOutputStream {
        LeveledGzipOutputStream(OutputStream output, int level) throws IOException {
            super(output, 8192);
            def.setLevel(level);
        }

        /** Frees the native memory. close() would do it too, but also end the data properly. */
        void release() {
            def.end();
        }
    }
}
