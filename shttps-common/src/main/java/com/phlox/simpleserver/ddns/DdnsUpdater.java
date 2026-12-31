package com.phlox.simpleserver.ddns;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the DNS record of the server pointed at the address the server is reachable by. It looks at
 * the external address from time to time and talks to the provider only when that has changed:
 * providers block clients that keep sending what they know already.
 * <p>
 * Good for one run. {@link #stop()} does not wait for a request in flight - it is called with the
 * application locked - but nothing such a request comes back with is stored or reported any more.
 */
public final class DdnsUpdater {
    /** What the updater needs to know about the device, and whom it tells. */
    public interface Host {
        /** Whether the name may be pointed at the network the device is on right now. */
        boolean isNetworkSuitable();

        /** Called without any locks, on the thread of the updater. */
        void onStatusChanged();
    }

    static final long CHECK_INTERVAL_MS = 10 * 60_000L;
    /** The record may have been changed or have expired on the other side in the meantime. */
    static final long REFRESH_INTERVAL_MS = 25 * 24 * 60 * 60_000L;
    /** A network that has just come up is often not usable yet. */
    static final long NETWORK_SETTLE_MS = 3_000L;
    private static final long[] CONNECTION_RETRY_MS = {60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L};

    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());
    private final SHTTPSConfig config;
    private final Host host;
    private final DdnsHttp http;
    private final Clock clock;
    private final String version;
    /** Null for the tests, which run the cycles themselves. */
    private final @Nullable ScheduledThreadPoolExecutor executor;

    private volatile boolean stopped = false;
    private volatile DdnsStatus status;

    //the rest is guarded by "this"
    private @Nullable ScheduledFuture<?> next;
    /** Counts the calls from outside, for a running cycle to notice one. */
    private int wakeUps = 0;
    private boolean forced = false;
    private boolean networkChanged = false;
    //only touched by the cycles, which never run at the same time
    private int connectionFailures = 0;
    private long providerBlockedUntil = 0;
    private @Nullable DdnsError providerError = null;

    /** The time of day for what is stored, and one that never jumps for waiting. */
    interface Clock {
        long wallMillis();
        long steadyMillis();
    }

    public DdnsUpdater(SHTTPSConfig config, Host host, String version) {
        this(config, host, version, new DdnsHttp.Default(), new Clock() {
            @Override public long wallMillis() { return System.currentTimeMillis(); }
            @Override public long steadyMillis() { return System.nanoTime() / 1_000_000L; }
        }, createExecutor());
    }

    DdnsUpdater(SHTTPSConfig config, Host host, String version, DdnsHttp http, Clock clock,
                @Nullable ScheduledThreadPoolExecutor executor) {
        this.config = config;
        this.host = host;
        this.version = version;
        this.http = http;
        this.clock = clock;
        this.executor = executor;
        State state = State.load(config, DdnsRequest.of(config).getStateKey());
        this.status = new DdnsStatus(state.address, state.updatedAt, null, false);
    }

    private static ScheduledThreadPoolExecutor createExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "ddns");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    public void start() {
        wakeUp(0);
    }

    public synchronized void stop() {
        stopped = true;
        if (executor != null) executor.shutdownNow();
    }

    public DdnsStatus getStatus() {
        return status;
    }

    /** Sends an update even if nothing seems to have changed, and in spite of an earlier refusal. */
    public void updateNow() {
        synchronized (this) {
            forced = true;
        }
        wakeUp(0);
    }

    /** The device has switched networks, so the external address may be another one. */
    public void onNetworkChanged() {
        synchronized (this) {
            networkChanged = true;
        }
        wakeUp(NETWORK_SETTLE_MS);
    }

    /**
     * For a device that sleeps: the timer of the updater stands still meanwhile, so something that
     * can wake the device has to call this from time to time.
     */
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
        } catch (Throwable t) {
            //only the type: the message of an exception may contain the URL and with it the token
            logger.e("DDNS update failed: " + t.getClass().getName());
        }
        synchronized (this) {
            //a click or a new network in the meantime has scheduled a cycle of its own
            if (wakeUps == wakeUpsBefore) schedule(delay);
        }
    }

    /** One look at the address and, if there is a reason to, one update. Returns when to do it again. */
    long runCycle() {
        boolean force;
        synchronized (this) {
            force = forced;
            forced = false;
            //how often the previous network has failed says nothing about this one
            if (networkChanged) connectionFailures = 0;
            networkChanged = false;
        }
        DdnsRequest request = DdnsRequest.of(config);
        State state = State.load(config, request.getStateKey());

        DdnsError problem = request.getProblem();
        if (problem != null) {
            report(state, problem, false);
            return CHECK_INTERVAL_MS;
        }
        if (force) {
            providerError = null;
            providerBlockedUntil = 0;
        } else if (providerError != null && providerError.permanent) {
            return CHECK_INTERVAL_MS;
        }
        if (!host.isNetworkSuitable()) {
            report(state, DdnsError.WAITING_FOR_WIFI, false);
            return CHECK_INTERVAL_MS;
        }

        report(state, status.error, true);
        String address;
        try {
            address = new ExternalAddressDetector(http, userAgent(request.provider, false)).detect();
        } catch (IOException e) {
            return connectionFailed(state);
        }

        long age = clock.wallMillis() - state.updatedAt;
        boolean due = !address.equals(state.address) || age < 0 || age > REFRESH_INTERVAL_MS;
        if (!due && !force) {
            connectionFailures = 0;
            providerError = null;
            report(state, null, false);
            return CHECK_INTERVAL_MS;
        }
        long blockedFor = providerBlockedUntil - clock.steadyMillis();
        if (providerError != null && blockedFor > 0) {
            report(state, providerError, false);
            return Math.min(blockedFor, CHECK_INTERVAL_MS);
        }

        DdnsRequest.Outcome outcome;
        try {
            outcome = request.send(http, userAgent(request.provider, true), address);
        } catch (IOException e) {
            return connectionFailed(state);
        }
        connectionFailures = 0;
        providerError = outcome.error;
        if (outcome.error == null) {
            State updated = new State(address, clock.wallMillis());
            if (store(updated, request.getStateKey())) {
                logger.i("DDNS: " + request.host + " now points to " + address);
            }
            report(updated, null, false);
            return CHECK_INTERVAL_MS;
        }
        logger.w("DDNS: " + request.provider.id + " did not update " + request.host + ": " +
                outcome.error + " (" + outcome.detail + ")");
        providerBlockedUntil = clock.steadyMillis() + outcome.delayMs;
        report(state, outcome.error, false);
        return outcome.error.permanent ? CHECK_INTERVAL_MS : Math.min(outcome.delayMs, CHECK_INTERVAL_MS);
    }

    private long connectionFailed(State state) {
        long delay = CONNECTION_RETRY_MS[Math.min(connectionFailures, CONNECTION_RETRY_MS.length - 1)];
        connectionFailures++;
        logger.w("DDNS: no connection, next attempt in " + delay / 1000 + " s");
        report(state, DdnsError.NO_CONNECTION, false);
        return delay;
    }

    private synchronized boolean store(State state, String key) {
        if (stopped) return false;
        state.save(config, key);
        return true;
    }

    private void report(State state, @Nullable DdnsError error, boolean busy) {
        synchronized (this) {
            if (stopped) return;
            status = new DdnsStatus(state.address, state.updatedAt, error, busy);
        }
        host.onStatusChanged();
    }

    /**
     * No-IP asks for "Company NameOfProgram/OSVersion-ReleaseVersion maintainer-contact" and may
     * block clients that do not say who maintains them. Nobody else asks for the contact.
     */
    String userAgent(DdnsProvider provider, boolean toProvider) {
        String os = System.getProperty("os.name", "").replaceAll("[^A-Za-z0-9.]", "");
        String agent = "Phlox SHTTPS/" + (os.isEmpty() ? "" : os + "-") + version;
        return toProvider && provider == DdnsProvider.NOIP ? agent + " " + MAINTAINER_CONTACT : agent;
    }

    private static final String MAINTAINER_CONTACT = "phlox.dev.team@gmail.com";

    /** What the provider was last told. Survives a restart, so that a restart is not an update. */
    static final class State {
        final @Nullable String address;
        final long updatedAt;

        State(@Nullable String address, long updatedAt) {
            this.address = address;
            this.updatedAt = updatedAt;
        }

        static State load(SHTTPSConfig config, String key) {
            String text = config.getDdnsState();
            if (!text.isEmpty()) {
                try {
                    JSONObject json = new JSONObject(text);
                    if (key.equals(json.optString("for"))) {
                        return new State(PublicIPv4.parse(json.optString("ipv4")), json.optLong("updated"));
                    }
                } catch (JSONException ignored) {
                    //as good as none
                }
            }
            return new State(null, 0);
        }

        void save(SHTTPSConfig config, String key) {
            JSONObject json = new JSONObject();
            try {
                json.put("for", key);
                json.put("ipv4", address);
                json.put("updated", updatedAt);
            } catch (JSONException e) {
                return;
            }
            config.setDdnsState(json.toString());
        }
    }
}
