package com.phlox.simpleserver.mdns;

import static com.phlox.simpleserver.mdns.MdnsMessage.TYPE_A;
import static com.phlox.simpleserver.mdns.MdnsMessage.TYPE_AAAA;
import static com.phlox.simpleserver.mdns.MdnsMessage.TYPE_ANY;
import static com.phlox.simpleserver.mdns.MdnsMessage.TYPE_NSEC;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.mdns.MdnsMessage.Record;
import com.phlox.simpleserver.mdns.MdnsMessage.Section;
import com.phlox.simpleserver.mdns.MdnsProtocol.Link;
import com.phlox.simpleserver.mdns.MdnsProtocol.State;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;

/** Devices in networks that only exist here, with a clock that is set by hand: nothing is sent. */
public class MdnsProtocolTest {
    private static final String NAME = "files.local";

    private static final class Sent {
        final Device by;
        final Link link;
        final byte[] bytes;
        final MdnsMessage message;
        final InetSocketAddress to;

        Sent(Device by, Link link, byte[] bytes, InetSocketAddress to) {
            this.by = by;
            this.link = link;
            this.bytes = bytes;
            this.message = MdnsMessage.parse(bytes, bytes.length);
            this.to = to;
            assertNotNull(message, "unreadable");
        }
    }

    private final class Device {
        final MdnsProtocol protocol;
        long due;

        Device(Link... links) {
            protocol = new MdnsProtocol(NAME, List.of(links), (link, bytes, to) -> {
                Sent sent = new Sent(this, link, bytes, to);
                log.add(sent);
                if (to == null) onTheWire.add(sent);
            }, now, 0);
            due = now;
            devices.add(this);
        }

        void hear(MdnsMessage message, String address, int port) throws Exception {
            protocol.receive(now, message, new InetSocketAddress(InetAddress.getByName(address), port));
            due = protocol.tick(now);
        }
    }

    private long now = 1_000_000;
    private final List<Device> devices = new ArrayList<>();
    private final List<Sent> log = new ArrayList<>();
    private final Deque<Sent> onTheWire = new ArrayDeque<>();

    private static Link link(String... addresses) throws Exception {
        List<InetAddress> list = new ArrayList<>();
        List<Integer> prefixLengths = new ArrayList<>();
        for (String address : addresses) {
            list.add(InetAddress.getByName(address));
            prefixLengths.add(24);
        }
        return new Link(null, list, prefixLengths);
    }

    private void pass(long ms) throws Exception {
        for (long end = now + ms; now < end; now += 10) {
            for (Device device : devices) {
                if (now >= device.due) device.due = device.protocol.tick(now);
            }
            while (!onTheWire.isEmpty()) {
                Sent sent = onTheWire.poll();
                //to everybody, the sender included
                for (Device device : devices) {
                    device.hear(sent.message, sent.link.addresses.get(0).getHostAddress(), MdnsProtocol.PORT);
                }
            }
        }
    }

    private static MdnsMessage parse(MdnsMessage.Writer writer) {
        byte[] bytes = writer.toBytes();
        return MdnsMessage.parse(bytes, bytes.length);
    }

    private static MdnsMessage question(int type) {
        return parse(MdnsMessage.Writer.query().question(NAME, type));
    }

    private Device active(Link... links) throws Exception {
        Device device = new Device(links);
        pass(5000);
        assertEquals(State.ACTIVE, device.protocol.getState());
        log.clear();
        return device;
    }

    private static void assertAddress(String expected, Record record) throws Exception {
        assertEquals(NAME, record.name);
        assertEquals(TYPE_A, record.type);
        assertArrayEquals(InetAddress.getByName(expected).getAddress(), record.data);
    }

    @Test
    void aFreeNameIsAskedForThreeTimesAndThenAnnouncedTwice() throws Exception {
        Device device = new Device(link("192.168.0.5"));
        pass(740);
        assertEquals(3, log.size());
        for (Sent probe : log) {
            assertFalse(probe.message.response);
            assertEquals(TYPE_ANY, probe.message.questions.get(0).type);
            assertAddress("192.168.0.5", probe.message.authorities.get(0));
        }
        assertEquals(State.PROBING, device.protocol.getState());
        log.clear();
        pass(60_000);
        assertEquals(State.ACTIVE, device.protocol.getState());
        assertEquals(2, log.size());
        assertTrue(log.get(1).message.response);
        assertAddress("192.168.0.5", log.get(1).message.answers.get(0));
        assertEquals(MdnsProtocol.TTL_SECONDS, log.get(1).message.answers.get(0).ttl);
        assertEquals(TYPE_NSEC, log.get(1).message.additionals.get(0).type);
    }

    @Test
    void aQuestionIsAnsweredForEverybodyButNotMoreThanOnceASecond() throws Exception {
        Device device = active(link("192.168.0.5"));
        device.hear(question(TYPE_A), "192.168.0.9", MdnsProtocol.PORT);
        assertEquals(1, log.size());
        assertNull(log.get(0).to);
        assertAddress("192.168.0.5", log.get(0).message.answers.get(0));
        for (int i = 0; i < 20; i++) device.hear(question(TYPE_A), "192.168.0.9", MdnsProtocol.PORT);
        assertEquals(1, log.size());
        pass(3000);
        assertEquals(2, log.size(), "later, and once for all of them");
    }

    @Test
    void whoKnowsTheAnswerGetsNone() throws Exception {
        Device device = active(link("192.168.0.5"));
        InetAddress address = InetAddress.getByName("192.168.0.5");
        device.hear(parse(MdnsMessage.Writer.query().question(NAME, TYPE_A)
                .address(Section.ANSWER, NAME, address, 100, false)), "192.168.0.9", MdnsProtocol.PORT);
        assertTrue(log.isEmpty());
        device.hear(parse(MdnsMessage.Writer.query().question(NAME, TYPE_A)
                .address(Section.ANSWER, NAME, address, 20, false)), "192.168.0.9", MdnsProtocol.PORT);
        assertEquals(1, log.size(), "about to be forgotten");
    }

    /** Or a client waits for one before it uses the IPv4 address. */
    @Test
    void thereBeingNoIPv6AddressIsSaid() throws Exception {
        Device device = active(link("192.168.0.5"));
        device.hear(question(TYPE_AAAA), "192.168.0.9", MdnsProtocol.PORT);
        MdnsMessage answer = log.get(0).message;
        assertEquals(TYPE_NSEC, answer.answers.get(0).type);
        assertAddress("192.168.0.5", answer.additionals.get(0));
        byte[] value = answer.answers.get(0).data;
        assertEquals(0x40, value[value.length - 1], "type 1 and no other");
    }

    /** What Android and most small resolvers do: a question from any port, and an answer to it. */
    @Test
    void aClientThatOnlyAsksOnceGetsAnOrdinaryAnswer() throws Exception {
        Device device = active(link("192.168.0.5"));
        byte[] query = MdnsMessage.Writer.query().question(NAME, TYPE_A).toBytes();
        query[0] = 0x12;
        query[1] = 0x34;
        device.hear(MdnsMessage.parse(query, query.length), "192.168.0.9", 40000);
        Sent sent = log.get(0);
        assertEquals(new InetSocketAddress("192.168.0.9", 40000), sent.to);
        assertEquals(0x1234, sent.message.id);
        assertEquals(TYPE_A, sent.message.questions.get(0).type);
        assertAddress("192.168.0.5", sent.message.answers.get(0));
        assertEquals(MdnsProtocol.ONE_SHOT_TTL_SECONDS, sent.message.answers.get(0).ttl);
        assertEquals(0x00, sent.bytes[sent.bytes.length - 12], "the bit that tells caches to forget");

        device.hear(question(TYPE_AAAA), "192.168.0.9", 40000);
        assertEquals(0, log.get(1).message.answers.size());
        assertEquals(1, log.get(1).message.questions.size());
    }

    @Test
    void everyNetworkIsToldItsOwnAddress() throws Exception {
        Device device = active(link("192.168.0.5"), link("172.20.0.1"));
        device.hear(question(TYPE_A), "172.20.0.7", MdnsProtocol.PORT);
        assertEquals(1, log.size());
        assertEquals(1, log.get(0).message.answers.size());
        assertAddress("172.20.0.1", log.get(0).message.answers.get(0));
        device.hear(question(TYPE_A), "10.1.1.1", MdnsProtocol.PORT);
        assertEquals(1, log.size(), "from somewhere else");
    }

    @Test
    void otherNamesAreNoneOfOurBusiness() throws Exception {
        Device device = active(link("192.168.0.5"));
        device.hear(parse(MdnsMessage.Writer.query().question("other.local", TYPE_A)), "192.168.0.9", MdnsProtocol.PORT);
        assertTrue(log.isEmpty());
    }

    @Test
    void aNameSomebodyHasIsLeftToThemUntilItIsFree() throws Exception {
        Device first = active(link("192.168.0.5"));
        Device second = new Device(link("192.168.0.6"));
        pass(5000);
        assertEquals(State.TAKEN, second.protocol.getState());
        assertEquals(State.ACTIVE, first.protocol.getState());
        second.hear(question(TYPE_A), "192.168.0.9", 40000);
        assertTrue(log.stream().noneMatch(sent -> sent.by == second && sent.message.response));

        first.protocol.goodbye();
        devices.remove(first);
        pass(MdnsProtocol.RETRY_MS + 2000);
        assertEquals(State.ACTIVE, second.protocol.getState());
    }

    @Test
    void ofTwoStartedTogetherOneGetsTheName() throws Exception {
        Device lower = new Device(link("192.168.0.5"));
        Device higher = new Device(link("192.168.0.200"));
        pass(10_000);
        assertEquals(State.ACTIVE, higher.protocol.getState());
        assertEquals(State.TAKEN, lower.protocol.getState());
    }

    /** By cable and by Wi-Fi in the same network, where every message comes back by the other way. */
    @Test
    void aDeviceIsNotInItsOwnWay() throws Exception {
        Device device = active(link("192.168.0.5"), link("192.168.0.6"));
        pass(60_000);
        assertEquals(State.ACTIVE, device.protocol.getState());
        assertTrue(log.isEmpty());
    }

    /** Some routers repeat what they hear in one network in the others, as a message of their own. */
    @Test
    void aRouterThatRepeatsOurQuestionsIsNoRival() throws Exception {
        Device device = new Device(link("192.168.0.5"), link("192.168.7.200"));
        for (int i = 0; i < 40; i++) {
            pass(50);
            for (Sent sent : new ArrayList<>(log)) {
                boolean first = sent.link.addresses.get(0).getHostAddress().equals("192.168.0.5");
                device.hear(sent.message, first ? "192.168.7.1" : "192.168.0.1", MdnsProtocol.PORT);
            }
            log.clear();
        }
        assertEquals(State.ACTIVE, device.protocol.getState());
    }

    @Test
    void twoNetworksBecomingOneAreSortedOut() throws Exception {
        Device first = active(link("192.168.0.5"));
        List<Device> elsewhere = new ArrayList<>(devices);
        devices.clear();
        Device second = active(link("192.168.0.6"));
        devices.addAll(elsewhere);
        first.hear(question(TYPE_A), "192.168.0.9", MdnsProtocol.PORT);
        pass(20_000);
        assertEquals(1, devices.stream().filter(device -> device.protocol.getState() == State.ACTIVE).count());
        assertEquals(1, devices.stream().filter(device -> device.protocol.getState() == State.TAKEN).count());
        assertNotNull(second);
    }

    @Test
    void theNameIsTakenBackAtTheEnd() throws Exception {
        Device device = active(link("192.168.0.5"));
        device.protocol.goodbye();
        assertAddress("192.168.0.5", log.get(0).message.answers.get(0));
        assertEquals(0, log.get(0).message.answers.get(0).ttl);
    }

    @Test
    void aNameNeverOwnedIsNotTakenBack() throws Exception {
        Device device = new Device(link("192.168.0.5"));
        pass(100);
        log.clear();
        device.protocol.goodbye();
        assertTrue(log.isEmpty());
    }

    @Test
    void compressedNamesAreRead() {
        byte[] message = {0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0,
                5, 'F', 'i', 'l', 'e', 's', 5, 'l', 'o', 'c', 'a', 'l', 0, 0, 1, 0, 1,
                1, 'x', (byte) 0xC0, 18, 0, 28, (byte) 0x80, 1};
        MdnsMessage parsed = MdnsMessage.parse(message, message.length);
        assertNotNull(parsed);
        assertEquals(NAME, parsed.questions.get(0).name);
        assertEquals("x.local", parsed.questions.get(1).name);
        assertEquals(1, parsed.questions.get(1).dnsClass, "without the bit for unicast answers");
        assertTrue(parsed.concerns("x.local"));
        assertFalse(parsed.concerns("local"));
    }

    @Test
    void nonsenseIsIgnored() {
        byte[] loop = {0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, (byte) 0xC0, 12, 0, 1, 0, 1};
        assertNull(MdnsMessage.parse(loop, loop.length));
        byte[] whole = MdnsMessage.Writer.query().question(NAME, TYPE_A).toBytes();
        for (int length = 0; length < whole.length; length++) assertNull(MdnsMessage.parse(whole, length));
        Random random = new Random(1);
        for (int i = 0; i < 100_000; i++) {
            byte[] bytes = new byte[random.nextInt(60)];
            random.nextBytes(bytes);
            if (bytes.length > 12) {
                bytes[2] = bytes[3] = bytes[4] = bytes[6] = bytes[8] = bytes[10] = 0;
            }
            MdnsMessage.parse(bytes, bytes.length);
        }
    }
}
