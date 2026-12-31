package com.phlox.simpleserver.utils;

import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import org.jetbrains.annotations.Nullable;

import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.WeakHashMap;

/** What is below a socket: the bytes as they come from the network, whatever the socket makes of them. */
final class SocketDescriptor implements Closeable {
    /** Closing the socket does not wake up those who wait here, so they look after it themselves. */
    private static final int CLOSED_CHECK_INTERVAL_MS = 500;
    /** See {@link #of}. */
    private static final Map<Socket, ParcelFileDescriptor> BORROWED = new WeakHashMap<>();

    private final Socket socket;
    private final ParcelFileDescriptor parcel;

    private SocketDescriptor(Socket socket, ParcelFileDescriptor parcel) {
        this.socket = socket;
        this.parcel = parcel;
    }

    /** @return null if the socket is closed */
    static @Nullable SocketDescriptor of(Socket socket) {
        ParcelFileDescriptor parcel;
        if (isCopy()) {
            parcel = ParcelFileDescriptor.fromSocket(socket);
        } else {
            //closing it would close the socket, and so would its finalizer: there may be only one
            //of them, and it has to stay for as long as the socket does
            synchronized (BORROWED) {
                parcel = BORROWED.get(socket);
                if (parcel == null) {
                    parcel = ParcelFileDescriptor.fromSocket(socket);
                    if (parcel != null) BORROWED.put(socket, parcel);
                }
            }
        }
        return parcel == null ? null : new SocketDescriptor(socket, parcel);
    }

    private static boolean isCopy() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }

    private FileDescriptor get() {
        return parcel.getFileDescriptor();
    }

    /** @param deadline in terms of {@link SystemClock#elapsedRealtime()} */
    private void await(int event, long deadline) throws IOException, ErrnoException {
        while (true) {
            if (socket.isClosed()) throw new SocketException("Socket closed");
            long left = deadline - SystemClock.elapsedRealtime();
            if (left <= 0) throw new SocketTimeoutException();
            StructPollfd poll = new StructPollfd();
            poll.fd = get();
            poll.events = (short) event;
            if (Os.poll(new StructPollfd[]{poll}, (int) Math.min(left, CLOSED_CHECK_INTERVAL_MS)) > 0) return;
        }
    }

    /**
     * Waits for bytes and leaves them where they are.
     *
     * @return how many there are, at most what fits into the buffer; 0 at the end of the stream
     */
    int peek(byte[] buffer, long deadline) throws IOException {
        return receive(buffer, 0, buffer.length, OsConstants.MSG_PEEK, deadline);
    }

    /** @return 0 at the end of the stream */
    int read(byte[] buffer, int offset, int length, long deadline) throws IOException {
        return receive(buffer, offset, length, 0, deadline);
    }

    private int receive(byte[] buffer, int offset, int length, int flags, long deadline) throws IOException {
        while (true) {
            try {
                await(OsConstants.POLLIN, deadline);
                return Os.recvfrom(get(), buffer, offset, length, flags, null);
            } catch (ErrnoException e) {
                if (!isTemporary(e)) throw toIOException(e);
            }
        }
    }

    void write(byte[] buffer, int offset, int length, long deadline) throws IOException {
        while (length > 0) {
            try {
                await(OsConstants.POLLOUT, deadline);
                int count = Os.write(get(), buffer, offset, length);
                offset += count;
                length -= count;
            } catch (ErrnoException e) {
                if (!isTemporary(e)) throw toIOException(e);
            }
        }
    }

    void shutdownOutput() throws IOException {
        try {
            Os.shutdown(get(), OsConstants.SHUT_WR);
        } catch (ErrnoException e) {
            throw toIOException(e);
        }
    }

    private static boolean isTemporary(ErrnoException e) {
        return e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR;
    }

    private static IOException toIOException(ErrnoException e) {
        SocketException result = new SocketException(e.errno == OsConstants.ECONNRESET ?
                "Connection reset" : e.getMessage());
        result.initCause(e);
        return result;
    }

    /** Leaves the socket open. */
    @Override
    public void close() throws IOException {
        if (isCopy()) parcel.close();
    }
}
