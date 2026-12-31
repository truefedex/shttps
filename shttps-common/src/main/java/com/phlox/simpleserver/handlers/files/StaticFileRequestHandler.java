package com.phlox.simpleserver.handlers.files;

import com.phlox.server.platform.MimeTypeMap;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.GzipEncoding;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.StandardResponses;
import com.phlox.server.utils.HTTPUtils;
import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.server.utils.docfile.DocumentFile;
import com.phlox.simpleserver.SHTTPSApp;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.auth.AuthManager;
import com.phlox.simpleserver.auth.User;
import com.phlox.simpleserver.auth.UserStore;
import com.phlox.simpleserver.handlers.files.webdav.LockManager;
import com.phlox.simpleserver.utils.DocumentFileUtils;
import com.phlox.simpleserver.utils.SHTTPSPlatformUtils;
import com.phlox.simpleserver.utils.Utils;

import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

public class StaticFileRequestHandler extends BaseFileRequestHandler {
    public static final String DOWNLOAD_OPERATION = "DOWNLOAD";
    /** Text files larger than this are sent as they are, with a length and with byte ranges. */
    static final long MAX_GZIPPED_FILE_SIZE = 32 * 1024 * 1024;
    private static final String TYPE_UNKNOWN = "application/octet-stream";

    private static final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(StaticFileRequestHandler.class);

    protected final List<String> allowedMethods =
            List.of(Request.METHOD_GET, Request.METHOD_HEAD);

    public StaticFileRequestHandler(SHTTPSConfig config, AuthManager authManager, UserStore userStore, LockManager locks) {
        super(config, authManager, userStore, locks);
    }

    @Override
    public Response handleRequest(RequestContext context, Request request) throws Exception {
        if (!allowedMethods.contains(request.method)) {
            return StandardResponses.METHOD_NOT_ALLOWED(allowedMethods.toArray(new String[0]));
        }

        String queryPath = request.queryParams.get("path");
        String destPath = queryPath != null ? queryPath : request.path;
        if (!destPath.startsWith("/"))  {
            destPath = "/"+destPath;
        }
        DocumentFile root = config.getRootDir();
        User user = checkUser(context);
        DocumentFile file = DocumentFileUtils.findChildByPath(root, destPath, user);
        if (file == null || file.isDirectory()) {
            return null;
        }

        if (checkIsForbidden(user, destPath, DOWNLOAD_OPERATION, null, User.FileSystemRights.READ))
            return StandardResponses.FORBIDDEN();

        String type = typeOf(file.getType(), file.getName());
        if (HTTPUtils.isTextContentType(type)) {
            String charset = config.getDefaultTextCharset();
            if (charset == null || charset.isEmpty()) {
                charset = StandardCharsets.UTF_8.name();
            }
            type += "; charset=" + charset;
        }
        //asked for once, so that everything below speaks of the same state of the file
        long length = file.length();
        long lastModified = file.lastModified();
        String etag = fileETag(length, lastModified);

        Response response;
        if (isNotModified(request, etag, lastModified)) {
            response = StandardResponses.NOT_MODIFIED();
            if (hasWeakETag(request, etag)) {
                //what the client has may be the gzipped file, from before compression was switched
                //off: a strong ETag would let it ask for ranges of the plain one to go with it
                etag = "W/" + etag;
            }
        } else if (request.method.equals(Request.METHOD_HEAD)) {
            response = new Response(type, length, null);
            response.headers.add(Response.HEADER_ACCEPT_RANGES, "bytes");
        } else {
            response = makeFileResponse(file, type, request, length, lastModified, etag);
            response.headers.add(Response.HEADER_ACCEPT_RANGES, "bytes");
        }

        if (etag != null) {
            response.headers.add(Response.HEADER_ETAG, etag);
            response.headers.add(Response.HEADER_LAST_MODIFIED,
                    HTTPUtils.getHTTPDateFormat().format(new Date(lastModified)));
        }
        //a header rule of the user is applied after this and has the last word
        String cacheControl = SHTTPSConfig.cacheControlFor(
                config.getFileCacheMaxAgeSeconds(), config.isFileCachePrivate());
        if (cacheControl != null) {
            response.headers.add(Response.HEADER_CACHE_CONTROL, cacheControl);
        }
        //a file that is being saved is better off with a length to show progress by and with
        //ranges to resume from, and so is one large enough to take a while
        response.gzipWhileSending = GzipEncoding.isCompressible(type) &&
                length >= GzipEncoding.MIN_SIZE && length <= MAX_GZIPPED_FILE_SIZE &&
                !request.queryParams.containsKey("download");

        return response;
    }

    /**
     * @param reported what the file says about itself: on Android that is the word of the system,
     *                 which calls everything it does not know application/octet-stream
     */
    static String typeOf(@Nullable String reported, @Nullable String name) {
        if (reported != null && !reported.equals(TYPE_UNKNOWN)) {
            return reported;
        }
        String extension = name != null ? Utils.getFileExtensionFromFilename(name) : null;
        String type = MimeTypeMap.getInstance().getMimeTypeFromExtension(extension);
        return type != null ? type : TYPE_UNKNOWN;
    }

    /**
     * The validator of the plain file. {@link GzipEncoding} derives the one of the gzipped file.
     *
     * @return null if the file does not know when it was modified: its size alone tells nothing
     */
    private static String fileETag(long length, long lastModified) {
        return lastModified > 0 ?
                "\"" + Long.toHexString(length) + "-" + Long.toHexString(lastModified) + "\"" : null;
    }

    private static boolean isNotModified(Request request, String etag, long lastModified) {
        if (etag == null) {
            return false;
        }
        //If-None-Match wins over If-Modified-Since when both are sent (RFC 9110 13.2.2)
        String ifNoneMatch = request.headers.get(Request.HEADER_IF_NONE_MATCH);
        if (ifNoneMatch != null) {
            for (String candidate : ifNoneMatch.split(",")) {
                candidate = candidate.trim();
                //weak comparison: it is the same file, gzipped or not
                if (candidate.startsWith("W/")) {
                    candidate = candidate.substring(2);
                }
                if (candidate.equals("*") || candidate.equals(etag)) {
                    return true;
                }
            }
            return false;
        }
        Date date = parseDate(request.headers.get(Request.HEADER_IF_MODIFIED_SINCE));
        //comparing skipping milliseconds
        return date != null && (lastModified / 1000) <= (date.getTime() / 1000);
    }

    private static boolean hasWeakETag(Request request, String etag) {
        String ifNoneMatch = request.headers.get(Request.HEADER_IF_NONE_MATCH);
        return ifNoneMatch != null && ifNoneMatch.contains("W/" + etag);
    }

    /**
     * Whether the client that asks for a range has the beginning of this very file, as far as it
     * says anything about that (If-Range, RFC 9110 13.1.5). If not, it is sent the whole file.
     */
    private static boolean isRangeOfSameFile(Request request, String type, String etag, long lastModified) {
        String ifRange = request.headers.get(Request.HEADER_IF_RANGE);
        if (ifRange == null) {
            return true;
        }
        ifRange = ifRange.trim();
        if (etag == null) {
            return false;
        }
        if (ifRange.startsWith("\"") || ifRange.startsWith("W/")) {
            return ifRange.equals(etag);//strong comparison: a weak one never matches
        }
        if (GzipEncoding.isCompressible(type)) {
            return false;//the date is that of the gzipped file as well, so it does not tell which
        }
        Date date = parseDate(ifRange);
        return date != null && (lastModified / 1000) == (date.getTime() / 1000);
    }

    private static Date parseDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return HTTPUtils.getHTTPDateFormat().parse(value);
        } catch (Exception e) {
            logger.stackTrace(e);
            return null;
        }
    }

    private Response makeFileResponse(DocumentFile file, String type, Request request, long length,
                                      long lastModified, String etag) throws IOException {
        Response response;
        String rangesHeader = request.headers.get(Request.HEADER_RANGE);
        List<HTTPUtils.Range> ranges = null;
        if (rangesHeader != null && isRangeOfSameFile(request, type, etag, lastModified)) {
            try {
                ranges = HTTPUtils.parseRangeHeader(rangesHeader, length);
            } catch (Exception e) {}
        }
        SHTTPSPlatformUtils platformUtils = SHTTPSApp.getInstance().platformUtils;

        if (ranges != null) {
            //currently only single-range requests supported
            response = new RangedFileResponse(type, ranges.get(0).length, platformUtils.openInputStream(file.getUri()));
            response.code = 206;
            response.phrase = "Partial Content";
            response.headers.add(Response.HEADER_CONTENT_RANGE, "bytes " + ranges.get(0).start + "-" + ranges.get(0).end + "/" + length);
            ((RangedFileResponse)response).ranges = ranges;
        } else {
            response = new Response(type, length, new BufferedInputStream(platformUtils.openInputStream(file.getUri())));
        }

        if (request.queryParams.containsKey("download")) {
            response.headers.add(Response.HEADER_CONTENT_DISPOSITION, "attachment; filename=\"" + file.getName() + "\"");
        }
        return response;
    }

    public static class RangedFileResponse extends Response {
        public List<HTTPUtils.Range> ranges;

        public RangedFileResponse(String contentType, long contentLength, InputStream stream) {
            super(contentType, contentLength, stream);
        }

        @Override
        public void writeOut(OutputStream output) throws IOException {
            String header = makeResponseHeader();
            try (InputStream input = getStream()) {
                output.write(header.getBytes(StandardCharsets.UTF_8));
                output.flush();
                long skipped = input.skip(ranges.get(0).start);
                if (skipped != ranges.get(0).start) {
                    throw new IOException("Can not skip to start position");
                }
                writeBody(input, output, ranges.get(0).length);
            }
        }
    }
}
