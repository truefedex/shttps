package com.phlox.simpleserver.mdns;

import com.phlox.simpleserver.mdns.MdnsMessage.Question;
import com.phlox.simpleserver.mdns.MdnsMessage.Record;
import com.phlox.simpleserver.mdns.MdnsMessage.Section;

import org.jetbrains.annotations.Nullable;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What multicast DNS (RFC 6762) asks of the owner of a single name with IPv4 addresses: to find out
 * whether the name is free, to announce it, to answer questions and to notice others who use it.
 * Knows neither sockets nor clocks, and is not thread-safe.
 */
final class MdnsProtocol {
    enum State { PROBING, ACTIVE, TAKEN }

    interface Output {
        /** @param to null for everybody in this network */
        void send(Link link, byte[] message, @Nullable InetSocketAddress to);
    }

    /** One local network. A message in it only tells the addresses that can be reached from there. */
    static final class Link {
        final @Nullable NetworkInterface network;
        final List<InetAddress> addresses;
        private final List<Integer> prefixLengths;
        private long answeredAt = LONG_AGO;
        private long answerAt = NEVER;

        Link(@Nullable NetworkInterface network, List<InetAddress> addresses, List<Integer> prefixLengths) {
            this.network = network;
            this.addresses = addresses;
            this.prefixLengths = prefixLengths;
        }

        boolean contains(InetAddress address) {
            for (int i = 0; i < addresses.size(); i++) {
                if (isSameNetwork(addresses.get(i).getAddress(), address.getAddress(), prefixLengths.get(i))) return true;
            }
            return false;
        }

        private static boolean isSameNetwork(byte[] a, byte[] b, int prefixLength) {
            if (a.length != b.length) return false;
            for (int bit = 0; bit < prefixLength; bit++) {
                int mask = 0x80 >> bit % 8;
                if ((a[bit / 8] & mask) != (b[bit / 8] & mask)) return false;
            }
            return true;
        }

        /** The same for the same network with the same addresses. */
        String getKey() {
            return (network == null ? "" : network.getName()) + addresses + prefixLengths;
        }
    }

    static final int PORT = 5353;
    static final long NEVER = Long.MAX_VALUE;
    private static final long LONG_AGO = Long.MIN_VALUE / 2;
    static final int TTL_SECONDS = 120;
    /** For clients that ask once and do not listen for changes. */
    static final int ONE_SHOT_TTL_SECONDS = 10;
    private static final int PROBES = 3;
    static final long PROBE_INTERVAL_MS = 250;
    private static final int ANNOUNCEMENTS = 2;
    /** Also how often the same answer may be sent to everybody. */
    static final long SECOND_MS = 1000;
    /** Until a name that was taken is tried again. */
    static final long RETRY_MS = 5 * 60_000L;

    private final String name;
    private final List<Link> links;
    private final Output output;

    private State state;
    /** When the next probe or announcement is due, or the next attempt. */
    private long stepAt;
    private int sent;

    /** @param delayMs a random one, so that devices switched on together do not all speak at once */
    MdnsProtocol(String name, List<Link> links, Output output, long now, long delayMs) {
        this.name = name;
        this.links = links;
        this.output = output;
        probe(now + delayMs);
    }

    State getState() {
        return state;
    }

    private void probe(long at) {
        state = State.PROBING;
        sent = 0;
        stepAt = at;
        for (Link link : links) link.answerAt = NEVER;
    }

    /** Does what is due. @return when to call this again */
    long tick(long now) {
        if (state == State.TAKEN && now >= stepAt) probe(now);
        if (state == State.PROBING && now >= stepAt) {
            if (sent < PROBES) {
                for (Link link : links) {
                    //without asking for unicast answers: those could go to another program on this port
                    MdnsMessage.Writer writer = MdnsMessage.Writer.query().question(name, MdnsMessage.TYPE_ANY);
                    for (InetAddress address : link.addresses) {
                        writer.address(Section.AUTHORITY, name, address, TTL_SECONDS, false);
                    }
                    output.send(link, writer.toBytes(), null);
                }
                sent++;
                stepAt = now + PROBE_INTERVAL_MS;
            } else {
                state = State.ACTIVE;
                sent = 0;
            }
        }
        if (state != State.ACTIVE) return stepAt;

        if (now >= stepAt) {
            for (Link link : links) tellEverybody(link, now, false);
            sent++;
            stepAt = sent < ANNOUNCEMENTS ? now + SECOND_MS : NEVER;
        }
        long next = stepAt;
        for (Link link : links) {
            if (now >= link.answerAt) tellEverybody(link, now, false);
            next = Math.min(next, link.answerAt);
        }
        return next;
    }

    /** Takes the name back, so that nobody waits for a server that is gone. */
    void goodbye() {
        if (state != State.ACTIVE) return;
        for (Link link : links) {
            MdnsMessage.Writer writer = MdnsMessage.Writer.answer(0);
            for (InetAddress address : link.addresses) writer.address(Section.ANSWER, name, address, 0, true);
            output.send(link, writer.toBytes(), null);
        }
    }

    /** To be followed by {@link #tick}. */
    void receive(long now, MdnsMessage message, InetSocketAddress from) {
        boolean own = isOwn(from.getAddress().getAddress());
        for (Link link : links) {
            if (!link.contains(from.getAddress())) continue;
            if (message.response) {
                if (!own && from.getPort() == PORT) onAnswer(now, message);
                return;
            }
            //two of ours may be in the same network
            onQuery(now, message, link, from, own);
            if (from.getPort() != PORT) return;
        }
    }

    private void onAnswer(long now, MdnsMessage message) {
        if (state == State.TAKEN) return;
        for (List<Record> section : List.of(message.answers, message.additionals)) {
            for (Record record : section) {
                if (!record.name.equals(name) || record.ttl == 0) continue;
                //our own addresses come back through routers that connect several networks
                boolean conflict = record.type == MdnsMessage.TYPE_A ? !isOwn(record.data) :
                        record.type == MdnsMessage.TYPE_AAAA && state == State.PROBING;
                if (!conflict) continue;
                if (state == State.PROBING) {
                    state = State.TAKEN;
                    stepAt = now + RETRY_MS;
                } else {
                    //two networks have become one, perhaps: whoever probes better keeps the name
                    probe(now);
                }
                return;
            }
        }
    }

    private void onQuery(long now, MdnsMessage message, Link link, InetSocketAddress from, boolean own) {
        List<byte[]> theirs = new ArrayList<>();
        boolean probe = false;
        for (Record record : message.authorities) {
            if (!record.name.equals(name)) continue;
            probe = true;
            //a router may repeat our own question from one of our networks in the other
            if (record.type == MdnsMessage.TYPE_A && !isOwn(record.data)) theirs.add(record.data);
        }
        if (state == State.PROBING) {
            //both want it at the same time; the one that loses looks again when the other has it
            if (probe && !own && isBeatenBy(theirs, link)) probe(now + SECOND_MS);
            return;
        }
        if (state != State.ACTIVE) return;
        for (Question question : message.questions) {
            if (!question.name.equals(name) || question.dnsClass != MdnsMessage.CLASS_IN &&
                    question.dnsClass != MdnsMessage.CLASS_ANY) continue;
            boolean forAddress = question.type == MdnsMessage.TYPE_A || question.type == MdnsMessage.TYPE_ANY;
            if (from.getPort() != PORT) {
                MdnsMessage.Writer writer = MdnsMessage.Writer.answer(message.id).question(name, question.type);
                if (forAddress) {
                    for (InetAddress address : link.addresses) {
                        writer.address(Section.ANSWER, name, address, ONE_SHOT_TTL_SECONDS, false);
                    }
                }
                output.send(link, writer.toBytes(), from);
                return;
            }
            if (forAddress && !probe && isKnown(message, link)) continue;
            long mayAnswerAt = link.answeredAt + (probe ? PROBE_INTERVAL_MS : SECOND_MS);
            if (now >= mayAnswerAt) tellEverybody(link, now, !forAddress);
            else link.answerAt = Math.min(link.answerAt, mayAnswerAt);
            return;
        }
    }

    /** @param negative the question was for something else than an IPv4 address */
    private void tellEverybody(Link link, long now, boolean negative) {
        MdnsMessage.Writer writer = MdnsMessage.Writer.answer(0);
        if (negative) writer.nothingButAddresses(Section.ANSWER, name, TTL_SECONDS);
        for (InetAddress address : link.addresses) {
            writer.address(negative ? Section.ADDITIONAL : Section.ANSWER, name, address, TTL_SECONDS, true);
        }
        if (!negative) writer.nothingButAddresses(Section.ADDITIONAL, name, TTL_SECONDS);
        output.send(link, writer.toBytes(), null);
        link.answeredAt = now;
        link.answerAt = NEVER;
    }

    private boolean isKnown(MdnsMessage query, Link link) {
        int known = 0;
        for (Record record : query.answers) {
            if (record.name.equals(name) && record.type == MdnsMessage.TYPE_A && record.ttl >= TTL_SECONDS / 2) {
                for (InetAddress address : link.addresses) {
                    if (Arrays.equals(address.getAddress(), record.data)) known++;
                }
            }
        }
        return known >= link.addresses.size();
    }

    private boolean isOwn(byte[] address) {
        for (Link link : links) {
            for (InetAddress own : link.addresses) {
                if (Arrays.equals(own.getAddress(), address)) return true;
            }
        }
        return false;
    }

    /** The greater addresses win, compared in order. */
    private static boolean isBeatenBy(List<byte[]> theirs, Link link) {
        List<byte[]> ours = new ArrayList<>();
        for (InetAddress address : link.addresses) ours.add(address.getAddress());
        ours.sort(MdnsProtocol::compare);
        theirs.sort(MdnsProtocol::compare);
        for (int i = 0; i < ours.size() && i < theirs.size(); i++) {
            int difference = compare(ours.get(i), theirs.get(i));
            if (difference != 0) return difference < 0;
        }
        return ours.size() < theirs.size();
    }

    private static int compare(byte[] a, byte[] b) {
        for (int i = 0; i < a.length && i < b.length; i++) {
            int difference = (a[i] & 0xFF) - (b[i] & 0xFF);
            if (difference != 0) return difference;
        }
        return a.length - b.length;
    }
}
