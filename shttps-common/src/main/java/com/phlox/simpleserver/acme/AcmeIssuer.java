package com.phlox.simpleserver.acme;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.tls.CertificateRequest;
import com.phlox.simpleserver.tls.EcKeys;
import com.phlox.simpleserver.tls.IssuedCertificate;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gets one certificate: places an order, proves that the name is the user's, and collects the
 * result.
 * <p>
 * The authority counts what it issues, so an order that has got as far as that is written down, and
 * the next run - after a restart, or a connection that failed at the wrong moment - goes on with it.
 */
final class AcmeIssuer {
    /** All methods throw if the server has been stopped, and so end the run. */
    interface Progress {
        void onStep(AcmeStatus.Step step) throws InterruptedException;
        void sleep(long millis) throws InterruptedException;
    }

    private static final long MIN_POLL_MS = 3_000L;
    private static final long MAX_POLL_MS = 30_000L;
    private static final int MAX_POLLS = 40;
    private static final Pattern PEM_CERTIFICATE = Pattern.compile(
            "-----BEGIN CERTIFICATE-----([^-]*)-----END CERTIFICATE-----");

    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());
    private final SHTTPSConfig config;
    private final AcmeHttp http;
    private final String userAgent;
    private final String directory;
    private final Progress progress;

    AcmeIssuer(SHTTPSConfig config, AcmeHttp http, String userAgent, String directory, Progress progress) {
        this.config = config;
        this.http = http;
        this.userAgent = userAgent;
        this.directory = directory;
        this.progress = progress;
    }

    /**
     * @param replaced     the certificate this one is to take the place of, or null
     * @param failedBefore whether the last validation has failed
     */
    IssuedCertificate issue(String host, DomainProof proof, @Nullable X509Certificate replaced, boolean failedBefore)
            throws IOException, AcmeException, GeneralSecurityException, InterruptedException {
        progress.onStep(AcmeStatus.Step.CONNECTING);
        AcmeAccountKey accountKey = provideAccountKey();
        AcmeClient client = new AcmeClient(http, directory, accountKey, userAgent);
        client.login();

        PendingOrder pending = PendingOrder.load(config, directory, host);
        if (pending != null) {
            IssuedCertificate certificate = resume(client, pending);
            if (certificate != null) return certificate;
        }

        AcmeHttp.Response response = placeOrder(client, host, replaced);
        String orderUrl = AcmeClient.getLocation(response);
        JSONObject order = AcmeClient.parse(response);
        JSONArray authorizations = order.optJSONArray("authorizations");
        for (int i = 0; authorizations != null && i < authorizations.length(); i++) {
            authorize(client, accountKey, authorizations.optString(i), proof, proof.getDelayMs(failedBefore));
        }

        KeyPair keys = EcKeys.generate();
        pending = new PendingOrder(orderUrl, keys.getPrivate(), CertificateRequest.create(host, keys));
        progress.onStep(AcmeStatus.Step.ISSUING);
        pending.store(config, directory, host);
        return complete(client, pending, order);
    }

    private AcmeAccountKey provideAccountKey() throws GeneralSecurityException, AcmeException {
        AcmeAccountKey stored = AcmeAccountKey.decode(config.getAcmeAccountKey());
        if (stored != null) return stored;
        AcmeAccountKey created = AcmeAccountKey.generate();
        String encoded = created.encode();
        config.setAcmeAccountKey(encoded);
        //encrypting it may fail on Android, and then every attempt would create another account
        if (!encoded.equals(config.getAcmeAccountKey())) {
            throw new AcmeException(AcmeError.INTERNAL, "The account key could not be stored");
        }
        return created;
    }

    /** @return null if nothing has come of the order, and a new one is needed */
    private @Nullable IssuedCertificate resume(AcmeClient client, PendingOrder pending)
            throws IOException, AcmeException, GeneralSecurityException, InterruptedException {
        logger.i("ACME: going on with the previous order");
        progress.onStep(AcmeStatus.Step.ISSUING);
        try {
            JSONObject order = AcmeClient.parse(client.fetch(pending.url));
            String status = order.optString("status");
            if (!status.equals("pending") && !status.equals("invalid")) return complete(client, pending, order);
        } catch (AcmeException e) {
            //the certificate may be there already, and there are only five a week
            if (!e.isDefinitive()) throw e;
            logger.w("ACME: the previous order is of no use any more: " + e.getMessage());
        }
        config.setAcmePending(null);
        return null;
    }

    private AcmeHttp.Response placeOrder(AcmeClient client, String host, @Nullable X509Certificate replaced)
            throws IOException, AcmeException, GeneralSecurityException {
        try {
            JSONObject order = new JSONObject().put("identifiers",
                    new JSONArray().put(new JSONObject().put("type", "dns").put("value", host)));
            String replacedId = replaced == null || client.find("renewalInfo") == null ? null :
                    getCertificateId(replaced);
            if (replacedId != null) {
                //renewals announced this way do not count towards the limits
                try {
                    return client.newOrder(new JSONObject(order.toString()).put("replaces", replacedId));
                } catch (AcmeException e) {
                    if (e.error == AcmeError.RATE_LIMITED) throw e;
                    //unknown there or replaced already, which is no reason to do without
                    logger.w("ACME: not accepted as a renewal: " + e.getMessage());
                }
            }
            return client.newOrder(order);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void authorize(AcmeClient client, AcmeAccountKey accountKey, String url, DomainProof proof,
                           long delayMs) throws IOException, AcmeException, GeneralSecurityException, InterruptedException {
        JSONObject authorization = AcmeClient.parse(client.fetch(url));
        if (authorization.optString("status").equals("valid")) return;//it remembers for a while
        JSONObject challenge = findChallenge(authorization, proof.getType());
        if (challenge == null) {
            throw new AcmeException(AcmeError.AUTHORITY_FAILURE, "Not offered: " + proof.getType());
        }
        byte[] digest = accountKey.getProof(challenge.optString("token"));
        try {
            proof.publish(digest);
            if (delayMs > 0) {
                progress.onStep(AcmeStatus.Step.WAITING_FOR_DNS);
                //not looked up meanwhile: a resolver that has once answered "no such record" goes
                //on saying so for a while
                progress.sleep(delayMs);
            }
            progress.onStep(AcmeStatus.Step.VALIDATING);
            AcmeHttp.Response response = client.post(challenge.optString("url"), "{}");
            for (int i = 0; i < MAX_POLLS; i++) {
                progress.sleep(getPollDelay(response));
                response = client.fetch(url);
                authorization = AcmeClient.parse(response);
                String status = authorization.optString("status");
                if (status.equals("valid")) return;
                if (!status.equals("pending")) {
                    challenge = findChallenge(authorization, proof.getType());
                    throw AcmeClient.toException(challenge == null ? null : challenge.optJSONObject("error"), true, 0);
                }
            }
            throw new AcmeException(AcmeError.VALIDATION_FAILED, null);
        } finally {
            try {
                proof.withdraw(digest);
            } catch (IOException | AcmeException e) {
                //it does no harm, and the next one replaces it. Not the message, it may contain the token
                logger.w("ACME: the proof could not be removed: " + e.getClass().getName());
            }
        }
    }

    private static @Nullable JSONObject findChallenge(JSONObject authorization, String type) {
        JSONArray challenges = authorization.optJSONArray("challenges");
        for (int i = 0; challenges != null && i < challenges.length(); i++) {
            JSONObject challenge = challenges.optJSONObject(i);
            if (challenge != null && challenge.optString("type").equals(type)) return challenge;
        }
        return null;
    }

    private IssuedCertificate complete(AcmeClient client, PendingOrder pending, JSONObject order)
            throws IOException, AcmeException, GeneralSecurityException, InterruptedException {
        boolean finalized = false;
        for (int i = 0; i < MAX_POLLS; i++) {
            AcmeHttp.Response response;
            String status = order.optString("status");
            if (status.equals("valid")) {
                return download(client, order.optString("certificate"), pending);
            } else if (status.equals("ready") && !finalized) {
                finalized = true;
                response = client.post(order.optString("finalize"),
                        "{\"csr\":\"" + AcmeAccountKey.base64Url(pending.request) + "\"}");
            } else if (status.equals("invalid")) {
                config.setAcmePending(null);
                throw AcmeClient.toException(order.optJSONObject("error"), false, 0);
            } else {
                response = client.fetch(pending.url);
            }
            order = AcmeClient.parse(response);
            status = order.optString("status");
            boolean next = status.equals("valid") || status.equals("invalid") || status.equals("ready") && !finalized;
            if (!next) progress.sleep(getPollDelay(response));
        }
        //written down, so the next run asks again
        throw new AcmeException(AcmeError.AUTHORITY_FAILURE, "Still not issued");
    }

    private IssuedCertificate download(AcmeClient client, String url, PendingOrder pending)
            throws IOException, AcmeException, GeneralSecurityException {
        List<X509Certificate> chain = parseChain(client.fetch(url).body);
        if (chain.isEmpty() || !EcKeys.isPair(chain.get(0).getPublicKey(), pending.privateKey)) {
            config.setAcmePending(null);
            throw new AcmeException(AcmeError.AUTHORITY_FAILURE, "Not the certificate that was ordered");
        }
        return new IssuedCertificate(chain, pending.privateKey, directory);
    }

    /**
     * One by one, because Android stops reading at the empty line there may be between two of them,
     * and a server without the second one is trusted by few clients.
     */
    static List<X509Certificate> parseChain(String pem) throws GeneralSecurityException {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        List<X509Certificate> chain = new ArrayList<>();
        Matcher matcher = PEM_CERTIFICATE.matcher(pem);
        while (matcher.find()) {
            byte[] encoded;
            try {
                encoded = Base64.getMimeDecoder().decode(matcher.group(1));
            } catch (IllegalArgumentException e) {
                throw new CertificateException(e);
            }
            chain.add((X509Certificate) factory.generateCertificate(new ByteArrayInputStream(encoded)));
        }
        return chain;
    }

    private static long getPollDelay(AcmeHttp.Response response) {
        return Math.max(MIN_POLL_MS, Math.min(MAX_POLL_MS, response.getRetryAfter()));
    }

    /**
     * How the authority calls a certificate when it is asked about its renewal (RFC 9773): the
     * identifier of the key that signed it and its serial number.
     *
     * @return null if the certificate does not name that key
     */
    static @Nullable String getCertificateId(X509Certificate certificate) {
        byte[] extension = certificate.getExtensionValue("2.5.29.35");
        //an octet string with a sequence that starts with the identifier, tagged [0]; all shorter
        //than the 128 bytes from which on a length takes more than one byte
        if (extension == null || extension.length < 6 || extension[4] != (byte) 0x80) return null;
        int end = 6 + extension[5];
        if (extension[5] <= 0 || end > extension.length) return null;
        return AcmeAccountKey.base64Url(Arrays.copyOfRange(extension, 6, end)) + "." +
                AcmeAccountKey.base64Url(certificate.getSerialNumber().toByteArray());
    }

    /** An order whose certificate is only waiting to be collected. */
    static final class PendingOrder {
        final String url;
        final PrivateKey privateKey;
        final byte[] request;

        PendingOrder(String url, PrivateKey privateKey, byte[] request) {
            this.url = url;
            this.privateKey = privateKey;
            this.request = request;
        }

        static @Nullable PendingOrder load(SHTTPSConfig config, String directory, String host) {
            String text = config.getAcmePending();
            if (text == null || text.isEmpty()) return null;
            try {
                JSONObject json = new JSONObject(text);
                if (!directory.equals(json.optString("directory")) || !host.equals(json.optString("host"))) return null;
                PrivateKey key = IssuedCertificate.decodeKey(json.optString("key"));
                return key == null ? null : new PendingOrder(json.getString("order"), key,
                        Base64.getDecoder().decode(json.getString("request")));
            } catch (JSONException | IllegalArgumentException e) {
                return null;
            }
        }

        void store(SHTTPSConfig config, String directory, String host) throws AcmeException {
            Base64.Encoder encoder = Base64.getEncoder();
            String text;
            try {
                text = new JSONObject().put("directory", directory).put("host", host).put("order", url)
                        .put("key", encoder.encodeToString(privateKey.getEncoded()))
                        .put("request", encoder.encodeToString(request)).toString();
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            config.setAcmePending(text);
            if (!text.equals(config.getAcmePending())) {
                throw new AcmeException(AcmeError.INTERNAL, "The key could not be stored");
            }
        }
    }
}
