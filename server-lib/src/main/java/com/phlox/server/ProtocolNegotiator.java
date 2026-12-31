package com.phlox.server;

import java.io.IOException;
import java.net.Socket;

import javax.net.ssl.SSLSocket;

/**
 * How a platform answers clients that ask for one particular application protocol (ALPN) with a
 * certificate of its own, see {@link SimpleHttpServer#answerProtocol}. The platforms differ in what
 * is known when the certificate is chosen.
 */
public interface ProtocolNegotiator {
    /**
     * Called for a connection before anything else has happened on it, on the thread that serves it.
     * Clients asking for something else must not notice; their handshake may be left for later.
     *
     * @return whether the client has asked for the protocol, and the handshake has been completed
     */
    boolean negotiate(SSLSocket socket, String protocol) throws IOException;

    /** Called during that handshake, when a certificate is needed: whether this is such a client. */
    boolean isRequested(Socket socket, String protocol);

    /** For the JDK, which knows the protocol first. Android decides on the certificate before. */
    ProtocolNegotiator JDK = new ProtocolNegotiator() {
        @Override
        public boolean negotiate(SSLSocket socket, String protocol) throws IOException {
            javax.net.ssl.SSLParameters parameters = socket.getSSLParameters();
            //a client that offers protocols and finds none of them here is turned away, so what
            //this server speaks has to be in the list as well
            parameters.setApplicationProtocols(new String[]{protocol, "http/1.1", "http/1.0"});
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            return protocol.equals(socket.getApplicationProtocol());
        }

        @Override
        public boolean isRequested(Socket socket, String protocol) {
            return socket instanceof SSLSocket &&
                    protocol.equals(((SSLSocket) socket).getHandshakeApplicationProtocol());
        }
    };
}
