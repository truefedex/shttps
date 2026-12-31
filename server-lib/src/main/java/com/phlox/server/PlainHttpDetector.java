package com.phlox.server;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.ServerSocket;
import java.net.Socket;

import javax.net.ssl.SSLContext;

/**
 * Tells clients that speak plain HTTP on the port of a TLS server from the others by the first byte
 * they send, see {@link SimpleHttpServer#plainHttpHandler}. The platforms differ in how that byte
 * can be looked at without the handshake missing it.
 */
public interface PlainHttpDetector {
    /** What every TLS connection begins with: a record of the type "handshake". */
    int TLS_HANDSHAKE = 22;

    /** Opens the port. What it accepts is handed to {@link #detect}, whatever kind of socket that is. */
    ServerSocket listen(SSLContext context, int port) throws IOException;

    /**
     * Waits for the first byte, so not to be called on the thread that accepts connections.
     *
     * @return an SSLSocket whose handshake is still to be made, any other socket if the client
     * speaks something else, or null if it has gone without a word. Closing the result closes the
     * accepted socket.
     */
    @Nullable Socket detect(Socket accepted, SSLContext context, int timeoutMs) throws IOException;

    /** For the JDK, where a TLS socket can be told what has been read already. Android's cannot. */
    PlainHttpDetector JDK = new PlainHttpDetector() {
        @Override
        public ServerSocket listen(SSLContext context, int port) throws IOException {
            return new ServerSocket(port);
        }

        @Override
        public @Nullable Socket detect(Socket accepted, SSLContext context, int timeoutMs) throws IOException {
            accepted.setSoTimeout(timeoutMs);
            InputStream input = accepted.getInputStream();
            int first = input.read();
            if (first < 0) return null;
            if (first == TLS_HANDSHAKE) {
                return context.getSocketFactory().createSocket(accepted,
                        new ByteArrayInputStream(new byte[]{(byte) first}), true);
            }
            PushbackInputStream complete = new PushbackInputStream(input, 1);
            complete.unread(first);
            return new SocketWrapper(accepted, complete, accepted.getOutputStream());
        }
    };
}
