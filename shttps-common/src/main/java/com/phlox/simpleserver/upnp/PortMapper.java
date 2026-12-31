package com.phlox.simpleserver.upnp;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.ddns.PublicIPv4;
import com.phlox.simpleserver.upnp.PortMappingStatus.State;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Keeps one port of the router open for the server, and closes it again at the end.
 * <p>
 * Good for one run. {@link #stop()} does not wait - it is called with the application locked - but
 * hands the closing over to the thread all mappers share. That is also what keeps the order: with a
 * thread each, the old mapper of a restarted server could close what the new one has just opened.
 */
public final class PortMapper {
    /** Some routers take the time for this, so it is not repeated in vain. */
    interface Finder {
        UpnpGateway find() throws IOException;
    }

    /** Closes the port by itself should we not get to it. */
    static final long LEASE_SECONDS = 2 * 60 * 60;
    /** Also how long a router that was restarted, and has forgotten the port, goes without it. */
    static final long CHECK_INTERVAL_MS = 10 * 60_000L;
    private static final long RETRY_MS = 60_000L;
    private static final int QUICK_RETRIES = 3;
    /** A network that has just come up is often not usable yet. */
    private static final long NETWORK_SETTLE_MS = 3_000L;
    private static final long EXIT_TIMEOUT_MS = 2_500L;
    static final String DESCRIPTION = "SHTTPS";

    private static final ScheduledThreadPoolExecutor EXECUTOR = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "upnp");
        thread.setDaemon(true);
        return thread;
    });
    /** Those not stopped yet; the desktop application exits without stopping the server. */
    private static final Set<PortMapper> RUNNING = ConcurrentHashMap.newKeySet();
    static {
        EXECUTOR.setRemoveOnCancelPolicy(true);
        Runtime.getRuntime().addShutdownHook(new Thread(PortMapper::closeAll, "upnp-exit"));
    }

    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());
    private final int externalPort;
    private final int internalPort;
    private final Runnable onStatusChanged;
    private final Finder finder;

    private volatile boolean stopped = false;
    private volatile boolean networkChanged = false;
    private volatile PortMappingStatus status;
    /** Guarded by "this". */
    private @Nullable ScheduledFuture<?> next;

    //only touched on the shared thread
    private @Nullable UpnpGateway gateway;
    /** Our address in the mapping that is ours to renew and to delete; null while there is none. */
    private @Nullable String mappedAddress;
    /** The router takes no others, so there is nothing to renew. */
    private boolean permanent;
    private long renewAt;
    /** The network is another one than when the port was mapped. */
    private boolean moved = false;
    private int failures = 0;

    /** @param onStatusChanged called without any locks, on the thread of the mappers. */
    public PortMapper(int externalPort, int internalPort, Runnable onStatusChanged) {
        this(externalPort, internalPort, onStatusChanged, UpnpGateway::find);
    }

    PortMapper(int externalPort, int internalPort, Runnable onStatusChanged, Finder finder) {
        this.externalPort = externalPort;
        this.internalPort = internalPort;
        this.onStatusChanged = onStatusChanged;
        this.finder = finder;
        this.status = new PortMappingStatus(State.CHECKING, externalPort, null, true);
    }

    public void start() {
        RUNNING.add(this);
        schedule(0);
    }

    public void stop() {
        synchronized (this) {
            if (stopped) return;
            stopped = true;
            if (next != null) next.cancel(false);
        }
        EXECUTOR.execute(() -> {
            close();
            RUNNING.remove(this);
        });
    }

    private static void closeAll() {
        if (RUNNING.isEmpty()) return;
        for (PortMapper mapper : RUNNING) mapper.stop();
        try {
            EXECUTOR.submit(() -> {}).get(EXIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            //the port closes when the time it was opened for is over
        }
    }

    public PortMappingStatus getStatus() {
        return status;
    }

    /** For a device that sleeps, and with it the timer: to be called whenever it is awake for a moment. */
    public void checkNow() {
        schedule(0);
    }

    /** The device has switched networks, so there may be another router now. */
    public void onNetworkChanged() {
        networkChanged = true;
        schedule(NETWORK_SETTLE_MS);
    }

    private synchronized void schedule(long delayMs) {
        if (stopped) return;
        if (next != null) next.cancel(false);
        next = EXECUTOR.schedule(this::runScheduled, delayMs, TimeUnit.MILLISECONDS);
    }

    private void runScheduled() {
        ScheduledFuture<?> current;
        synchronized (this) {
            current = next;
        }
        long delay = CHECK_INTERVAL_MS;
        try {
            delay = runCycle();
        } catch (RuntimeException e) {
            logger.e("UPnP failed", e);
            gateway = null;
            report(State.NO_ROUTER, null, false);
        }
        synchronized (this) {
            //another one may have been asked for in the meantime
            if (next == current) schedule(delay);
        }
    }

    /** Looks after the port once. Returns when to do it again. */
    long runCycle() {
        if (stopped) return CHECK_INTERVAL_MS;
        if (networkChanged) {
            networkChanged = false;
            moved = true;
            gateway = null;
            failures = 0;
        }
        report(status.state, status.externalAddress, true);
        State state;
        String address = null;
        try {
            state = null;
            if (gateway != null) {
                try {
                    state = ensureOpen(gateway);
                } catch (UpnpGateway.RefusedException e) {
                    throw e;
                } catch (IOException e) {
                    gateway = null;//restarted routers often answer on another port
                }
            }
            if (state == null) {
                gateway = finder.find();
                state = ensureOpen(gateway);
            }
            if (state == State.OPEN) {
                try {
                    String reported = gateway.getExternalAddress();
                    address = PublicIPv4.parse(reported);
                    if (reported.isEmpty()) state = State.ROUTER_OFFLINE;
                    else if (address == null) state = State.NO_PUBLIC_ADDRESS;
                } catch (IOException ignored) {
                    //nice to know, no more
                }
            }
        } catch (UpnpGateway.RefusedException e) {
            //no use telling the codes apart: MiniUPnPd says 718, a conflict, for "not allowed" as well
            state = State.REFUSED;
            gateway = null;//or its address for this is an old one
            if (state != status.state) logger.w("UPnP: the router refused port " + externalPort + ": " + e.code);
        } catch (IOException e) {
            gateway = null;
            state = State.NO_ROUTER;
            if (state != status.state) logger.w("UPnP: " + e.getMessage());
        }
        if (state == State.OPEN && state != status.state) {
            logger.i("UPnP: port " + externalPort + " is open");
        }
        report(state, address, false);
        boolean mayPass = state == State.NO_ROUTER || state == State.ROUTER_OFFLINE;
        failures = mayPass ? failures + 1 : 0;
        return mayPass && failures <= QUICK_RETRIES ? RETRY_MS : CHECK_INTERVAL_MS;
    }

    private State ensureOpen(UpnpGateway gateway) throws IOException {
        UpnpGateway.Mapping existing = gateway.getMapping(externalPort);
        String here = gateway.getLocalAddress();
        //in another network our former address may belong to somebody else's server
        if (moved && !here.equals(mappedAddress)) mappedAddress = null;
        moved = false;
        if (existing != null) {
            boolean samePort = existing.internalPort == internalPort;
            boolean leadsHere = samePort && existing.client.equals(here);
            //left behind by a run that was killed. One without an end and with another description is
            //the user's own and none of our business, although it does what we want
            boolean leftover = leadsHere && (existing.leaseSeconds > 0 || existing.description.equals(DESCRIPTION));
            boolean ours = samePort && existing.client.equals(mappedAddress) || leftover;
            if (!ours) return leadsHere ? State.OPEN : State.PORT_TAKEN;
            //by the clock as well, since not every router tells the time left; by what the router
            //says as well, since the clock stands still while a device sleeps
            boolean timeLeft = existing.leaseSeconds == 0 || existing.leaseSeconds > LEASE_SECONDS / 2;
            boolean fresh = permanent || timeLeft && System.nanoTime() - renewAt < 0;
            if (leadsHere && fresh && mappedAddress != null) return State.OPEN;
            //adding it again is not enough: MiniUPnPd says yes and leaves the time as it was
            gateway.deleteMapping(externalPort);
            mappedAddress = null;
        }
        if (stopped) return State.OPEN;//nobody hears that any more
        try {
            gateway.addMapping(externalPort, internalPort, DESCRIPTION, LEASE_SECONDS);
            permanent = false;
        } catch (UpnpGateway.RefusedException e) {
            if (e.code != UpnpGateway.RefusedException.ONLY_PERMANENT_LEASES) throw e;
            gateway.addMapping(externalPort, internalPort, DESCRIPTION, 0);
            permanent = true;
        }
        mappedAddress = here;
        renewAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(LEASE_SECONDS / 2);
        return State.OPEN;
    }

    private void close() {
        if (gateway == null || mappedAddress == null) return;
        try {
            gateway.deleteMapping(externalPort);
            logger.i("UPnP: port " + externalPort + " is closed");
        } catch (IOException e) {
            logger.w("UPnP: port " + externalPort + " could not be closed: " + e.getMessage());
        }
        mappedAddress = null;
    }

    private void report(State state, @Nullable String externalAddress, boolean busy) {
        if (stopped) return;
        status = new PortMappingStatus(state, externalPort, externalAddress, busy);
        onStatusChanged.run();
    }
}
