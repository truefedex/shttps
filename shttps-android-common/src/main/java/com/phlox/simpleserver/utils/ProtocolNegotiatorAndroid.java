package com.phlox.simpleserver.utils;

import android.os.Build;
import android.os.SystemClock;

import com.phlox.server.ClientHello;
import com.phlox.server.ProtocolNegotiator;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/**
 * Android asks for the certificate before it looks at the protocols (ALPN) the client offers, so the
 * first message of the client is read here without taking it out of the socket.
 */
final class ProtocolNegotiatorAndroid implements ProtocolNegotiator {
    private static final int TIMEOUT_MS = 10_000;
    private static final int PAUSE_MS = 20;

    /** Set while the handshake is made, which asks for the certificate on the same thread. */
    private final ThreadLocal<Boolean> requested = new ThreadLocal<>();

    @Override
    public boolean negotiate(SSLSocket socket, String protocol) throws IOException {
        if (!offers(socket, protocol)) return false;
        accept(socket, protocol);
        requested.set(true);
        try {
            socket.startHandshake();
        } finally {
            requested.remove();
        }
        return true;
    }

    @Override
    public boolean isRequested(Socket socket, String protocol) {
        return requested.get() != null;
    }

    private static boolean offers(Socket socket, String protocol) throws IOException {
        SocketDescriptor descriptor = SocketDescriptor.of(socket);
        if (descriptor == null) return false;
        try {
            long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
            byte[] buffer = new byte[ClientHello.MAX_LENGTH];
            while (true) {
                int length = descriptor.peek(buffer, deadline);
                if (length == 0) return false;//closed by the client
                ClientHello.Answer answer = ClientHello.offers(buffer, length, protocol);
                if (answer != ClientHello.Answer.INCOMPLETE) return answer == ClientHello.Answer.YES;
                //what is there already would end the next wait at once
                SystemClock.sleep(PAUSE_MS);
            }
        } finally {
            descriptor.close();
        }
    }

    private static void accept(SSLSocket socket, String protocol) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setApplicationProtocols(new String[]{protocol});
            socket.setSSLParameters(parameters);
            return;
        }
        //there is no public way before Android 10; this is the one OkHttp has always used
        byte[] name = protocol.getBytes(StandardCharsets.US_ASCII);
        byte[] list = new byte[name.length + 1];
        list[0] = (byte) name.length;
        System.arraycopy(name, 0, list, 1, name.length);
        try {
            Method method = socket.getClass().getMethod("setAlpnProtocols", byte[].class);
            method.setAccessible(true);
            method.invoke(socket, (Object) list);
        } catch (ReflectiveOperationException e) {
            throw new IOException(e);
        }
    }
}
