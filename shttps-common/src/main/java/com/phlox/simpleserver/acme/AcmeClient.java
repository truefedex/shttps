package com.phlox.simpleserver.acme;

import org.jetbrains.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;

/** Speaks to the authority: finds its addresses, signs the requests, reads its complaints (RFC 8555). */
final class AcmeClient {
    private static final int MAX_NONCE_RETRIES = 3;
    private static final int MAX_DETAIL_LENGTH = 300;
    private static final String PROBLEM_PREFIX = "urn:ietf:params:acme:error:";

    private final AcmeHttp http;
    private final String directoryUrl;
    private final AcmeAccountKey key;
    private final Map<String, String> headers = new HashMap<>();
    private @Nullable JSONObject directory;
    private @Nullable String nonce;
    /** The address of the account once {@link #login} has found it. */
    private @Nullable String account;

    AcmeClient(AcmeHttp http, String directoryUrl, AcmeAccountKey key, String userAgent) {
        this.http = http;
        this.directoryUrl = directoryUrl;
        this.key = key;
        headers.put("User-Agent", userAgent);
    }

    /** @return the address of a service, or null if this authority does not offer it */
    @Nullable String find(String service) throws IOException, AcmeException {
        if (directory == null) {
            AcmeHttp.Response response = http.send("GET", directoryUrl, headers, null);
            if (!response.isOk()) throw toException(response);
            directory = parse(response);
        }
        String url = directory.optString(service);
        return url.isEmpty() ? null : url;
    }

    private String require(String service) throws IOException, AcmeException {
        String url = find(service);
        if (url == null) throw new AcmeException(AcmeError.AUTHORITY_FAILURE, "No " + service);
        return url;
    }

    /** Creates the account, or finds the one that has been created with this key before. */
    void login() throws IOException, AcmeException, GeneralSecurityException {
        AcmeHttp.Response response;
        try {
            response = post(require("newAccount"), new JSONObject().put("termsOfServiceAgreed", true).toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        account = getLocation(response);
    }

    AcmeHttp.Response newOrder(JSONObject order) throws IOException, AcmeException, GeneralSecurityException {
        return post(require("newOrder"), order.toString());
    }

    /** Reads something that only the account may see. */
    AcmeHttp.Response fetch(String url) throws IOException, AcmeException, GeneralSecurityException {
        return post(url, "");
    }

    /** What is said about a certificate without an account, or null if the authority does not do that. */
    @Nullable AcmeHttp.Response getRenewalInfo(String certificateId) throws IOException, AcmeException {
        String url = find("renewalInfo");
        if (url == null) return null;
        AcmeHttp.Response response = http.send("GET", url + "/" + certificateId, headers, null);
        if (!response.isOk()) throw toException(response);
        return response;
    }

    AcmeHttp.Response post(String url, String payload) throws IOException, AcmeException, GeneralSecurityException {
        for (int attempt = 0; ; attempt++) {
            Map<String, String> headers = new HashMap<>(this.headers);
            headers.put("Content-Type", "application/jose+json");
            AcmeHttp.Response response = http.send("POST", url, headers, sign(url, takeNonce(), payload));
            nonce = response.headers.get("Replay-Nonce");
            if (response.isOk()) return response;
            AcmeException problem = toException(response);
            //they expire, and that is no reason to give up
            if (!"badNonce".equals(problem.type) || attempt >= MAX_NONCE_RETRIES) throw problem;
        }
    }

    private String takeNonce() throws IOException, AcmeException {
        String result = nonce;
        nonce = null;
        if (result == null) {
            AcmeHttp.Response response = http.send("HEAD", require("newNonce"), headers, null);
            result = response.headers.get("Replay-Nonce");
            if (result == null) throw toException(response);
        }
        return result;
    }

    private String sign(String url, String nonce, String payload) throws GeneralSecurityException {
        String identity = account == null ? "\"jwk\":" + key.jwk : "\"kid\":" + JSONObject.quote(account);
        String header = "{\"alg\":\"ES256\"," + identity + ",\"nonce\":" + JSONObject.quote(nonce) +
                ",\"url\":" + JSONObject.quote(url) + "}";
        String protectedPart = AcmeAccountKey.base64Url(header.getBytes(StandardCharsets.UTF_8));
        String payloadPart = AcmeAccountKey.base64Url(payload.getBytes(StandardCharsets.UTF_8));
        return "{\"protected\":\"" + protectedPart + "\",\"payload\":\"" + payloadPart +
                "\",\"signature\":\"" + key.sign(protectedPart + "." + payloadPart) + "\"}";
    }

    static String getLocation(AcmeHttp.Response response) throws AcmeException {
        String location = response.headers.get("Location");
        if (location == null) throw new AcmeException(AcmeError.AUTHORITY_FAILURE, "No address in the answer");
        return location;
    }

    static JSONObject parse(AcmeHttp.Response response) throws AcmeException {
        try {
            return new JSONObject(response.body);
        } catch (JSONException e) {
            throw new AcmeException(AcmeError.AUTHORITY_FAILURE, "Unexpected answer (HTTP " + response.code + ")");
        }
    }

    private static AcmeException toException(AcmeHttp.Response response) {
        JSONObject problem;
        try {
            problem = new JSONObject(response.body);
        } catch (JSONException e) {
            problem = new JSONObject();
        }
        AcmeException result = toException(problem, false, response.getRetryAfter());
        return new AcmeException(response.code == 429 ? AcmeError.RATE_LIMITED : result.error, result.type,
                result.detail != null ? result.detail : "HTTP " + response.code, result.retryAfterMs, response.code);
    }

    /** @param validation whether this is about a DNS record rather than about a request */
    static AcmeException toException(@Nullable JSONObject problem, boolean validation, long retryAfterMs) {
        String type = problem == null ? "" : problem.optString("type");
        if (type.startsWith(PROBLEM_PREFIX)) type = type.substring(PROBLEM_PREFIX.length());
        String detail = problem == null ? "" : problem.optString("detail");
        if (detail.length() > MAX_DETAIL_LENGTH) detail = detail.substring(0, MAX_DETAIL_LENGTH) + "…";
        AcmeError error;
        switch (type) {
            case "rateLimited":
                error = AcmeError.RATE_LIMITED;
                break;
            case "rejectedIdentifier":
            case "unsupportedIdentifier":
            case "caa":
            case "userActionRequired":
            case "externalAccountRequired":
                error = AcmeError.REFUSED;
                break;
            default:
                error = validation ? AcmeError.VALIDATION_FAILED : AcmeError.AUTHORITY_FAILURE;
        }
        return new AcmeException(error, type, detail.isEmpty() ? null : detail, retryAfterMs, 0);
    }
}
