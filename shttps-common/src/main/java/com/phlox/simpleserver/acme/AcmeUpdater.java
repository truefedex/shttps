package com.phlox.simpleserver.acme;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.tls.IssuedCertificate;
import com.phlox.simpleserver.tls.ServerCertificate;

import org.jetbrains.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Obtains a certificate from Let's Encrypt and renews it in time, while the server runs.
 * <p>
 * Good for one run, like the updater of the domain name. What must not be forgotten between two runs
 * is in the config: the authority allows five certificates a week and five failures an hour, and
 * nearly every change of the settings restarts the server.
 */
public final class AcmeUpdater {
    public static final String LETS_ENCRYPT_DIRECTORY = "https://acme-v02.api.letsencrypt.org/directory";

    /** Whom the updater tells. Called without any locks, on the thread of the updater. */
    public interface Host {
        void onStatusChanged();
        /** The server has to look again which certificate to use. */
        void onCertificateChanged();
        /** See {@link com.phlox.server.SimpleHttpServer#answerProtocol}. */
        @Nullable Closeable answerProtocol(String protocol, KeyStore keyStore, String keyPassword)
                throws GeneralSecurityException;
    }

    interface Clock {
        long wallMillis();
        void sleep(long millis) throws InterruptedException;
    }

    static final long CHECK_INTERVAL_MS = 12 * 60 * 60_000L;
    /** How long to go on with the last answer when the authority cannot be asked about the renewal. */
    static final long RENEWAL_INFO_RETRY_MS = 60 * 60_000L;
    /** As Let's Encrypt asks for; the connection to the internet is another matter. */
    private static final long[] RETRY_MS = {60_000L, 10 * 60_000L, 100 * 60_000L, 24 * 60 * 60_000L};
    private static final long[] CONNECTION_RETRY_MS = {60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L};
    private static final long MIN_RATE_LIMIT_MS = 60 * 60_000L;
    /** Anything later in the state comes from a clock that was wrong. */
    private static final long MAX_AHEAD_MS = 8 * 24 * 60 * 60_000L;
    private static final long NETWORK_SETTLE_MS = 5_000L;
    private static final long SHORT_LIVED_MS = 10 * 24 * 60 * 60_000L;

    /** Two at once - the old one of a restart and the new one - would overwrite each other's record. */
    private static final Object ISSUE_LOCK = new Object();

    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());
    private final SHTTPSConfig config;
    private final Host host;
    private final AcmeHttp http;
    private final Clock clock;
    private final String userAgent;
    /** Null for the tests, which run the cycles themselves. */
    private final @Nullable ScheduledThreadPoolExecutor executor;

    private volatile boolean stopped = false;
    private volatile AcmeStatus status = new AcmeStatus(null, null, null, 0, 0, 0, false);

    //the rest is guarded by "this"
    private @Nullable ScheduledFuture<?> next;
    /** Counts the calls from outside, for a running cycle to notice one. */
    private int wakeUps = 0;
    private boolean forced = false;
    //only touched by the cycles, which never run at the same time
    private int connectionFailures = 0;
    /** The key is only looked at once per run: on Android that means decrypting it. */
    private boolean keyChecked = false;
    private boolean expiryReported = false;

    public AcmeUpdater(SHTTPSConfig config, Host host, String version) {
        this(config, host, version, new AcmeHttp.Default(), new Clock() {
            @Override public long wallMillis() { return System.currentTimeMillis(); }
            @Override public void sleep(long millis) throws InterruptedException { Thread.sleep(millis); }
        }, createExecutor());
    }

    AcmeUpdater(SHTTPSConfig config, Host host, String version, AcmeHttp http, Clock clock,
                @Nullable ScheduledThreadPoolExecutor executor) {
        this.config = config;
        this.host = host;
        this.userAgent = "Phlox SHTTPS/" + version;
        this.http = http;
        this.clock = clock;
        this.executor = executor;
    }

    private static ScheduledThreadPoolExecutor createExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "acme");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /** @param delayMs what the rest of the server needs to become reachable from outside */
    public void start(long delayMs) {
        wakeUp(delayMs);
    }

    private DomainProof createProof(String name, long now) {
        switch (AcmeValidation.of(config)) {
            case PORT_443: return new PortProof(name, host, Instant.ofEpochMilli(now));
            case CNAME: return DnsTxtRecord.ofAlias(config, http, userAgent);
            default: return DnsTxtRecord.of(config, http, userAgent);
        }
    }

    /** Does not wait for a run in progress; that ends at its next step. */
    public synchronized void stop() {
        stopped = true;
        if (executor != null) executor.shutdownNow();
    }

    public AcmeStatus getStatus() {
        return status;
    }

    /** Gets a new certificate even if the one there is is still good, and in spite of earlier failures. */
    public void renewNow() {
        synchronized (this) {
            forced = true;
        }
        wakeUp(0);
    }

    /** What has failed for want of a connection may work now. */
    public void onNetworkChanged() {
        if (status.error == AcmeError.NO_CONNECTION) wakeUp(NETWORK_SETTLE_MS);
    }

    /** For a device that sleeps, during which timers stand still. Cheap when nothing is due. */
    public void checkNow() {
        wakeUp(0);
    }

    private synchronized void wakeUp(long delayMs) {
        wakeUps++;
        schedule(delayMs);
    }

    private synchronized void schedule(long delayMs) {
        if (stopped || executor == null) return;
        if (next != null) next.cancel(false);
        try {
            next = executor.schedule(this::runScheduled, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            //stopped a moment ago
        }
    }

    private void runScheduled() {
        int wakeUpsBefore;
        synchronized (this) {
            wakeUpsBefore = wakeUps;
        }
        long delay = CHECK_INTERVAL_MS;
        try {
            delay = runCycle();
        } catch (InterruptedException e) {
            return;//stopped
        } catch (Throwable t) {
            //only the type: the message of an exception may contain a URL and with it the token
            logger.e("ACME: unexpected failure: " + t.getClass().getName());
        }
        synchronized (this) {
            if (wakeUps == wakeUpsBefore) schedule(delay);
        }
    }

    /** Looks whether a certificate is needed and gets it. Returns when to do so again. */
    long runCycle() throws InterruptedException {
        boolean force;
        synchronized (this) {
            force = forced;
            forced = false;
        }
        long now = clock.wallMillis();
        String directory = config.getAcmeDirectory();
        String name = config.getExternalHost();
        State state = State.load(config, directory + "|" + name, now);

        IssuedCertificate stored = keyChecked ? IssuedCertificate.peek(config) : IssuedCertificate.load(config);
        keyChecked = true;
        if (stored != null && stored.isExpired(Instant.ofEpochMilli(now)) && !expiryReported) {
            //the server has to stop using it
            expiryReported = true;
            host.onCertificateChanged();
        }
        //one for another name or of the test environment is no reason to wait
        IssuedCertificate current = stored != null && directory.equals(stored.directory) &&
                ServerCertificate.covers(stored.getCertificate(), name) ? stored : null;

        if (AcmeSettings.load(config).check(config) != null) {
            report(null, AcmeError.NOT_CONFIGURED, null, 0, current, state);
            return CHECK_INTERVAL_MS;
        }
        if (current != null) updateRenewalTime(state, current.getCertificate(), directory, now);
        if (current != null && now < state.renewAt && !force) {
            if (state.failures > 0) {
                state.clearFailure();
                store(state);
            }
            connectionFailures = 0;
            report(null, null, null, 0, current, state);
            return Math.max(1000L, Math.min(state.renewAt - now, CHECK_INTERVAL_MS));
        }
        if (!force && now < state.nextAttemptAt) {
            report(null, state.error, state.detail, state.nextAttemptAt, current, state);
            return Math.min(state.nextAttemptAt - now, CHECK_INTERVAL_MS);
        }

        AcmeError error;
        String detail = null;
        String logged;
        long delay;
        try {
            IssuedCertificate issued;
            synchronized (ISSUE_LOCK) {
                checkActive();
                logger.i("ACME: requesting a certificate for " + name);
                IssuedCertificate old = current;
                issued = new AcmeIssuer(config, http, userAgent, directory, new AcmeIssuer.Progress() {
                    @Override
                    public void onStep(AcmeStatus.Step step) throws InterruptedException {
                        checkActive();
                        report(step, null, null, 0, old, state);
                    }

                    @Override
                    public void sleep(long millis) throws InterruptedException {
                        checkActive();
                        clock.sleep(millis);
                        checkActive();
                    }
                }).issue(name, createProof(name, now), current == null ? null : current.getCertificate(),
                        state.error == AcmeError.VALIDATION_FAILED);
                synchronized (this) {
                    //otherwise the next run collects it
                    checkActive();
                    try {
                        issued.store(config);
                    } catch (IOException e) {
                        //nothing to do with the connection
                        throw new AcmeException(AcmeError.INTERNAL, e.getMessage());
                    }
                    config.setAcmePending(null);
                    state.clearFailure();
                    state.renewAt = 0;
                    state.renewalInfoAt = 0;
                    state.save(config);
                }
            }
            connectionFailures = 0;
            expiryReported = false;
            X509Certificate certificate = issued.getCertificate();
            logger.i("ACME: new certificate for " + name + ", valid until " + certificate.getNotAfter());
            updateRenewalTime(state, certificate, directory, now);
            host.onCertificateChanged();
            report(null, null, null, 0, issued, state);
            return CHECK_INTERVAL_MS;
        } catch (AcmeException e) {
            error = e.error;
            detail = e.detail;
            logged = e.getMessage();
            delay = Math.max(e.retryAfterMs, RETRY_MS[Math.min(state.failures, RETRY_MS.length - 1)]);
            if (error == AcmeError.RATE_LIMITED) delay = Math.max(delay, MIN_RATE_LIMIT_MS);
        } catch (IOException e) {
            //without the message, which may contain a URL and with it the token
            logger.w("ACME: no connection: " + e.getClass().getName());
            delay = CONNECTION_RETRY_MS[Math.min(connectionFailures++, CONNECTION_RETRY_MS.length - 1)];
            report(null, AcmeError.NO_CONNECTION, null, clock.wallMillis() + delay, current, state);
            return delay;
        } catch (GeneralSecurityException | RuntimeException e) {
            error = AcmeError.INTERNAL;
            logged = e.getClass().getName();
            delay = RETRY_MS[Math.min(state.failures, RETRY_MS.length - 1)];
        }
        logger.w("ACME: no certificate: " + error + (logged == null ? "" : ", " + logged) +
                "; next attempt in " + delay / 60_000 + " min");
        connectionFailures = 0;
        state.failures++;
        state.error = error;
        state.detail = detail;
        state.nextAttemptAt = clock.wallMillis() + delay;
        store(state);
        report(null, error, detail, state.nextAttemptAt, current, state);
        //with a certificate that is still good it was an attempt the user has asked for
        return current != null && now < state.renewAt ? CHECK_INTERVAL_MS : Math.min(delay, CHECK_INTERVAL_MS);
    }

    /**
     * The authority says when it wants a certificate renewed, which may be early if it has to revoke
     * some. Without an answer it is when a third of the time is left.
     */
    private void updateRenewalTime(State state, X509Certificate certificate, String directory, long now)
            throws InterruptedException {
        String serial = certificate.getSerialNumber().toString(16);
        long end = certificate.getNotAfter().getTime();
        if (!serial.equals(state.serial) || state.renewAt == 0) {
            long lifetime = end - certificate.getNotBefore().getTime();
            state.serial = serial;
            state.renewAt = end - lifetime / (lifetime < SHORT_LIVED_MS ? 2 : 3);
            state.renewalInfoAt = 0;
        }
        if (now < state.renewalInfoAt) return;
        state.renewalInfoAt = now + RENEWAL_INFO_RETRY_MS;
        String id = AcmeIssuer.getCertificateId(certificate);
        try {
            //not signed, so any key will do
            AcmeHttp.Response response = id == null ? null :
                    new AcmeClient(http, directory, null, userAgent).getRenewalInfo(id);
            JSONObject window = response == null ? null : AcmeClient.parse(response).optJSONObject("suggestedWindow");
            if (window != null) {
                long from = Instant.parse(window.optString("start")).toEpochMilli();
                long to = Instant.parse(window.optString("end")).toEpochMilli();
                //one moment is chosen at random and kept, unless they have changed their mind
                if (from < to && (state.renewAt < from || state.renewAt > to)) {
                    state.renewAt = ThreadLocalRandom.current().nextLong(from, to);
                }
            }
            state.renewAt = Math.min(state.renewAt, end);
            state.renewalInfoAt = now + CHECK_INTERVAL_MS;
        } catch (IOException | AcmeException | RuntimeException e) {
            logger.w("ACME: no information about the renewal: " + e.getClass().getName());
        }
        checkActive();
        store(state);
    }

    private void checkActive() throws InterruptedException {
        if (stopped) throw new InterruptedException();
    }

    private synchronized void store(State state) {
        if (!stopped) state.save(config);
    }

    private void report(@Nullable AcmeStatus.Step step, @Nullable AcmeError error, @Nullable String detail,
                        long nextAttemptAt, @Nullable IssuedCertificate current, State state) {
        long validUntil = 0;
        boolean urgent = false;
        if (current != null) {
            X509Certificate certificate = current.getCertificate();
            validUntil = certificate.getNotAfter().getTime();
            long lifetime = validUntil - certificate.getNotBefore().getTime();
            urgent = error != null && clock.wallMillis() > validUntil - lifetime / 6;
        }
        synchronized (this) {
            if (stopped) return;
            status = new AcmeStatus(step, error, detail, nextAttemptAt, current == null ? 0 : state.renewAt,
                    validUntil, urgent);
        }
        host.onStatusChanged();
    }

    /** Survives a restart, but only counts for the same name at the same authority. */
    static final class State {
        private final String key;
        int failures;
        @Nullable AcmeError error;
        @Nullable String detail;
        long nextAttemptAt;
        /** Of the certificate {@link #renewAt} is about. */
        String serial = "";
        long renewAt;
        /** When to ask the authority again whether that is still right. */
        long renewalInfoAt;

        private State(String key) {
            this.key = key;
        }

        void clearFailure() {
            failures = 0;
            error = null;
            detail = null;
            nextAttemptAt = 0;
        }

        static State load(SHTTPSConfig config, String key, long now) {
            State state = new State(key);
            String text = config.getAcmeState();
            if (text.isEmpty()) return state;
            try {
                JSONObject json = new JSONObject(text);
                if (!key.equals(json.optString("for"))) return state;
                state.failures = json.optInt("failures");
                String error = json.optString("error");
                state.error = error.isEmpty() ? null : AcmeError.valueOf(error);
                String detail = json.optString("detail");
                state.detail = detail.isEmpty() ? null : detail;
                state.nextAttemptAt = json.optLong("next");
                state.serial = json.optString("serial");
                state.renewAt = json.optLong("renew");
                state.renewalInfoAt = json.optLong("ask");
            } catch (JSONException | IllegalArgumentException e) {
                return new State(key);
            }
            if (state.nextAttemptAt > now + MAX_AHEAD_MS) state.nextAttemptAt = 0;
            if (state.renewalInfoAt > now + MAX_AHEAD_MS) state.renewalInfoAt = 0;
            return state;
        }

        void save(SHTTPSConfig config) {
            try {
                config.setAcmeState(new JSONObject().put("for", key).put("failures", failures)
                        .put("error", error == null ? "" : error.name()).put("detail", detail == null ? "" : detail)
                        .put("next", nextAttemptAt).put("serial", serial).put("renew", renewAt)
                        .put("ask", renewalInfoAt).toString());
            } catch (JSONException e) {
                logger().e("ACME: the state could not be stored", e);
            }
        }

        private static SHTTPSLoggerProxy.Logger logger() {
            return SHTTPSLoggerProxy.getLogger(AcmeUpdater.class);
        }
    }
}
