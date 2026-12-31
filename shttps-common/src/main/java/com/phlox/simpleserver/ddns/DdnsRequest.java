package com.phlox.simpleserver.ddns;

import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * How one update is put to a provider, and what its answer means. A snapshot of the settings: what
 * has been read here stays the same for the whole run of an updater.
 */
public final class DdnsRequest {
    static final String PLACEHOLDER_IP = "{ip}";
    static final String PLACEHOLDER_HOST = "{host}";

    private static final long PROVIDER_FAILURE_DELAY_MS = 30 * 60_000L;
    private static final long RATE_LIMITED_DELAY_MS = 5 * 60_000L;
    private static final long MAX_DELAY_MS = 24 * 60 * 60_000L;

    final DdnsProvider provider;
    final String host;
    private final String server;
    private final String username;
    private final String secret;
    private final String urlTemplate;

    public DdnsRequest(DdnsProvider provider, String host, String server, String username,
                       String secret, String urlTemplate) {
        this.provider = provider;
        this.host = host;
        this.server = provider.updateUrl != null ? provider.updateUrl : completeServer(server.trim());
        //for deSEC the user is the domain
        this.username = provider.needsUsername ? username.trim() : host;
        this.secret = secret.trim();
        this.urlTemplate = urlTemplate.trim();
    }

    public static DdnsRequest of(SHTTPSConfig config) {
        return new DdnsRequest(config.getDdnsProvider(), config.getExternalHost(), config.getDdnsServer(),
                config.getDdnsUsername(), config.getDdnsSecret(), config.getDdnsUrl());
    }

    /** What is wrong with the settings themselves, or null if there is something to send. */
    public @Nullable DdnsError getProblem() {
        if (provider != DdnsProvider.CUSTOM_URL || urlTemplate.contains(PLACEHOLDER_HOST)) {
            //an address is a valid external host, but not a name anyone could update
            if (host.indexOf('.') < 0 || isIPv4Literal(host)) return DdnsError.BAD_HOST;
        }
        if (provider == DdnsProvider.DUCKDNS && !host.endsWith(DdnsProvider.DUCKDNS_SUFFIX)) {
            return DdnsError.BAD_HOST;
        }
        if (provider.needsSecret() && secret.isEmpty()) return DdnsError.BAD_SETTINGS;
        if (provider.needsUsername && username.isEmpty()) return DdnsError.BAD_SETTINGS;
        boolean fixedAddress = provider == DdnsProvider.DUCKDNS || provider == DdnsProvider.CLOUDFLARE;
        if (!fixedAddress && !isHttps(buildUrl("192.0.2.1"))) return DdnsError.BAD_SETTINGS;
        return null;
    }

    /** Tells the provider the address. */
    Outcome send(DdnsHttp http, String userAgent, String ip) throws IOException {
        if (provider == DdnsProvider.CLOUDFLARE) return sendToCloudflare(http, userAgent, ip);
        return interpret(http.get(buildUrl(ip), userAgent, buildAuthorization()));
    }

    private Outcome sendToCloudflare(DdnsHttp http, String userAgent, String ip) throws IOException {
        try {
            new CloudflareDns((method, url, authorization, json) -> {
                DdnsHttp.Response response = http.send(method, url, userAgent, authorization, json);
                return new CloudflareDns.Answer(response.code, response.body, response.retryAfter);
            }, secret, host).setAddress(ip);
            return success();
        } catch (CloudflareDns.Failure e) {
            long delay = e.reason == CloudflareDns.Failure.Reason.RATE_LIMITED ?
                    retryAfter(e.retryAfter) : PROVIDER_FAILURE_DELAY_MS;
            return new Outcome(toError(e.reason), delay, e.getMessage());
        }
    }

    private static DdnsError toError(CloudflareDns.Failure.Reason reason) {
        switch (reason) {
            case BAD_TOKEN:
            case FORBIDDEN: return DdnsError.BAD_AUTH;
            case UNKNOWN_NAME: return DdnsError.UNKNOWN_HOST;
            case SEVERAL_ADDRESSES: return DdnsError.SEVERAL_ADDRESSES;
            case REJECTED: return DdnsError.REJECTED;
            case RATE_LIMITED: return DdnsError.RATE_LIMITED;
            case UNAVAILABLE: return DdnsError.PROVIDER_FAILURE;
            default: return DdnsError.UNEXPECTED_ANSWER;
        }
    }

    String buildUrl(String ip) {
        switch (provider) {
            case DUCKDNS:
                return "https://www.duckdns.org/update?domains=" + encode(DdnsProvider.getDuckDnsName(host)) +
                        "&token=" + encode(secret) + "&ip=" + encode(ip);
            case CUSTOM_URL:
                return urlTemplate.replace(PLACEHOLDER_IP, encode(ip)).replace(PLACEHOLDER_HOST, encode(host));
            default:
                String url = server + (server.indexOf('?') < 0 ? "?" : "&") +
                        "hostname=" + encode(host) + "&myip=" + encode(ip);
                //deSEC removes the record of a family that is not mentioned, and falls back to the
                //address of the connection, which may well be an IPv6 one
                return provider == DdnsProvider.DESEC ? url + "&myipv6=preserve" : url;
        }
    }

    @Nullable String buildAuthorization() {
        if (provider == DdnsProvider.DUCKDNS || provider == DdnsProvider.CUSTOM_URL) return null;
        return "Basic " + Base64.getEncoder().encodeToString(
                (username + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    /** What the stored address belongs to. Contains nothing secret. */
    String getStateKey() {
        //the server of a custom URL is not in here: the URL is a secret as a whole
        return provider.id + "|" + host + "|" + (provider.needsServer() ? server : "") + "|" +
                (provider.needsUsername ? username : "");
    }

    /** What came of an update. */
    static final class Outcome {
        final @Nullable DdnsError error;
        /** How long to leave the provider alone, for an error that may pass. */
        final long delayMs;
        /** For the log. Contains nothing secret. */
        final String detail;

        private Outcome(@Nullable DdnsError error, long delayMs, String detail) {
            this.error = error;
            this.delayMs = delayMs;
            this.detail = detail;
        }
    }

    Outcome interpret(DdnsHttp.Response response) {
        Outcome outcome = interpretAnswer(response);
        return new Outcome(outcome.error, outcome.delayMs, "HTTP " + response.code);
    }

    private Outcome interpretAnswer(DdnsHttp.Response response) {
        if (response.code == 429) {
            return new Outcome(DdnsError.RATE_LIMITED, retryAfter(response.retryAfter), "");
        }
        if (response.code >= 500) return failure(DdnsError.PROVIDER_FAILURE);
        boolean ok = response.code >= 200 && response.code < 300;
        switch (provider) {
            case DUCKDNS:
                //an error is a 200 as well, so it is the body that decides
                String body = response.body.trim();
                if (ok && body.startsWith("OK")) return success();
                if (body.startsWith("KO")) return failure(DdnsError.REJECTED);
                break;
            case CUSTOM_URL:
                if (ok) return success();
                break;
            default:
                Outcome outcome = interpretDynDns2(firstWord(response.body), ok);
                if (outcome != null) return outcome;
        }
        if (response.code == 401 || response.code == 403) return failure(DdnsError.BAD_AUTH);
        return failure(response.code >= 400 ? DdnsError.REJECTED : DdnsError.UNEXPECTED_ANSWER);
    }

    private static @Nullable Outcome interpretDynDns2(String word, boolean ok) {
        switch (word) {
            case "good":
            case "nochg":
                return ok ? success() : null;
            case "badauth":
                return failure(DdnsError.BAD_AUTH);
            case "nohost":
            case "notfqdn":
            case "numhost":
            case "!yours":
                return failure(DdnsError.UNKNOWN_HOST);
            case "abuse":
            case "badagent":
                return failure(DdnsError.BLOCKED);
            case "!donator":
                return failure(DdnsError.PAID_FEATURE);
            case "911":
            case "dnserr":
                return failure(DdnsError.PROVIDER_FAILURE);
            default:
                return null;
        }
    }

    private static Outcome success() {
        return new Outcome(null, 0, "");
    }

    private static Outcome failure(DdnsError error) {
        return new Outcome(error, PROVIDER_FAILURE_DELAY_MS, "");
    }

    private static long retryAfter(@Nullable String header) {
        if (header != null) {
            try {
                long seconds = Long.parseLong(header.trim());
                if (seconds >= MAX_DELAY_MS / 1000) return MAX_DELAY_MS;
                return Math.max(RATE_LIMITED_DELAY_MS, seconds * 1000);
            } catch (NumberFormatException ignored) {
                //a date is allowed too, but nobody is known to send one
            }
        }
        return RATE_LIMITED_DELAY_MS;
    }

    /** The path is nearly always the same, so a bare host name is enough. */
    private static String completeServer(String server) {
        if (server.isEmpty()) return server;
        String result = server.contains("://") ? server : "https://" + server;
        int pathStart = result.indexOf('/', result.indexOf("://") + 3);
        if (pathStart < 0) return result + "/nic/update";
        return pathStart == result.length() - 1 ? result + "nic/update" : result;
    }

    private static boolean isHttps(String url) {
        try {
            URI uri = new URI(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static boolean isIPv4Literal(String host) {
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c != '.' && (c < '0' || c > '9')) return false;
        }
        return true;
    }

    private static String firstWord(String body) {
        String text = body.trim();
        int end = 0;
        while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
        return text.substring(0, end).toLowerCase(Locale.ROOT);
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
