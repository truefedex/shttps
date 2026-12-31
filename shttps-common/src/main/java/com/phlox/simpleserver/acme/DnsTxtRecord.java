package com.phlox.simpleserver.acme;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.ddns.CloudflareDns;
import com.phlox.simpleserver.ddns.DdnsProvider;
import com.phlox.simpleserver.ddns.DdnsRequest;
import com.phlox.simpleserver.tls.GeneratedCertificate;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;

/**
 * The TXT record {@code _acme-challenge} below the domain name, by which its owner proves to the
 * authority that it is theirs. It may also be below another name, which a CNAME record leads to.
 */
abstract class DnsTxtRecord implements DomainProof {
    static final String LABEL = "_acme-challenge";
    static final long DELAY_MS = 60_000L;
    /** After a failed validation, in case that was too short. */
    static final long LONG_DELAY_MS = 180_000L;

    final AcmeHttp http;
    final String host;
    final String token;
    final Map<String, String> headers = new HashMap<>();

    private DnsTxtRecord(AcmeHttp http, String host, String token, String userAgent) {
        this.http = http;
        this.host = host;
        this.token = token;
        headers.put("User-Agent", userAgent);
    }

    /**
     * Whether there is a domain name in the settings and everything needed to change its records.
     * DDNS itself may be off: whoever only uses the server at home points the name there by hand.
     */
    static boolean isPossible(SHTTPSConfig config) {
        DdnsProvider provider = config.getDdnsProvider();
        return (provider == DdnsProvider.DUCKDNS || provider == DdnsProvider.DESEC ||
                provider == DdnsProvider.CLOUDFLARE) &&
                DdnsRequest.of(config).getProblem() == null &&
                //an underscore is fine for DNS but not in a certificate
                GeneratedCertificate.canContain(config.getExternalHost());
    }

    /** For the domain name in the settings, if that {@link #isPossible}. */
    static DnsTxtRecord of(SHTTPSConfig config, AcmeHttp http, String userAgent) {
        return create(config.getDdnsProvider(), http, config.getExternalHost(), config.getDdnsSecret().trim(), userAgent);
    }

    /** For the name another one leads to. */
    static DnsTxtRecord ofAlias(SHTTPSConfig config, AcmeHttp http, String userAgent) {
        String alias = config.getAcmeAlias();
        //deSEC also looks after names people have bought
        return create(getService(alias) == DdnsProvider.DUCKDNS ? DdnsProvider.DUCKDNS : DdnsProvider.DESEC, http, alias,
                config.getAcmeAliasToken(), userAgent);
    }

    private static DnsTxtRecord create(DdnsProvider provider, AcmeHttp http, String host, String token,
                                       String userAgent) {
        switch (provider) {
            case DUCKDNS: return new DuckDns(http, host, token, userAgent);
            case CLOUDFLARE: return new Cloudflare(http, host, token, userAgent);
            default: return new DeSec(http, host, token, userAgent);
        }
    }

    /** @return whose name this is, or null if that cannot be seen from the name */
    static @Nullable DdnsProvider getService(String host) {
        return host.endsWith(".duckdns.org") ? DdnsProvider.DUCKDNS :
                host.endsWith(".dedyn.io") ? DdnsProvider.DESEC : null;
    }

    static String getDisplayName(DdnsProvider provider) {
        switch (provider) {
            case DUCKDNS: return "DuckDNS";
            case CLOUDFLARE: return "Cloudflare";
            default: return "deSEC";
        }
    }

    @Override
    public final String getType() {
        return "dns-01";
    }

    @Override
    public final void publish(byte[] digest) throws IOException, AcmeException {
        set(AcmeAccountKey.base64Url(digest));
    }

    @Override
    public final void withdraw(byte[] digest) throws IOException, AcmeException {
        remove(AcmeAccountKey.base64Url(digest));
    }

    @Override
    public final long getDelayMs(boolean failedBefore) {
        return failedBefore ? LONG_DELAY_MS : DELAY_MS;
    }

    /** Replaces the values there may be. */
    abstract void set(String value) throws IOException, AcmeException;

    /** @param value what was {@link #set} */
    abstract void remove(String value) throws IOException, AcmeException;

    static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    /** https://www.duckdns.org/spec.jsp - a name has one TXT record, shown for all names below it. */
    static final class DuckDns extends DnsTxtRecord {
        DuckDns(AcmeHttp http, String host, String token, String userAgent) {
            super(http, host, token, userAgent);
        }

        @Override
        void set(String value) throws IOException, AcmeException {
            send(value, "");
        }

        @Override
        void remove(String value) throws IOException, AcmeException {
            //without "txt" the same request would remove the address of the name
            send(value, "&clear=true");
        }

        private void send(String value, String suffix) throws IOException, AcmeException {
            AcmeHttp.Response response = http.send("GET", "https://www.duckdns.org/update?domains=" +
                    encode(DdnsProvider.getDuckDnsName(host)) + "&token=" + encode(token) +
                    "&txt=" + encode(value) + suffix, headers, null);
            String body = response.body.trim();
            if (response.isOk() && body.startsWith("OK")) return;
            throw new AcmeException(body.startsWith("KO") ? AcmeError.DNS_REJECTED : AcmeError.DNS_FAILURE,
                    null, null, response.getRetryAfter(), 0);
        }
    }

    /** One record more for the name, next to those other programs may have there. */
    static final class Cloudflare extends DnsTxtRecord {
        private final CloudflareDns dns;

        Cloudflare(AcmeHttp http, String host, String token, String userAgent) {
            super(http, host, token, userAgent);
            dns = new CloudflareDns((method, url, authorization, json) -> {
                Map<String, String> headers = new HashMap<>(this.headers);
                headers.put("Authorization", authorization);
                if (json != null) headers.put("Content-Type", "application/json");
                AcmeHttp.Response response = http.send(method, url, headers, json);
                return new CloudflareDns.Answer(response.code, response.body, response.headers.get("Retry-After"));
            }, token, host);
        }

        @Override
        void set(String value) throws IOException, AcmeException {
            try {
                dns.setText(LABEL, value);
            } catch (CloudflareDns.Failure e) {
                throw toException(e);
            }
        }

        @Override
        void remove(String value) throws IOException, AcmeException {
            try {
                dns.removeText(LABEL, value);
            } catch (CloudflareDns.Failure e) {
                throw toException(e);
            }
        }

        private static AcmeException toException(CloudflareDns.Failure failure) {
            AcmeError error;
            switch (failure.reason) {
                case BAD_TOKEN: error = AcmeError.DNS_AUTH; break;
                case FORBIDDEN: error = AcmeError.DNS_FORBIDDEN; break;
                case UNKNOWN_NAME:
                case REJECTED: error = AcmeError.DNS_REJECTED; break;
                default: error = AcmeError.DNS_FAILURE;
            }
            return new AcmeException(error, null, null, AcmeHttp.Response.parseRetryAfter(failure.retryAfter), 0);
        }
    }

    /** https://desec.readthedocs.io/en/latest/dns/rrsets.html */
    static final class DeSec extends DnsTxtRecord {
        private static final String API = "https://desec.io/api/v1/domains/";
        private static final int DEFAULT_TTL = 3600;

        /** The domain in the account of the user, which may be a parent of the host. */
        private @Nullable String domain;
        private int ttl = DEFAULT_TTL;

        DeSec(AcmeHttp http, String host, String token, String userAgent) {
            super(http, host, token, userAgent);
            headers.put("Authorization", "Token " + token);
            headers.put("Accept", "application/json");
        }

        @Override
        void set(String value) throws IOException, AcmeException {
            write(new JSONArray().put("\"" + value + "\""));
        }

        @Override
        void remove(String value) throws IOException, AcmeException {
            write(new JSONArray());
        }

        private void write(JSONArray records) throws IOException, AcmeException {
            String domain = findDomain();
            String name = LABEL + "." + host;
            Map<String, String> headers = new HashMap<>(this.headers);
            headers.put("Content-Type", "application/json");
            JSONArray body;
            try {
                body = new JSONArray().put(new JSONObject()
                        .put("subname", name.substring(0, name.length() - domain.length() - 1))
                        .put("type", "TXT")
                        .put("ttl", ttl)
                        .put("records", records));
            } catch (JSONException e) {
                throw new AcmeException(AcmeError.INTERNAL, null);
            }
            //a list, because that creates, changes and deletes alike and leaves all other records
            //alone. PUT, because HttpURLConnection does not know PATCH
            check(http.send("PUT", API + encode(domain) + "/rrsets/", headers, body.toString()));
        }

        private String findDomain() throws IOException, AcmeException {
            if (domain != null) return domain;
            AcmeHttp.Response response = http.send("GET",
                    API + "?owns_qname=" + encode(LABEL + "." + host), headers, null);
            check(response);
            try {
                JSONArray domains = new JSONArray(response.body);
                JSONObject found = domains.length() == 0 ? null : domains.getJSONObject(0);
                String name = found == null ? "" : found.getString("name");
                if (!host.equals(name) && !(name.length() > 0 && host.endsWith("." + name))) {
                    throw new AcmeException(AcmeError.DNS_REJECTED, null);
                }
                ttl = found.optInt("minimum_ttl", DEFAULT_TTL);
                return domain = name;
            } catch (JSONException e) {
                throw new AcmeException(AcmeError.DNS_FAILURE, null);
            }
        }

        private static void check(AcmeHttp.Response response) throws AcmeException {
            if (response.isOk()) return;
            AcmeError error;
            switch (response.code) {
                case 401: error = AcmeError.DNS_AUTH; break;
                case 403: error = AcmeError.DNS_FORBIDDEN; break;
                case 400:
                case 404: error = AcmeError.DNS_REJECTED; break;
                default: error = AcmeError.DNS_FAILURE;
            }
            throw new AcmeException(error, null, null, response.getRetryAfter(), 0);
        }
    }
}
