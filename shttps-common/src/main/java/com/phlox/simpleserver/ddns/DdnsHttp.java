package com.phlox.simpleserver.ddns;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** The requests DDNS needs. An interface so that tests can answer them. */
interface DdnsHttp {
    /** @param json the body, or null for none */
    Response send(String method, String url, String userAgent, @Nullable String authorization, @Nullable String json)
            throws IOException;

    default Response get(String url, String userAgent, @Nullable String authorization) throws IOException {
        return send("GET", url, userAgent, authorization, null);
    }

    final class Response {
        final int code;
        final String body;
        final @Nullable String retryAfter;

        Response(int code, String body, @Nullable String retryAfter) {
            this.code = code;
            this.body = body;
            this.retryAfter = retryAfter;
        }
    }

    /**
     * Over {@link HttpURLConnection}, which every platform has. Its exceptions may quote the URL and
     * with it the token, so they must not be logged as they are.
     */
    final class Default implements DdnsHttp {
        private static final int TIMEOUT_MS = 15_000;
        /** A few kilobytes at most; this is for whatever answers in the provider's place. */
        private static final int MAX_BODY = 64 * 1024;

        @Override
        public Response send(String method, String url, String userAgent, @Nullable String authorization,
                             @Nullable String json) throws IOException {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            try {
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setUseCaches(false);
                //the credentials would go along to wherever the redirect points
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod(method);
                connection.setRequestProperty("User-Agent", userAgent);
                connection.setRequestProperty("Accept", "*/*");
                if (authorization != null) {
                    connection.setRequestProperty("Authorization", authorization);
                }
                if (json != null) {
                    connection.setRequestProperty("Content-Type", "application/json");
                    connection.setDoOutput(true);
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(json.getBytes(StandardCharsets.UTF_8));
                    }
                }
                int code = connection.getResponseCode();
                //the reason for a refusal is in the body as well, and getInputStream() throws then
                InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                return new Response(code, read(in), connection.getHeaderField("Retry-After"));
            } finally {
                connection.disconnect();
            }
        }

        private static String read(@Nullable InputStream in) throws IOException {
            if (in == null) return "";
            try (InputStream input = in) {
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                int count;
                while (result.size() < MAX_BODY && (count = input.read(buffer)) != -1) {
                    result.write(buffer, 0, count);
                }
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }
}
