package com.phlox.simpleserver.upnp;

import com.phlox.server.request.ChunkedBodyStream;

import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A router that opens ports on request: the few calls of a UPnP "Internet Gateway Device" needed for
 * that. Over plain sockets, because routers speak clear text HTTP, which Android does not let
 * {@code HttpURLConnection} do. Not thread safe.
 */
final class UpnpGateway {
    /** A TCP port the router forwards. */
    static final class Mapping {
        final String client;
        final int internalPort;
        final String description;
        /** 0 for one that stays until it is deleted. */
        final long leaseSeconds;

        Mapping(String client, int internalPort, String description, long leaseSeconds) {
            this.client = client;
            this.internalPort = internalPort;
            this.description = description;
            this.leaseSeconds = leaseSeconds;
        }
    }

    /** The router has understood the request and said no. */
    static final class RefusedException extends IOException {
        static final int ONLY_PERMANENT_LEASES = 725;

        final int code;

        RefusedException(int code) {
            super("UPnP error " + code);
            this.code = code;
        }
    }

    private static final InetSocketAddress SSDP = new InetSocketAddress("239.255.255.250", 1900);
    private static final int SEARCH_MS = 3000;
    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int MAX_BODY = 256 * 1024;

    private final URI control;
    private final String serviceType;
    /** Our own address on the way to the router, as of the last request. */
    private String localAddress = "";

    private UpnpGateway(URI control, String serviceType) {
        this.control = control;
        this.serviceType = serviceType;
    }

    /** Asks in every local network. @throws IOException when no usable router answers. */
    static UpnpGateway find() throws IOException {
        List<MulticastSocket> sockets = new ArrayList<>();
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback() || network.isPointToPoint()) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) continue;
                    try {
                        MulticastSocket socket = new MulticastSocket(new InetSocketAddress(address, 0));
                        sockets.add(socket);
                        socket.setNetworkInterface(network);
                        socket.setTimeToLive(2);
                        socket.setSoTimeout(50);
                    } catch (IOException ignored) {
                        //another network may do
                    }
                }
            }
            Set<String> tried = new HashSet<>();
            byte[] buffer = new byte[2048];
            long start = System.nanoTime();
            int searches = 0;
            long elapsed;
            while (!sockets.isEmpty() && (elapsed = (System.nanoTime() - start) / 1_000_000L) < SEARCH_MS) {
                //twice, since datagrams do get lost
                if (elapsed >= searches * 1000L && searches < 2) {
                    searches++;
                    search(sockets);
                }
                for (MulticastSocket socket : sockets) {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    try {
                        socket.receive(packet);
                    } catch (IOException e) {
                        continue;
                    }
                    String location = parseAnswer(
                            new String(buffer, 0, packet.getLength(), StandardCharsets.ISO_8859_1));
                    if (location == null || !tried.add(location)) continue;
                    try {
                        return open(location, packet.getAddress());
                    } catch (IOException ignored) {
                        //not one that is of use
                    }
                }
            }
        } finally {
            for (MulticastSocket socket : sockets) socket.close();
        }
        throw new IOException("No router with UPnP");
    }

    private static void search(List<MulticastSocket> sockets) {
        for (int version = 1; version <= 2; version++) {
            byte[] request = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 1\r\n" +
                    "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:" + version + "\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1);
            for (MulticastSocket socket : sockets) {
                try {
                    socket.send(new DatagramPacket(request, request.length, SSDP));
                } catch (IOException ignored) {
                    //not a network for multicast
                }
            }
        }
    }

    /** @return the address of the description if this is the answer of a router. */
    static @Nullable String parseAnswer(String answer) {
        if (!answer.startsWith("HTTP/1.") || !answer.contains(":InternetGatewayDevice:")) return null;
        for (String line : answer.split("\r?\n")) {
            if (line.regionMatches(true, 0, "LOCATION:", 0, 9)) return line.substring(9).trim();
        }
        return null;
    }

    /**
     * @param responder who has sent the answer with this location. Nothing in it may lead anywhere
     *                  else, or any device in the network could send us wherever it likes.
     */
    static UpnpGateway open(String location, InetAddress responder) throws IOException {
        URI description = resolve(null, location, responder);
        String xml = request(description, "GET", "", "", null);
        String base = tag(xml, "URLBase");
        URI baseUri = base == null || base.isEmpty() ? description : resolve(description, base, responder);

        List<UpnpGateway> connections = new ArrayList<>();
        Matcher service = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL).matcher(xml);
        while (service.find()) {
            String type = tag(service.group(1), "serviceType");
            String controlUrl = tag(service.group(1), "controlURL");
            if (type == null || controlUrl == null) continue;
            if (!type.contains(":WANIPConnection:") && !type.contains(":WANPPPConnection:")) continue;
            connections.add(new UpnpGateway(resolve(baseUri, controlUrl, responder), type));
        }
        if (connections.isEmpty()) throw new IOException("Not a router");
        if (connections.size() > 1) {
            //some list every kind of connection they could have, only one of which is in use
            for (UpnpGateway connection : connections) {
                try {
                    if (!connection.getExternalAddress().isEmpty()) return connection;
                } catch (RefusedException ignored) {
                    //not this one
                }
            }
        }
        return connections.get(0);
    }

    private static URI resolve(@Nullable URI base, String address, InetAddress responder) throws IOException {
        URI uri;
        try {
            uri = base == null ? URI.create(address) : base.resolve(address);
        } catch (IllegalArgumentException e) {
            throw new IOException("Bad address");
        }
        if (!"http".equalsIgnoreCase(uri.getScheme()) || !responder.getHostAddress().equals(uri.getHost())) {
            throw new IOException("Address of another device");
        }
        if (uri.getPort() == 0 || uri.getPort() > 65535) throw new IOException("Bad port");
        return uri;
    }

    String getLocalAddress() {
        return localAddress;
    }

    /** The address of the router on the internet side, or an empty string while it is not connected. */
    String getExternalAddress() throws IOException {
        String address = tag(call("GetExternalIPAddress"), "NewExternalIPAddress");
        return address == null || address.equals("0.0.0.0") ? "" : address;
    }

    /** What the port leads to now, or null if to nothing the router would tell. */
    @Nullable Mapping getMapping(int externalPort) throws IOException {
        String answer;
        try {
            answer = call("GetSpecificPortMappingEntry", "NewRemoteHost", "",
                    "NewExternalPort", externalPort, "NewProtocol", "TCP");
        } catch (RefusedException e) {
            return null;//routers do not agree on the code for "none"; adding will show
        }
        String client = tag(answer, "NewInternalClient");
        String description = tag(answer, "NewPortMappingDescription");
        return new Mapping(client == null ? "" : client, (int) number(tag(answer, "NewInternalPort")),
                description == null ? "" : description, number(tag(answer, "NewLeaseDuration")));
    }

    void addMapping(int externalPort, int internalPort, String description, long leaseSeconds) throws IOException {
        call("AddPortMapping", "NewRemoteHost", "", "NewExternalPort", externalPort,
                "NewProtocol", "TCP", "NewInternalPort", internalPort, "NewInternalClient", localAddress,
                "NewEnabled", 1, "NewPortMappingDescription", description, "NewLeaseDuration", leaseSeconds);
    }

    void deleteMapping(int externalPort) throws IOException {
        call("DeletePortMapping", "NewRemoteHost", "", "NewExternalPort", externalPort, "NewProtocol", "TCP");
    }

    /** @param arguments names and values in turn, in the order the standard gives them. */
    private String call(String action, Object... arguments) throws IOException {
        StringBuilder body = new StringBuilder("<?xml version=\"1.0\"?>\r\n" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
                .append("<u:").append(action).append(" xmlns:u=\"").append(serviceType).append("\">");
        for (int i = 0; i < arguments.length; i += 2) {
            body.append('<').append(arguments[i]).append('>').append(arguments[i + 1])
                    .append("</").append(arguments[i]).append('>');
        }
        body.append("</u:").append(action).append("></s:Body></s:Envelope>");
        return request(control, "POST", "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
                "SOAPAction: \"" + serviceType + "#" + action + "\"\r\n", body.toString(), this);
    }

    private static String request(URI uri, String method, String headers, String body,
                                  @Nullable UpnpGateway gateway) throws IOException {
        int port = uri.getPort() < 0 ? 80 : uri.getPort();
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        byte[] content = body.getBytes(StandardCharsets.UTF_8);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(uri.getHost(), port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            if (gateway != null) gateway.localAddress = socket.getLocalAddress().getHostAddress();
            ByteArrayOutputStream request = new ByteArrayOutputStream();
            request.write((method + " " + path + " HTTP/1.1\r\nHost: " + uri.getHost() + ":" + port + "\r\n" +
                    headers + "Content-Length: " + content.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
            request.write(content);
            //in one piece: some routers read no further than the first packet
            socket.getOutputStream().write(request.toByteArray());

            InputStream in = new BufferedInputStream(socket.getInputStream());
            String[] status = readLine(in).split(" ");
            long length = -1;
            boolean chunked = false;
            for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
                String header = line.toLowerCase(Locale.ROOT);
                if (header.startsWith("content-length:")) length = number(header.substring(15));
                if (header.startsWith("transfer-encoding:") && header.contains("chunked")) chunked = true;
            }
            String answer = readBody(chunked ? new ChunkedBodyStream(in) : in,
                    chunked || length < 0 ? MAX_BODY : Math.min(length, MAX_BODY));
            if (status.length > 1 && status[1].equals("200")) return answer;
            String error = tag(answer, "errorCode");
            //well above any HTTP status, so the two cannot be mixed up
            throw new RefusedException((int) number(error != null || status.length < 2 ? error : status[1]));
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != '\n') {
            if (c < 0 || line.length() > 4096) throw new IOException("Not HTTP");
            if (c != '\r') line.append((char) c);
        }
        return line.toString();
    }

    private static String readBody(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        try {
            while (result.size() < limit &&
                    (count = in.read(buffer, 0, (int) Math.min(buffer.length, limit - result.size()))) != -1) {
                result.write(buffer, 0, count);
            }
        } catch (SocketTimeoutException e) {
            //neither a length nor an end; there may be enough in what has come
            if (result.size() == 0) throw e;
        }
        return new String(result.toByteArray(), StandardCharsets.UTF_8);
    }

    /** The text of the first element with this name. The few flat values here need no XML parser. */
    private static @Nullable String tag(String xml, String name) {
        Matcher matcher = Pattern.compile("<(?:[\\w-]+:)?" + name + "(?:\\s[^>]*)?>([^<]*)<").matcher(xml);
        return matcher.find() ? matcher.group(1).trim().replace("&amp;", "&") : null;
    }

    private static long number(@Nullable String text) {
        try {
            return text == null ? 0 : Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
