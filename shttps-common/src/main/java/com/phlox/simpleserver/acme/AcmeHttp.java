package com.phlox.simpleserver.acme;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** The requests to the authority and to the DNS services. An interface so that tests can answer them. */
interface AcmeHttp {
    Response send(String method, String url, Map<String, String> headers, @Nullable String body) throws IOException;

    final class Response {
        /** More than a week is not a pause but a mistake. */
        private static final long MAX_RETRY_AFTER_MS = 7 * 24 * 60 * 60_000L;

        final int code;
        final String body;
        /** By their names in any case; of repeated ones the last. */
        final Map<String, String> headers;

        Response(int code, String body, Map<String, String> headers) {
            this.code = code;
            this.body = body;
            this.headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            this.headers.putAll(headers);
        }

        boolean isOk() {
            return code >= 200 && code < 300;
        }

        /** In milliseconds, 0 if there is none. */
        long getRetryAfter() {
            return parseRetryAfter(headers.get("Retry-After"));
        }

        static long parseRetryAfter(@Nullable String value) {
            if (value == null) return 0;
            try {
                long seconds = Long.parseLong(value.trim());
                return seconds <= 0 ? 0 : seconds > MAX_RETRY_AFTER_MS / 1000 ? MAX_RETRY_AFTER_MS : seconds * 1000;
            } catch (NumberFormatException e) {
                return 0;//a date is allowed too, but none of the services sends one
            }
        }
    }

    /**
     * Over {@link HttpURLConnection}, which every platform has. Its exceptions may quote the URL and
     * with it a token, so they must not be logged as they are.
     */
    final class Default implements AcmeHttp {
        private static final int TIMEOUT_MS = 30_000;
        /** A certificate with its chain is a few kilobytes. */
        private static final int MAX_BODY = 256 * 1024;

        @Override
        public Response send(String method, String url, Map<String, String> headers, @Nullable String body)
                throws IOException {
            URL parsed = new URL(url);
            if (!isAllowed(parsed)) throw new IOException("Not an https address");
            HttpURLConnection connection = (HttpURLConnection) parsed.openConnection();
            try {
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setUseCaches(false);
                //the credentials would go along to wherever the redirect points
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod(method);
                for (Map.Entry<String, String> header : headers.entrySet()) {
                    connection.setRequestProperty(header.getKey(), header.getValue());
                }
                if (body != null) {
                    connection.setDoOutput(true);
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(body.getBytes(StandardCharsets.UTF_8));
                    }
                }
                int code = connection.getResponseCode();
                Map<String, String> responseHeaders = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (String name : new String[]{"Location", "Replay-Nonce", "Retry-After"}) {
                    String value = connection.getHeaderField(name);
                    if (value != null) responseHeaders.put(name, value);
                }
                //the reason for a refusal is in the body as well, and getInputStream() throws then
                InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                return new Response(code, "HEAD".equals(method) ? "" : read(in), responseHeaders);
            } finally {
                connection.disconnect();
            }
        }

        /** Plain http is for a test server on the same machine only. */
        private static boolean isAllowed(URL url) {
            String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
            return protocol.equals("https") || protocol.equals("http") &&
                    (url.getHost().equals("localhost") || url.getHost().equals("127.0.0.1"));
        }

        private static String read(@Nullable InputStream in) throws IOException {
            if (in == null) return "";
            try (InputStream input = in) {
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    result.write(buffer, 0, count);
                    if (result.size() > MAX_BODY) throw new IOException("The answer is too long");
                }
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }
}
