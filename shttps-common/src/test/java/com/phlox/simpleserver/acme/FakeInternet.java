package com.phlox.simpleserver.acme;

import com.phlox.simpleserver.ddns.FakeCloudflare;
import com.phlox.simpleserver.tls.TestAuthority;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An authority as strict as RFC 8555 wants it, DuckDNS, deSEC and Cloudflare, all in memory. Checks what it is
 * sent on its own, without the code under test.
 */
final class FakeInternet implements AcmeHttp {
    static final String DIRECTORY = "https://ca.test/directory";
    private static final String ACME = "https://ca.test/";
    private static final String ERROR = "urn:ietf:params:acme:error:";
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    interface Hook { void run() throws IOException; }

    /** Connects to port 443 of a name and returns the certificate, or throws. */
    interface Port443 { X509Certificate connect(String host) throws Exception; }

    final TestAuthority authority;
    /** All requests, "METHOD URL". */
    final List<String> log = new ArrayList<>();
    final Map<String, String> txt = new HashMap<>();
    /** CNAME records. */
    final Map<String, String> aliases = new HashMap<>();
    @Nullable Port443 port443;
    /** The type of the validation used last. */
    @Nullable String validatedBy;
    String desecDomain = "example.org";
    int desecStatus = 200;
    final FakeCloudflare cloudflare = new FakeCloudflare();
    String duckToken = "duck-token";
    Instant now = Instant.now();
    long certificateDays = 90;
    boolean offline = false;
    int badNonces = 0;
    /** How often an order is "processing" before the certificate is there. */
    int processingPolls = 0;
    /** What the next requests to addresses that contain this get from a proxy that is in trouble. */
    @Nullable String unavailable;
    /** Answers to newOrder instead of an order, e.g. "rateLimited". */
    @Nullable String orderProblem;
    @Nullable Instant renewFrom, renewTo;
    /** The names issued for so far, one entry per certificate. */
    final List<X509Certificate> issued = new ArrayList<>();
    final List<String> replaced = new ArrayList<>();
    /** Run before a request whose URL contains the key, once. */
    final Map<String, Hook> hooks = new HashMap<>();
    int accounts = 0;

    private final Set<String> nonces = new HashSet<>();
    private int counter = 0;
    private final Map<String, JSONObject> accountKeys = new HashMap<>();
    private final Map<String, JSONObject> orders = new HashMap<>();
    private final Map<String, JSONObject> authorizations = new HashMap<>();
    private final Map<String, String> certificates = new HashMap<>();
    private int validationPolls = 0;

    FakeInternet() throws Exception {
        authority = new TestAuthority();
    }

    int count(String part) {
        return (int) log.stream().filter(it -> it.contains(part)).count();
    }

    @Override
    public Response send(String method, String url, Map<String, String> headers, @Nullable String body) throws IOException {
        log.add(method + " " + url);
        for (String key : new ArrayList<>(hooks.keySet())) {
            if (url.contains(key)) hooks.remove(key).run();
        }
        if (offline) throw new IOException("offline, url with a secret: " + url);
        if (unavailable != null && url.contains(unavailable)) return new Response(503, "<html>", Map.of());
        if (!headers.containsKey("User-Agent")) throw new AssertionError("no user agent");
        try {
            if (url.startsWith("https://www.duckdns.org/")) return duckDns(method, url);
            if (url.startsWith("https://desec.io/")) return deSec(method, url, headers, body);
            if (url.startsWith(FakeCloudflare.API)) {
                String answer = cloudflare.answer(method, url, headers.get("Authorization"), body);
                return new Response(cloudflare.lastStatus(), answer, Map.of());
            }
            if (url.startsWith(ACME)) return acme(method, url.substring(ACME.length()), url, headers, body);
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("Unexpected address: " + url);
    }

    private static Map<String, String> query(String url) throws Exception {
        Map<String, String> result = new HashMap<>();
        for (String pair : new URI(url).getRawQuery().split("&")) {
            String[] parts = pair.split("=", 2);
            result.put(parts[0], URLDecoder.decode(parts[1], "UTF-8"));
        }
        return result;
    }

    private Response duckDns(String method, String url) throws Exception {
        Map<String, String> query = query(url);
        if (!method.equals("GET") || !query.containsKey("txt")) throw new AssertionError("would change the address: " + url);
        if (!duckToken.equals(query.get("token"))) return new Response(200, "KO", Map.of());
        String name = query.get("domains") + ".duckdns.org";
        if ("true".equals(query.get("clear"))) txt.remove(name); else txt.put(name, query.get("txt"));
        return new Response(200, "OK", Map.of());
    }

    private Response deSec(String method, String url, Map<String, String> headers, String body) throws Exception {
        if (!"Token desec-token".equals(headers.get("Authorization"))) return new Response(401, "{}", Map.of());
        if (desecStatus != 200) return new Response(desecStatus, "{\"detail\":\"no\"}", Map.of("Retry-After", "7200"));
        String path = url.substring("https://desec.io/api/v1/domains/".length());
        if (method.equals("GET")) {
            String name = query(url).get("owns_qname");
            JSONArray found = new JSONArray();
            if (name.endsWith("." + desecDomain)) {
                found.put(new JSONObject().put("name", desecDomain).put("minimum_ttl", 900));
            }
            return new Response(200, found.toString(), Map.of());
        }
        if (!method.equals("PUT") || !path.equals(desecDomain + "/rrsets/")) throw new AssertionError(method + " " + url);
        JSONObject record = new JSONArray(body).getJSONObject(0);
        if (!record.getString("type").equals("TXT") || record.getInt("ttl") < 900) return new Response(400, "", Map.of());
        String name = record.getString("subname") + "." + desecDomain;
        JSONArray records = record.getJSONArray("records");
        if (records.length() == 0) {
            txt.remove(name);
        } else {
            String value = records.getString(0);
            if (!value.startsWith("\"") || !value.endsWith("\"")) return new Response(400, "", Map.of());
            txt.put(name, value.substring(1, value.length() - 1));
        }
        return new Response(200, "[]", Map.of());
    }

    /** Like a resolver: DuckDNS shows the record of a name for all names below it. */
    private @Nullable String lookUp(String name) {
        name = aliases.getOrDefault(name, name);
        for (Map.Entry<String, String> entry : txt.entrySet()) {
            if (name.equals(entry.getKey()) ||
                    entry.getKey().endsWith(".duckdns.org") && name.endsWith("." + entry.getKey())) return entry.getValue();
        }
        return null;
    }

    private String nonce() {
        String nonce = "nonce" + counter++;
        nonces.add(nonce);
        return nonce;
    }

    private Response answer(int code, String body, String... headers) {
        Map<String, String> all = new HashMap<>();
        all.put("Replay-Nonce", nonce());
        for (int i = 0; i < headers.length; i += 2) all.put(headers[i], headers[i + 1]);
        return new Response(code, body, all);
    }

    private Response problem(int code, String type, String... headers) {
        return answer(code, new JSONObject().put("type", ERROR + type).put("detail", "Because of " + type).toString(), headers);
    }

    private Response acme(String method, String path, String url, Map<String, String> headers, String body) throws Exception {
        if (path.equals("directory")) {
            return new Response(200, new JSONObject().put("newNonce", ACME + "new-nonce").put("newAccount", ACME + "new-account")
                    .put("newOrder", ACME + "new-order").put("renewalInfo", ACME + "renewal-info").toString(), Map.of());
        }
        if (path.equals("new-nonce")) return answer(200, "");
        if (path.startsWith("renewal-info/")) {
            if (renewFrom == null) return new Response(404, "", Map.of());
            return new Response(200, new JSONObject().put("suggestedWindow", new JSONObject()
                    .put("start", renewFrom.toString()).put("end", renewTo.toString())).toString(), Map.of("Retry-After", "21600"));
        }
        if (!method.equals("POST")) throw new AssertionError(method + " " + url);
        if (!"application/jose+json".equals(headers.get("Content-Type"))) return problem(415, "malformed");

        JSONObject signed = new JSONObject(body);
        JSONObject header = new JSONObject(new String(URL_DECODER.decode(signed.getString("protected")), StandardCharsets.UTF_8));
        if (!header.getString("alg").equals("ES256") || !header.getString("url").equals(url)) return problem(400, "malformed");
        if (!nonces.remove(header.getString("nonce")) || badNonces-- > 0) return problem(400, "badNonce");
        boolean newAccount = path.equals("new-account");
        if (header.has("jwk") != newAccount || header.has("kid") == newAccount) return problem(400, "malformed");
        String accountUrl = newAccount ? null : header.getString("kid");
        JSONObject jwk = newAccount ? header.getJSONObject("jwk") : accountKeys.get(accountUrl);
        if (jwk == null) return problem(400, "accountDoesNotExist");
        Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
        signature.initVerify(toKey(jwk));
        signature.update((signed.getString("protected") + "." + signed.getString("payload")).getBytes(StandardCharsets.US_ASCII));
        if (!signature.verify(URL_DECODER.decode(signed.getString("signature")))) return problem(400, "malformed");
        String payload = new String(URL_DECODER.decode(signed.getString("payload")), StandardCharsets.UTF_8);

        if (newAccount) {
            if (!new JSONObject(payload).getBoolean("termsOfServiceAgreed")) return problem(403, "userActionRequired");
            for (Map.Entry<String, JSONObject> known : accountKeys.entrySet()) {
                if (known.getValue().similar(jwk)) return answer(200, "{}", "Location", known.getKey());
            }
            String location = ACME + "account/" + ++accounts;
            accountKeys.put(location, jwk);
            return answer(201, "{}", "Location", location);
        }
        boolean reading = path.startsWith("authorization/") || path.startsWith("order/") || path.startsWith("certificate/");
        if (reading != payload.isEmpty()) return problem(400, "malformed");
        if (path.equals("new-order")) return newOrder(new JSONObject(payload));
        if (path.startsWith("authorization/")) {
            JSONObject authorization = authorizations.get(url);
            //takes a moment, as in reality
            if (authorization.has("result") && validationPolls++ > 0) {
                authorization.put("status", authorization.getString("result"));
            }
            return answer(200, authorization.toString(), "Retry-After", "3");
        }
        if (path.startsWith("challenge/")) {
            if (!payload.equals("{}")) return problem(400, "malformed");
            boolean byPort = url.endsWith("/port");
            JSONObject authorization = authorizations.get(url.replace("challenge/", "authorization/").replace("/port", ""));
            String host = authorization.getJSONObject("identifier").getString("value");
            JSONObject challenge = authorization.getJSONArray("challenges").getJSONObject(byPort ? 2 : 1);
            String expected = digest(challenge.getString("token") + "." + digest("{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" +
                    jwk.getString("x") + "\",\"y\":\"" + jwk.getString("y") + "\"}"));
            validatedBy = challenge.getString("type");
            String problem = byPort ? checkPort(host, URL_DECODER.decode(expected)) :
                    expected.equals(lookUp("_acme-challenge." + host)) ||
                            cloudflare.contents("TXT", "_acme-challenge." + host).contains("\"" + expected + "\"") ? null : "Incorrect TXT record";
            boolean valid = problem == null;
            if (!valid) challenge.put("error", new JSONObject().put("type", ERROR + "unauthorized").put("detail", problem));
            authorization.put("result", valid ? "valid" : "invalid");
            validationPolls = 0;
            return answer(200, challenge.toString());
        }
        if (path.startsWith("order/")) {
            JSONObject order = orders.get(url);
            if (order == null) return problem(404, "malformed");
            refresh(order);
            if (order.getString("status").equals("processing") && processingPolls-- <= 0) order.put("status", "valid");
            return answer(200, order.toString());
        }
        if (path.startsWith("finalize/")) {
            JSONObject order = orders.get(url.replace("finalize/", "order/"));
            refresh(order);
            if (!order.getString("status").equals("ready")) return problem(403, "orderNotReady");
            TestAuthority.Request request = new TestAuthority.Request(URL_DECODER.decode(new JSONObject(payload).getString("csr")));
            String host = order.getJSONArray("identifiers").getJSONObject(0).getString("value");
            if (!request.names.equals(List.of(host))) return problem(400, "badCSR");
            X509Certificate certificate = authority.issue(request.publicKey, host, now.minusSeconds(3600),
                    now.plusSeconds(certificateDays * 86_400));
            issued.add(certificate);
            String certificateUrl = url.replace("finalize/", "certificate/");
            certificates.put(certificateUrl, authority.toPemChain(certificate));
            order.put("certificate", certificateUrl);
            order.put("status", "processing");
            return answer(200, order.toString(), "Retry-After", "1");
        }
        if (path.startsWith("certificate/")) return answer(200, certificates.get(url));
        throw new AssertionError("Unexpected address: " + url);
    }

    /** RFC 8737, as strict as Let's Encrypt. */
    private @Nullable String checkPort(String host, byte[] digest) {
        if (port443 == null) return "Connection refused";
        try {
            X509Certificate certificate = port443.connect(host);
            certificate.verify(certificate.getPublicKey());//self-signed
            if (!certificate.getSubjectX500Principal().equals(certificate.getIssuerX500Principal())) return "issuer";
            if (!List.of(List.of(2, host)).equals(List.copyOf(certificate.getSubjectAlternativeNames()))) return "names";
            String extension = "1.3.6.1.5.5.7.1.31";
            if (!certificate.getCriticalExtensionOIDs().contains(extension)) return "not critical";
            ByteBuffer expected = ByteBuffer.allocate(36).put(new byte[]{4, 34, 4, 32}).put(digest);
            return Arrays.equals(expected.array(), certificate.getExtensionValue(extension)) ? null : "digest";
        } catch (Exception e) {
            return e.toString();
        }
    }

    private Response newOrder(JSONObject payload) {
        if (orderProblem != null) return problem(orderProblem.equals("rateLimited") ? 429 : 400, orderProblem, "Retry-After", "10800");
        if (payload.has("replaces")) {
            if (replaced.contains(payload.getString("replaces"))) return problem(409, "alreadyReplaced");
            replaced.add(payload.getString("replaces"));
        }
        int number = ++counter;
        JSONObject identifier = payload.getJSONArray("identifiers").getJSONObject(0);
        authorizations.put(ACME + "authorization/" + number, new JSONObject().put("identifier", identifier)
                .put("status", "pending").put("challenges", new JSONArray()
                        .put(new JSONObject().put("type", "http-01").put("url", "https://wrong.test/").put("token", "wrong"))
                        .put(new JSONObject().put("type", "dns-01").put("url", ACME + "challenge/" + number)
                                .put("token", "token-" + number))
                        .put(new JSONObject().put("type", "tls-alpn-01").put("url", ACME + "challenge/" + number + "/port")
                                .put("token", "port-token-" + number))));
        JSONObject order = new JSONObject().put("status", "pending").put("identifiers", new JSONArray().put(identifier))
                .put("authorizations", new JSONArray().put(ACME + "authorization/" + number))
                .put("finalize", ACME + "finalize/" + number);
        orders.put(ACME + "order/" + number, order);
        return answer(201, order.toString(), "Location", ACME + "order/" + number);
    }

    private void refresh(JSONObject order) {
        if (!order.getString("status").equals("pending")) return;
        String status = authorizations.get(order.getJSONArray("authorizations").getString(0)).getString("status");
        if (status.equals("valid")) order.put("status", "ready");
        if (status.equals("invalid")) order.put("status", "invalid");
    }

    private static String digest(String text) throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
    }

    private static PublicKey toKey(JSONObject jwk) throws Exception {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        byte[] x = URL_DECODER.decode(jwk.getString("x")), y = URL_DECODER.decode(jwk.getString("y"));
        if (x.length != 32 || y.length != 32) throw new AssertionError("Wrong length");
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(
                new ECPoint(new BigInteger(1, x), new BigInteger(1, y)), parameters.getParameterSpec(ECParameterSpec.class)));
    }
}
