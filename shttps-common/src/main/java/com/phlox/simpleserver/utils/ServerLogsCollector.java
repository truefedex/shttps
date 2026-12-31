package com.phlox.simpleserver.utils;

import com.phlox.server.handlers.router.Router;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestBody;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.StandardResponses;
import com.phlox.server.utils.MultiMap;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The log of handled requests, newest first, in memory only. Three things bound it: the number of
 * entries and the size of a body, which the user sets, and the memory all of it takes, which is
 * a fixed share of what the application may use - the largest values the settings allow would
 * otherwise add up to gigabytes. Whichever is reached first makes the oldest entries go.
 */
public class ServerLogsCollector implements Router.Listener {
    static final int DEFAULT_MAX_BODY_SIZE = 16 * 1024;
    private static final int MEMORY_SHARE = 8;
    /** Key in {@link RequestContext#data}: the entry this request already has. */
    private static final String LOGGED_ENTRY = "logged_entry";
    private static final int MAX_DISPLAYED_BODY_LENGTH = 16 * 1024;

    private final long maxMemory;
    private volatile int maxEntries;
    //request/response bodies are kept in the log only when textual and not larger than this
    private volatile int maxBodySize;
    //what logs holds; counted because the deque walks all of itself for its size().
    //Guarded by this, like every change of logs
    private int entryCount = 0;
    private long memoryUsed = 0;
    /** To be read only; {@link #snapshot()} is the way to a list of it. */
    public final ConcurrentLinkedDeque<LogEntry> logs = new ConcurrentLinkedDeque<>();
    public volatile Listener listener;

    public interface Listener {
        /** @param replaced the entry this one is instead of, null unless the request was logged before */
        void onLogEntry(LogEntry entry, LogEntry replaced);
    }

    /**
     * Snapshot of a handled request/response pair. Must not hold references to the live
     * {@link Request}/{@link Response} objects: the log outlives them by far and would
     * otherwise pin their buffered payloads, body/socket streams and response data.
     */
    public static class LogEntry {
        private static final AtomicLong lastId = new AtomicLong();

        /** Unique, and higher for later entries, give or take those handled at the same moment. */
        public final long id = lastId.incrementAndGet();
        public final long startTimeMillis;
        public final long endTimeMillis;
        public final long connectionId;
        public final String hostAddress;
        public final String method;
        public final String path;
        public final String rawPathAndQuery;
        public final MultiMap<String, String> requestHeaders;
        //snapshot of the request body, only present for small textual bodies
        public final String requestBodyText;
        //when the request had a body that was not kept, a short reason shown in its place
        public final String requestBodyNote;
        public final int responseCode;
        public final String responsePhrase;
        public final MultiMap<String, String> responseHeaders;
        //snapshot of the response body, only present for small textual in-memory responses
        public final String responseBodyText;
        //when the response had a body that was not kept, a short reason shown in its place
        public final String responseBodyNote;
        /** About how many bytes of memory this entry takes. */
        final long memorySize;

        public LogEntry(long endTimeMillis, Request request, String path, String requestBodyText,
                        String requestBodyNote, Response response, String responseBodyText,
                        String responseBodyNote) {
            this.startTimeMillis = request.time;
            this.endTimeMillis = endTimeMillis;
            this.connectionId = request.connectionId;
            this.hostAddress = request.hostAddress;
            this.method = request.method;
            this.path = path;
            this.rawPathAndQuery = request.rawPathAndQuery;
            this.requestHeaders = request.headers;
            this.requestBodyText = requestBodyText;
            this.requestBodyNote = requestBodyNote;
            this.responseCode = response.code;
            this.responsePhrase = response.phrase;
            this.responseHeaders = response.headers;
            this.responseBodyText = responseBodyText;
            this.responseBodyNote = responseBodyNote;
            this.memorySize = 512 + sizeOf(path) + sizeOf(rawPathAndQuery) +
                    sizeOf(requestHeaders) + sizeOf(responseHeaders) +
                    sizeOf(requestBodyText) + sizeOf(responseBodyText);
        }

        private static long sizeOf(MultiMap<String, String> headers) {
            if (headers == null) return 0;
            long size = 0;
            for (String name : headers.keys()) {
                size += 100 + sizeOf(name);
                for (String value : headers.getAll(name)) {
                    size += sizeOf(value);
                }
            }
            return size;
        }

        /** ASCII takes a byte per character, and a single other one makes it two for all of them. */
        private static long sizeOf(String text) {
            if (text == null) return 0;
            int length = text.length();
            for (int i = 0; i < length; i++) {
                if (text.charAt(i) > 0x7f) return 48 + 2L * length;
            }
            return 48 + length;
        }
    }

    public ServerLogsCollector(int maxEntries) {
        this(maxEntries, DEFAULT_MAX_BODY_SIZE, Runtime.getRuntime().maxMemory() / MEMORY_SHARE);
    }

    ServerLogsCollector(int maxEntries, int maxBodySize, long maxMemory) {
        this.maxEntries = maxEntries;
        this.maxBodySize = maxBodySize;
        this.maxMemory = maxMemory;
    }

    /**
     * @param maxEntries  0 switches the log off and empties it
     * @param maxBodySize in bytes, 0 for no bodies; entries already there keep theirs
     */
    public synchronized void setLimits(int maxEntries, int maxBodySize) {
        this.maxEntries = maxEntries;
        this.maxBodySize = maxBodySize;
        removeOldest();
    }

    /** The entries there are now, newest first. */
    public List<LogEntry> snapshot() {
        return new ArrayList<>(logs);
    }

    @Override
    public void onRequestResolved(RequestContext context, Request request, Response response) {
        log(context, request, response, null);
    }

    /**
     * To be told the response a request is really answered with. The router reports what a handler
     * returned, which is nothing if it threw, and not what the client gets if the body then could
     * not be produced: the server answers both with an error of its own. Such a request is logged
     * here, in place of the entry it may have.
     */
    public void onResponseReady(RequestContext context, Request request, Response response) {
        LogEntry logged = (LogEntry) context.data.get(LOGGED_ENTRY);
        if (logged == null || logged.responseCode != response.code) {
            log(context, request, response, logged);
        }
    }

    private void log(RequestContext context, Request request, Response response, LogEntry replaced) {
        if (maxEntries == 0) {
            return;
        }
        int maxBodySize = this.maxBodySize;
        if (response == null) {
            response = StandardResponses.NOT_FOUND();
        }
        String path = request.path;
        if (context.data.containsKey(Router.ORIGINAL_PATH)) {
            path = (String) context.data.get(Router.ORIGINAL_PATH);
        }
        String requestBodyText = takeRequestBodySnapshot(request, maxBodySize);
        String requestBodyNote = requestBodyText == null ? describeSkippedRequestBody(request, maxBodySize) : null;
        String responseBodyText = takeResponseBodySnapshot(response, maxBodySize);
        String responseBodyNote = responseBodyText == null ? describeSkippedResponseBody(response, maxBodySize) : null;
        LogEntry logEntry = new LogEntry(System.currentTimeMillis(), request, path,
                requestBodyText, requestBodyNote, response, responseBodyText, responseBodyNote);

        context.data.put(LOGGED_ENTRY, logEntry);

        synchronized (this) {
            if (replaced != null && logs.remove(replaced)) {
                entryCount--;
                memoryUsed -= replaced.memorySize;
            }
            logs.addFirst(logEntry);
            entryCount++;
            memoryUsed += logEntry.memorySize;
            removeOldest();
        }
        Listener listener = this.listener;
        if (listener != null) {
            listener.onLogEntry(logEntry, replaced);
        }
    }

    /** Down to the limits; the newest entry stays however large it is, unless the log is off. */
    private void removeOldest() {
        while (entryCount > maxEntries || (memoryUsed > maxMemory && entryCount > 1)) {
            LogEntry oldest = logs.pollLast();
            entryCount--;
            memoryUsed -= oldest.memorySize;
        }
    }

    public synchronized void clear() {
        logs.clear();
        entryCount = 0;
        memoryUsed = 0;
    }

    /**
     * A body as a screen can show it. Laying out a quarter of a megabyte as one text, which is what
     * the settings let a body have, stops the interface for seconds. An export has all of it.
     */
    public static String shortenForDisplay(String body) {
        if (body == null || body.length() <= MAX_DISPLAYED_BODY_LENGTH) {
            return body;
        }
        int end = MAX_DISPLAYED_BODY_LENGTH;
        if (Character.isHighSurrogate(body.charAt(end - 1))) end--;
        return body.substring(0, end) + "\n[" + (body.length() - end) + " more characters, export the log to see them]";
    }

    static String takeRequestBodySnapshot(Request request, int maxBodySize) {
        RequestBody body = request.body;
        if (body == null || !isTextualContentType(request.contentType) || body.size() > maxBodySize) {
            return null;
        }
        Charset charset = StandardCharsets.UTF_8;
        if (request.charset != null) {
            try {
                charset = Charset.forName(request.charset);
            } catch (Exception ignored) {}
        }
        return new String(body.asBytes(), charset);
    }

    static String describeSkippedRequestBody(Request request, int maxBodySize) {
        RequestBody body = request.body;
        long size = body != null ? body.size() : request.contentLength;
        if (size <= 0) {
            return null;
        }
        String reason;
        if (body == null) {
            //streamed to storage (file upload, WebDAV PUT), parsed as form data or never read
            reason = "not captured";
        } else if (!isTextualContentType(request.contentType)) {
            reason = "binary or non-text content";
        } else {
            reason = tooLargeFor(maxBodySize);
        }
        return skippedNote(reason, request.contentType, size);
    }

    /**
     * The response body can only be captured before it is written out when it is fully
     * in memory, i.e. backed by a {@link ByteArrayInputStream}: reading it never blocks
     * and mark/reset restores it for the client untouched. Everything else (file
     * downloads, zip/CGI/DB pipes) is a one-shot stream whose content may not even be
     * generated yet, so it is only described via {@link #describeSkippedResponseBody}.
     */
    static String takeResponseBodySnapshot(Response response, int maxBodySize) {
        InputStream stream = response.getStream();
        if (!(stream instanceof ByteArrayInputStream) || isEncoded(response)) {
            return null;
        }
        ByteArrayInputStream bais = (ByteArrayInputStream) stream;
        int size = bais.available();
        String contentTypeHeader = response.getContentType();
        if (size == 0 || size > maxBodySize ||
                !isTextualContentType(extractMimeType(contentTypeHeader))) {
            return null;
        }
        byte[] bytes = new byte[size];
        bais.mark(size);
        int read = bais.read(bytes, 0, size);
        bais.reset();
        if (read <= 0) {
            return null;
        }
        return new String(bytes, 0, read, charsetFromContentType(contentTypeHeader));
    }

    static String describeSkippedResponseBody(Response response, int maxBodySize) {
        InputStream stream = response.getStream();
        if (stream == null) {
            return null;
        }
        String mimeType = extractMimeType(response.getContentType());
        if (!(stream instanceof ByteArrayInputStream)) {
            //body is generated while being written out, may be unbounded and can not be
            //consumed here without stealing it from the client
            return skippedNote("streamed", mimeType, response.getContentLength());
        }
        long size = ((ByteArrayInputStream) stream).available();
        if (size == 0) {
            return null;
        }
        String reason = isEncoded(response) ? "compressed" :
                isTextualContentType(mimeType) ? tooLargeFor(maxBodySize) : "binary or non-text content";
        return skippedNote(reason, mimeType, size);
    }

    private static String tooLargeFor(int maxBodySize) {
        return maxBodySize == 0 ? "bodies are not logged" : "too large";
    }

    /**
     * Whether the handler has encoded the body itself, as the bundled assets are. What the server
     * compresses on its own is logged before that happens.
     */
    private static boolean isEncoded(Response response) {
        return response.headers.containsKey(Response.HEADER_CONTENT_ENCODING);
    }

    private static String skippedNote(String reason, String contentType, long size) {
        StringBuilder sb = new StringBuilder("skipped: ").append(reason);
        if (contentType != null || size > 0) {
            sb.append(" (");
            if (contentType != null) {
                sb.append(contentType);
                if (size > 0) {
                    sb.append(", ");
                }
            }
            if (size > 0) {
                sb.append(size).append(" bytes");
            }
            sb.append(')');
        }
        return sb.toString();
    }

    //response Content-Type headers may carry parameters ("text/html; charset=utf-8")
    static String extractMimeType(String contentTypeHeader) {
        if (contentTypeHeader == null) return null;
        int i = contentTypeHeader.indexOf(';');
        return (i >= 0 ? contentTypeHeader.substring(0, i) : contentTypeHeader).trim();
    }

    static Charset charsetFromContentType(String contentTypeHeader) {
        if (contentTypeHeader != null) {
            int i = contentTypeHeader.toLowerCase(Locale.ROOT).indexOf("charset=");
            if (i >= 0) {
                String name = contentTypeHeader.substring(i + "charset=".length()).trim();
                int end = name.indexOf(';');
                if (end >= 0) {
                    name = name.substring(0, end).trim();
                }
                name = name.replace("\"", "");
                try {
                    return Charset.forName(name);
                } catch (Exception ignored) {}
            }
        }
        return StandardCharsets.UTF_8;
    }

    static boolean isTextualContentType(String contentType) {
        if (contentType == null) return false;
        String type = contentType.toLowerCase(Locale.ROOT);
        return type.startsWith("text/") ||
                type.equals("application/json") ||
                type.equals("application/xml") ||
                type.equals("application/javascript") ||
                type.equals(Request.CONTENT_TYPE_URL_ENCODED_FORM) ||
                type.endsWith("+json") ||
                type.endsWith("+xml");
    }
}
