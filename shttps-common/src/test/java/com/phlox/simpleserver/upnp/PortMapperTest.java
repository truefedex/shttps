package com.phlox.simpleserver.upnp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.upnp.PortMappingStatus.State;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Against a router on loopback; the search in the network is left out, so no real one is touched. */
@Timeout(30)
public class PortMapperTest {
    private static final int PORT = 18077;
    private static final String HERE = "127.0.0.1";

    private FakeRouter router;

    @BeforeEach
    void setUp() throws IOException {
        router = new FakeRouter();
    }

    @AfterEach
    void tearDown() throws IOException {
        router.close();
    }

    private PortMapper mapper() {
        return new PortMapper(PORT, 8080, () -> {}, () -> router.connect());
    }

    private static State run(PortMapper mapper) {
        mapper.runCycle();
        assertFalse(mapper.getStatus().busy);
        return mapper.getStatus().state;
    }

    @ParameterizedTest
    @EnumSource(Framing.class)
    void opensThePort(Framing framing) {
        router.framing = framing;
        PortMapper mapper = mapper();
        assertEquals(PortMapper.CHECK_INTERVAL_MS, mapper.runCycle());
        assertEquals(State.OPEN, mapper.getStatus().state);
        assertEquals("203.0.113.7", mapper.getStatus().externalAddress);
        assertEquals("127.0.0.1:8080 SHTTPS 7200", router.mappings.get(PORT).toString());
    }

    @Test
    void anOpenPortIsLeftAloneUntilHalfTheTimeIsOver() {
        PortMapper mapper = mapper();
        run(mapper);
        router.calls.clear();
        assertEquals(State.OPEN, run(mapper));
        assertFalse(router.calls.contains("AddPortMapping"));
        //the way MiniUPnPd does it, adding it once more would not give it any more time
        router.mappings.get(PORT).lease = PortMapper.LEASE_SECONDS / 2 - 1;
        assertEquals(State.OPEN, run(mapper));
        assertEquals(PortMapper.LEASE_SECONDS, router.mappings.get(PORT).lease);
    }

    @Test
    void aRestartedRouterGetsThePortAgain() throws IOException {
        PortMapper mapper = mapper();
        run(mapper);
        router.close();
        assertEquals(State.NO_ROUTER, run(mapper));
        router = new FakeRouter();
        assertEquals(State.OPEN, run(mapper));
        assertTrue(router.mappings.containsKey(PORT));
    }

    @Test
    void whatLeadsElsewhereStays() {
        router.mappings.put(PORT, new Entry("192.168.0.9", 8080, "SHTTPS", 100));
        PortMapper mapper = mapper();
        assertEquals(State.PORT_TAKEN, run(mapper));
        stopAndWait(mapper);
        assertEquals("192.168.0.9:8080 SHTTPS 100", router.mappings.get(PORT).toString());
        router.mappings.put(PORT, new Entry(HERE, 9090, "another program", 100));
        assertEquals(State.PORT_TAKEN, run(mapper()));
    }

    @Test
    void aRuleOfTheUserThatDoesTheSameStays() {
        router.mappings.put(PORT, new Entry(HERE, 8080, "my own", 0));
        PortMapper mapper = mapper();
        assertEquals(State.OPEN, run(mapper));
        stopAndWait(mapper);
        assertEquals("127.0.0.1:8080 my own 0", router.mappings.get(PORT).toString());
    }

    @Test
    void whatAKilledRunLeftBehindIsTakenOver() {
        router.mappings.put(PORT, new Entry(HERE, 8080, "SHTTPS", 0));
        PortMapper mapper = mapper();
        assertEquals(State.OPEN, run(mapper));
        assertEquals(PortMapper.LEASE_SECONDS, router.mappings.get(PORT).lease);
        stopAndWait(mapper);
        assertTrue(router.mappings.isEmpty());
    }

    @Test
    void aRouterWithPermanentMappingsOnlyGetsOne() {
        router.permanentOnly = true;
        PortMapper mapper = mapper();
        assertEquals(State.OPEN, run(mapper));
        assertEquals(0, router.mappings.get(PORT).lease);
        router.calls.clear();
        assertEquals(State.OPEN, run(mapper));
        assertFalse(router.calls.contains("AddPortMapping"));
        stopAndWait(mapper);
        assertTrue(router.mappings.isEmpty());
    }

    @Test
    void aRefusalIsReported() {
        for (int code : new int[] {718, 606}) {
            router.addError = code;
            assertEquals(State.REFUSED, run(mapper()));
        }
    }

    @Test
    void afterARefusalTheRouterIsLookedForAgain() {
        PortMapper mapper = mapper();
        run(mapper);
        router.description = router.description.replace("/ctl", "/new");
        router.controlPath = "/new";//what an update of the router may do
        assertEquals(State.REFUSED, run(mapper));
        assertEquals(State.OPEN, run(mapper));
    }

    @Test
    void anUnexpectedErrorDoesNotLeaveItChecking() throws Exception {
        PortMapper mapper = new PortMapper(PORT, 8080, () -> {}, () -> { throw new IllegalStateException("oops"); });
        mapper.start();
        await(() -> !mapper.getStatus().busy);
        assertEquals(State.NO_ROUTER, mapper.getStatus().state);
        mapper.stop();
    }

    @Test
    void theAddressOfTheRouterIsJudged() {
        router.externalAddress = "100.70.1.2";
        PortMapper mapper = mapper();
        assertEquals(State.NO_PUBLIC_ADDRESS, run(mapper));
        router.externalAddress = "0.0.0.0";
        assertEquals(State.ROUTER_OFFLINE, run(mapper));
        router.externalAddress = null;
        assertEquals(State.OPEN, run(mapper), "a router that does not tell is no problem");
        assertNull(mapper.getStatus().externalAddress);
    }

    @Test
    void withoutARouterTheAttemptsGetRarer() {
        PortMapper mapper = new PortMapper(PORT, 8080, () -> {}, () -> { throw new IOException("none"); });
        for (int i = 0; i < 3; i++) assertEquals(60_000, mapper.runCycle());
        assertEquals(PortMapper.CHECK_INTERVAL_MS, mapper.runCycle());
        assertEquals(State.NO_ROUTER, mapper.getStatus().state);
        mapper.onNetworkChanged();
        assertEquals(60_000, mapper.runCycle());
        mapper.stop();
    }

    @Test
    void aRestartedServerKeepsItsPort() throws Exception {
        PortMapper first = mapper();
        first.start();
        await(() -> first.getStatus().state == State.OPEN);
        router.delayMs = 50;//so that the two would overlap if they could
        first.stop();
        PortMapper second = mapper();
        second.start();
        await(() -> second.getStatus().state == State.OPEN && !second.getStatus().busy);
        assertTrue(router.mappings.containsKey(PORT));
        second.stop();
        await(() -> router.mappings.isEmpty());
    }

    @Test
    void aStopInTheMiddleOfItLeavesNothingBehind() throws Exception {
        PortMapper mapper = mapper();
        router.pauseAdd = new CountDownLatch(1);
        mapper.start();
        await(() -> router.calls.contains("AddPortMapping"));
        long start = System.nanoTime();
        mapper.stop();
        assertTrue(System.nanoTime() - start < 500_000_000L, "stop() must not wait");
        router.pauseAdd.countDown();
        await(() -> router.calls.contains("DeletePortMapping") && router.mappings.isEmpty());
    }

    @Test
    void aCheckAskedForDuringAnotherIsNotLost() throws Exception {
        PortMapper mapper = mapper();
        router.pauseAdd = new CountDownLatch(1);
        mapper.start();
        await(() -> router.calls.contains("AddPortMapping"));
        mapper.checkNow();
        router.pauseAdd.countDown();
        await(() -> router.calls.stream().filter("GetSpecificPortMappingEntry"::equals).count() == 2);
        mapper.stop();
        await(() -> router.mappings.isEmpty());
    }

    @Test
    void onlyTheUsableConnectionOfSeveralIsTaken() throws IOException {
        router.description = router.description.replace("<serviceList>", "<serviceList><service>" +
                "<controlURL>/dead</controlURL><serviceType>urn:schemas-upnp-org:service:WANPPPConnection:1" +
                "</serviceType></service>");
        assertEquals("203.0.113.7", router.connect().getExternalAddress());
    }

    @Test
    void nothingLeadsToAnotherDevice() {
        InetAddress other = InetAddress.getLoopbackAddress();
        for (String location : new String[] {"http://192.0.2.1/x.xml", "https://127.0.0.1/x.xml",
                "file:///etc/passwd", "nonsense", "http://localhost/x.xml", "http://127.0.0.1:99999/x.xml"}) {
            assertThrows(IOException.class, () -> UpnpGateway.open(location, other), location);
        }
        router.description = router.description.replace("/ctl", "http://192.0.2.1/ctl");
        assertThrows(IOException.class, () -> router.connect());
    }

    @ParameterizedTest
    @ValueSource(strings = {"LOCATION: http://192.168.0.1:5000/a.xml", "location:http://192.168.0.1:5000/a.xml  "})
    void theAnswerOfARouterIsUnderstood(String header) {
        String answer = "HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n" + header + "\r\n\r\n";
        assertEquals("http://192.168.0.1:5000/a.xml", UpnpGateway.parseAnswer(answer));
        assertNull(UpnpGateway.parseAnswer(answer.replace("InternetGatewayDevice", "MediaServer")));
        assertNull(UpnpGateway.parseAnswer(answer.replace("HTTP/1.1 200 OK", "NOTIFY * HTTP/1.1")));
    }

    private void stopAndWait(PortMapper mapper) {
        CountDownLatch done = new CountDownLatch(1);
        mapper.stop();
        //whatever comes after it on the shared thread
        new PortMapper(1, 1, () -> {}, () -> { done.countDown(); throw new IOException(); }).start();
        try {
            assertTrue(done.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 500 && !condition.getAsBoolean(); i++) Thread.sleep(10);
        assertTrue(condition.getAsBoolean());
    }

    /** How the end of an answer shows. */
    enum Framing { LENGTH_AND_OPEN, CHUNKED, CLOSE }

    private static final class Entry {
        final String client;
        final int port;
        final String description;
        volatile long lease;

        Entry(String client, int port, String description, long lease) {
            this.client = client;
            this.port = port;
            this.description = description;
            this.lease = lease;
        }

        @Override
        public String toString() {
            return client + ":" + port + " " + description + " " + lease;
        }
    }

    private static final class FakeRouter {
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName(HERE));
        final Map<Integer, Entry> mappings = new ConcurrentHashMap<>();
        final List<String> calls = new CopyOnWriteArrayList<>();
        volatile Framing framing = Framing.LENGTH_AND_OPEN;
        volatile String externalAddress = "203.0.113.7";
        volatile boolean permanentOnly = false;
        volatile String controlPath = "/ctl";
        volatile int addError = 0;
        volatile int delayMs = 0;
        volatile CountDownLatch pauseAdd = null;
        volatile String description = "<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device><serviceList>" +
                "<service><serviceType>urn:schemas-upnp-org:service:Layer3Forwarding:1</serviceType>" +
                "<controlURL>/l3f</controlURL></service><service>\n <serviceType>" +
                "urn:schemas-upnp-org:service:WANIPConnection:2</serviceType>\n <controlURL>/ctl?a=1&amp;b=2" +
                "</controlURL></service></serviceList></device></root>";

        FakeRouter() throws IOException {
            Thread thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket socket = server.accept();
                        Thread connection = new Thread(() -> serve(socket));
                        connection.setDaemon(true);
                        connection.start();
                    } catch (IOException ignored) {
                        //closed
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        UpnpGateway connect() throws IOException {
            return UpnpGateway.open("http://" + HERE + ":" + server.getLocalPort() + "/root.xml",
                    InetAddress.getByName(HERE));
        }

        void close() throws IOException {
            server.close();
        }

        private void serve(Socket socket) {
            try {
                InputStream in = socket.getInputStream();
                StringBuilder head = new StringBuilder();
                while (head.indexOf("\r\n\r\n") < 0) head.append((char) in.read());
                Matcher length = Pattern.compile("Content-Length: (\\d+)").matcher(head);
                byte[] body = in.readNBytes(length.find() ? Integer.parseInt(length.group(1)) : 0);
                answer(socket, head.toString(), new String(body, StandardCharsets.UTF_8));
            } catch (Exception e) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    //gone already
                }
            }
        }

        private void answer(Socket socket, String head, String body) throws Exception {
            if (delayMs > 0) Thread.sleep(delayMs);
            if (head.startsWith("GET /root.xml ")) {
                send(socket, "200 OK", description);
                return;
            }
            if (!head.startsWith("POST " + controlPath + "?a=1&b=2 ")) {
                send(socket, "404 Not Found", "");
                return;
            }
            Matcher action = Pattern.compile("SOAPAction: \"urn:schemas-upnp-org:service:WANIPConnection:2#(\\w+)\"")
                    .matcher(head);
            assertTrue(action.find());
            calls.add(action.group(1));
            switch (action.group(1)) {
                case "GetExternalIPAddress":
                    if (externalAddress == null) error(socket, 501);
                    else send(socket, "200 OK", "<s:Body><NewExternalIPAddress>" + externalAddress +
                            "</NewExternalIPAddress></s:Body>");
                    break;
                case "GetSpecificPortMappingEntry": {
                    Entry entry = mappings.get(externalPort(body));
                    if (entry == null) error(socket, 714);
                    else send(socket, "200 OK", "<NewInternalPort>" + entry.port + "</NewInternalPort>" +
                            "<NewInternalClient xmlns:dt=\"x\" dt:dt=\"string\">" + entry.client +
                            "</NewInternalClient><NewEnabled>1</NewEnabled><NewPortMappingDescription>" +
                            entry.description + "</NewPortMappingDescription><NewLeaseDuration>" + entry.lease +
                            "</NewLeaseDuration>");
                    break;
                }
                case "AddPortMapping": {
                    if (pauseAdd != null) assertTrue(pauseAdd.await(5, TimeUnit.SECONDS));
                    long lease = Long.parseLong(value(body, "NewLeaseDuration"));
                    if (addError != 0) {
                        error(socket, addError);
                    } else if (permanentOnly && lease != 0) {
                        error(socket, 725);
                    } else {
                        //like MiniUPnPd: the one that is there already stays as it is
                        mappings.putIfAbsent(externalPort(body), new Entry(value(body, "NewInternalClient"),
                                Integer.parseInt(value(body, "NewInternalPort")),
                                value(body, "NewPortMappingDescription"), lease));
                        send(socket, "200 OK", "<ok/>");
                    }
                    break;
                }
                case "DeletePortMapping":
                    if (mappings.remove(externalPort(body)) == null) error(socket, 714);
                    else send(socket, "200 OK", "<ok/>");
                    break;
                default:
                    error(socket, 401);
            }
        }

        private static int externalPort(String body) {
            assertEquals("TCP", value(body, "NewProtocol"));
            return Integer.parseInt(value(body, "NewExternalPort"));
        }

        private static String value(String body, String name) {
            Matcher matcher = Pattern.compile("<" + name + ">([^<]*)</" + name + ">").matcher(body);
            assertTrue(matcher.find(), name);
            return matcher.group(1);
        }

        private void error(Socket socket, int code) throws IOException {
            send(socket, "500 Internal Server Error", "<UPnPError><errorCode>" + code + "</errorCode></UPnPError>");
        }

        private void send(Socket socket, String status, String body) throws IOException {
            String head = "HTTP/1.1 " + status + "\r\nContent-Type: text/xml\r\n";
            byte[] bytes;
            if (framing == Framing.CHUNKED) {
                int half = body.length() / 2;
                String chunks = half == 0 ? "" : Integer.toHexString(half) + "\r\n" + body.substring(0, half) + "\r\n" +
                        Integer.toHexString(body.length() - half) + "\r\n" + body.substring(half) + "\r\n";
                bytes = (head + "Transfer-Encoding: chunked\r\n\r\n" + chunks + "0\r\n\r\n").getBytes(StandardCharsets.UTF_8);
            } else if (framing == Framing.CLOSE) {
                bytes = (head + "\r\n" + body).getBytes(StandardCharsets.UTF_8);
            } else {
                bytes = (head + "Content-Length: " + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.UTF_8);
            }
            socket.getOutputStream().write(bytes);
            //the others are left open, as routers do that take no notice of "Connection: close"
            if (framing == Framing.CLOSE) socket.close();
        }
    }
}
