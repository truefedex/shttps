package com.phlox.simpleserver.utils;

import android.os.SystemClock;

import com.phlox.server.PlainHttpDetector;
import com.phlox.server.SocketWrapper;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;

import javax.net.ssl.SSLContext;

/**
 * A TLS socket of Android cannot be told what has been read already, so the first byte is looked at
 * without taking it out. TLS clients are served by the same sockets as ever; plain ones get their
 * answer below the TLS socket, which has not sent or read anything by then.
 */
final class PlainHttpDetectorAndroid implements PlainHttpDetector {
    @Override
    public ServerSocket listen(SSLContext context, int port) throws IOException {
        return context.getServerSocketFactory().createServerSocket(port);
    }

    @Override
    public @Nullable Socket detect(Socket accepted, SSLContext context, int timeoutMs) throws IOException {
        SocketDescriptor descriptor = SocketDescriptor.of(accepted);
        if (descriptor == null) return null;
        boolean plain = false;
        try {
            byte[] first = new byte[1];
            if (descriptor.peek(first, SystemClock.elapsedRealtime() + timeoutMs) == 0) return null;
            plain = first[0] != TLS_HANDSHAKE;
            return plain ? new PlainSocket(accepted, descriptor) : accepted;
        } finally {
            if (!plain) descriptor.close();
        }
    }

    private static final class PlainSocket extends SocketWrapper {
        private final SocketDescriptor descriptor;
        private volatile boolean outputShutdown = false;

        PlainSocket(Socket socket, SocketDescriptor descriptor) {
            super(socket, new Input(socket, descriptor), new Output(socket, descriptor));
            this.descriptor = descriptor;
        }

        @Override
        public void shutdownOutput() throws IOException {
            outputShutdown = true;
            descriptor.shutdownOutput();
        }

        @Override
        public boolean isOutputShutdown() {
            return outputShutdown;
        }

        @Override
        public void shutdownInput() {
            //closing does it; the TLS socket has no input before its handshake
        }

        @Override
        public void close() throws IOException {
            try {
                descriptor.close();
            } finally {
                super.close();
            }
        }
    }

    private static long deadlineOf(Socket socket) throws SocketException {
        int timeout = socket.getSoTimeout();
        return timeout == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() + timeout;
    }

    private static final class Input extends InputStream {
        private final Socket socket;
        private final SocketDescriptor descriptor;

        Input(Socket socket, SocketDescriptor descriptor) {
            this.socket = socket;
            this.descriptor = descriptor;
        }

        @Override
        public int read() throws IOException {
            byte[] single = new byte[1];
            return read(single, 0, 1) < 0 ? -1 : single[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            int count = descriptor.read(buffer, offset, length, deadlineOf(socket));
            return count == 0 ? -1 : count;
        }
    }

    private static final class Output extends OutputStream {
        private final Socket socket;
        private final SocketDescriptor descriptor;

        Output(Socket socket, SocketDescriptor descriptor) {
            this.socket = socket;
            this.descriptor = descriptor;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws IOException {
            descriptor.write(buffer, offset, length, deadlineOf(socket));
        }
    }
}
