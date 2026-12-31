package com.phlox.simpleserver.mdns;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.mdns.MdnsProtocol.Link;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Makes the server known in the local networks by a name that ends in ".local", without a DNS
 * server: every device asks all the others for such names, and this answers.
 * <p>
 * Good for one run. As with {@link com.phlox.simpleserver.upnp.PortMapper}, {@link #stop()} does not
 * wait, and all of them share one thread, so that the goodbye of an old one cannot follow the
 * announcement of the next.
 */
public final class MdnsResponder {
    private static final String GROUP = "224.0.0.251";
    /** Nothing tells the desktop application that the networks have changed. */
    private static final long CHECK_INTERVAL_MS = 60_000L;
    /** A network that has just come up is often not usable yet. */
    private static final long NETWORK_SETTLE_MS = 1_000L;
    private static final long EXIT_TIMEOUT_MS = 1_000L;
    private static final int MAX_MESSAGE = 9000;
    /** Of messages about our name that wait; more are nobody's honest intention. */
    private static final int MAX_WAITING = 100;
    private static final int MAX_ERRORS = 20;

    private static final ScheduledThreadPoolExecutor EXECUTOR = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "mdns");
        thread.setDaemon(true);
        return thread;
    });
    private static final Set<MdnsResponder> RUNNING = ConcurrentHashMap.newKeySet();
    static {
        EXECUTOR.setRemoveOnCancelPolicy(true);
        Runtime.getRuntime().addShutdownHook(new Thread(MdnsResponder::stopAll, "mdns-exit"));
    }

    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());
    private final String name;
    private final Supplier<Set<NetworkInterface>> allowedInterfaces;
    private final Runnable onStatusChanged;

    private volatile boolean stopped = false;
    private volatile LanNameStatus status = LanNameStatus.CHECKING;

    //only touched on the shared thread
    private @Nullable MulticastSocket socket;
    private @Nullable MdnsProtocol protocol;
    private List<String> linkKeys = Collections.emptyList();
    private long checkAt = Long.MIN_VALUE;
    private @Nullable ScheduledFuture<?> next;

    /**
     * @param allowedInterfaces gives the only ones the server accepts connections on, or null for
     *                          all; asked again with every look at the networks
     * @param onStatusChanged called without any locks, on the thread of the responders
     */
    public MdnsResponder(String name, Supplier<Set<NetworkInterface>> allowedInterfaces, Runnable onStatusChanged) {
        this.name = name;
        this.allowedInterfaces = allowedInterfaces;
        this.onStatusChanged = onStatusChanged;
    }

    public void start() {
        RUNNING.add(this);
        EXECUTOR.execute(() -> {
            if (!stopped) onStatusChanged.run();//there is something to look after now
            step();
        });
    }

    public void stop() {
        if (stopped) return;
        stopped = true;
        EXECUTOR.execute(() -> {
            if (next != null) next.cancel(false);
            if (protocol != null) protocol.goodbye();
            close();
            RUNNING.remove(this);
        });
    }

    private static void stopAll() {
        if (RUNNING.isEmpty()) return;
        for (MdnsResponder responder : RUNNING) responder.stop();
        try {
            EXECUTOR.submit(() -> {}).get(EXIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            //the others forget the name after two minutes
        }
    }

    public String getName() {
        return name;
    }

    public LanNameStatus getStatus() {
        return status;
    }

    public void onNetworkChanged() {
        EXECUTOR.schedule(() -> {
            //the same address may still mean another network, where the name may be taken
            close();
            checkAt = now();
            step();
        }, NETWORK_SETTLE_MS, TimeUnit.MILLISECONDS);
    }

    private static long now() {
        return System.nanoTime() / 1_000_000L;
    }

    private void step() {
        if (stopped) return;
        long now = now();
        long due;
        try {
            if (now >= checkAt) {
                checkAt = now + CHECK_INTERVAL_MS;
                openIfChanged(now);
            }
            due = protocol == null ? checkAt : Math.min(checkAt, protocol.tick(now));
        } catch (RuntimeException e) {
            logger.e("The name in the local network failed", e);
            close();
            report(LanNameStatus.FAILED);
            due = checkAt;
        }
        if (protocol != null) {
            switch (protocol.getState()) {
                case ACTIVE: report(LanNameStatus.ACTIVE); break;
                case TAKEN: report(LanNameStatus.NAME_TAKEN); break;
                default: report(LanNameStatus.CHECKING);
            }
        }
        if (next != null) next.cancel(false);
        next = EXECUTOR.schedule(this::step, Math.max(0, due - now), TimeUnit.MILLISECONDS);
    }

    private void openIfChanged(long now) {
        List<Link> links = findLinks();
        List<String> keys = new ArrayList<>();
        for (Link link : links) keys.add(link.getKey());
        if (socket != null && !socket.isClosed() && keys.equals(linkKeys)) return;
        close();
        if (links.isEmpty()) {
            report(LanNameStatus.NO_NETWORK);
            return;
        }
        MulticastSocket opened = null;
        try {
            //shares the port with whatever else speaks this protocol here, the system for one
            opened = new MulticastSocket(MdnsProtocol.PORT);
            opened.setTimeToLive(255);
            InetSocketAddress group = new InetSocketAddress(InetAddress.getByName(GROUP), MdnsProtocol.PORT);
            List<Link> joined = new ArrayList<>();
            for (Link link : links) {
                try {
                    opened.joinGroup(group, link.network);
                    joined.add(link);
                } catch (IOException e) {
                    logger.w("mDNS: not possible on " + link.network + ": " + e.getMessage());
                }
            }
            if (joined.isEmpty()) throw new IOException("no network takes part");
            MulticastSocket current = opened;
            socket = current;
            linkKeys = keys;
            protocol = new MdnsProtocol(name, joined, (link, message, to) -> send(current, group, link, message, to),
                    now, ThreadLocalRandom.current().nextInt(250));
            Thread receiver = new Thread(() -> receive(current), "mdns-receiver");
            receiver.setDaemon(true);
            receiver.start();
        } catch (IOException e) {
            if (opened != null) opened.close();
            if (status != LanNameStatus.FAILED) logger.w("mDNS: " + e.getMessage());
            report(LanNameStatus.FAILED);
        }
    }

    private void close() {
        if (socket != null) socket.close();
        socket = null;
        protocol = null;
    }

    private void send(MulticastSocket socket, InetSocketAddress group, Link link, byte[] message,
                      @Nullable InetSocketAddress to) {
        try {
            if (to == null) socket.setNetworkInterface(link.network);
            socket.send(new DatagramPacket(message, message.length, to == null ? group : to));
        } catch (IOException | RuntimeException e) {
            //this network is on its way down, or the client is gone
            logger.d("mDNS: not sent: " + e.getMessage());
        }
    }

    private void receive(MulticastSocket socket) {
        byte[] buffer = new byte[MAX_MESSAGE];
        int errors = 0;
        while (!socket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
            } catch (IOException e) {
                //Windows reports here that a client no longer listens for its answer
                if (++errors < MAX_ERRORS) continue;
                socket.close();//to be opened again with the next check
                return;
            }
            errors = 0;
            MdnsMessage message = MdnsMessage.parse(buffer, packet.getLength());
            if (message == null || !message.concerns(name) || EXECUTOR.getQueue().size() > MAX_WAITING) continue;
            InetSocketAddress from = (InetSocketAddress) packet.getSocketAddress();
            EXECUTOR.execute(() -> {
                if (socket != this.socket || protocol == null || stopped) return;
                protocol.receive(now(), message, from);
                step();
            });
        }
    }

    private List<Link> findLinks() {
        List<Link> links = new ArrayList<>();
        Set<NetworkInterface> allowed = allowedInterfaces.get();
        Set<String> allowedNames = new HashSet<>();
        if (allowed != null) for (NetworkInterface network : allowed) allowedNames.add(network.getName());
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (allowed != null && !allowedNames.contains(network.getName())) continue;
                try {
                    if (!network.isUp() || network.isLoopback() || network.isPointToPoint() ||
                            !network.supportsMulticast()) continue;
                } catch (SocketException e) {
                    continue;//gone in the meantime
                }
                List<InetAddress> addresses = new ArrayList<>();
                List<Integer> prefixLengths = new ArrayList<>();
                for (InterfaceAddress address : network.getInterfaceAddresses()) {
                    InetAddress ip = address == null ? null : address.getAddress();
                    if (!(ip instanceof Inet4Address) || !ip.isSiteLocalAddress() && !ip.isLinkLocalAddress()) continue;
                    addresses.add(ip);
                    prefixLengths.add((int) address.getNetworkPrefixLength());
                }
                if (!addresses.isEmpty()) links.add(new Link(network, addresses, prefixLengths));
            }
        } catch (SocketException | NullPointerException e) {
            //no interfaces at all is null on Android
            logger.w("mDNS: can't list the network interfaces", e);
        }
        return links;
    }

    private void report(LanNameStatus status) {
        if (stopped || status == this.status) return;
        this.status = status;
        if (status == LanNameStatus.ACTIVE) logger.i("mDNS: " + name + " leads here now");
        else if (status == LanNameStatus.NAME_TAKEN) logger.w("mDNS: another device has the name " + name);
        onStatusChanged.run();
    }
}
