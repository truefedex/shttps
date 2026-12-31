package com.phlox.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.handlers.RequestHandler;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.StandardResponses;
import com.phlox.server.testutil.CallbackAdapter;
import com.phlox.server.testutil.RawHttpClient;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * An OutOfMemoryError must cost at most one connection. Uncaught on any thread it kills the whole
 * process on Android, so every test here also checks that none got out.
 */
@Timeout(30)
public class SimpleHttpServerOutOfMemoryTest {
    private static final RequestHandler OK = (context, request) -> StandardResponses.OK("ok");

    private final BlockingQueue<Throwable> uncaught = new LinkedBlockingQueue<>();
    private Thread.UncaughtExceptionHandler previousHandler;
    private SimpleHttpServer server;
    private int port;

    /** Fails as many accept() calls as it is told to, the way the reported crash did. */
    private static class FailingServerSocket extends ServerSocket {
        final AtomicInteger failures;

        FailingServerSocket(int failures) throws IOException {
            super(0, 50, InetAddress.getLoopbackAddress());
            this.failures = new AtomicInteger(failures);
        }

        @Override
        public Socket accept() throws IOException {
            failOnce(failures);
            return super.accept();
        }
    }

    private static void failOnce(AtomicInteger failures) {
        if (failures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new OutOfMemoryError("test");
        }
    }

    @BeforeEach
    public void watchUncaught() {
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> uncaught.add(error));
    }

    @AfterEach
    public void stop() {
        if (server != null) {
            server.stopListen();
        }
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
    }

    private void start(ServerSocket socket, SimpleHttpServer.Callback callback) {
        server = new SimpleHttpServer(OK, callback);
        server.outOfMemoryPauseMilliseconds = 10;
        listen(socket);
    }

    private void listen(ServerSocket socket) {
        port = socket.getLocalPort();
        server.startListen(socket);
    }

    private void assertServes() throws IOException {
        try (RawHttpClient client = new RawHttpClient(port)) {
            RawHttpClient.Response response = client.get("/");
            assertNotNull(response);
            assertEquals(200, response.code);
        }
        assertTrue(uncaught.isEmpty(), () -> "uncaught: " + uncaught);
    }

    private void assertDropped() throws IOException {
        try (RawHttpClient client = new RawHttpClient(port)) {
            client.setReadTimeout(5000);
            assertTrue(client.isClosedByServer());
        }
    }

    @Test
    public void acceptRunningOutOfMemoryDoesNotStopTheServer() throws Exception {
        FailingServerSocket socket = new FailingServerSocket(3);
        start(socket, null);
        assertServes();
        assertEquals(0, socket.failures.get());
    }

    @Test
    public void lastingOutOfMemoryStopsTheServerTheUsualWay() throws Exception {
        CountDownLatch stopped = new CountDownLatch(1);
        AtomicInteger closeFailures = new AtomicInteger(1);
        FailingServerSocket socket = new FailingServerSocket(Integer.MAX_VALUE) {
            @Override
            public void close() throws IOException {
                super.close();
                failOnce(closeFailures);
            }
        };
        server = new SimpleHttpServer(OK, new CallbackAdapter() {
            @Override
            public void onServerStarted() {
                throw new OutOfMemoryError("test");
            }

            @Override
            public void onServerStopped() {
                stopped.countDown();
                throw new OutOfMemoryError("test");
            }
        });
        server.outOfMemoryPauseMilliseconds = 1;
        server.maxOutOfMemoryErrorsInARow = 5;
        listen(socket);
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
        server.joinListenThread();
        assertEquals(5, Integer.MAX_VALUE - socket.failures.get());
        assertTrue(socket.isClosed());
        assertEquals(0, closeFailures.get());
        assertFalse(server.isListenThreadRunning());
        assertTrue(uncaught.isEmpty(), () -> "uncaught: " + uncaught);
    }

    @Test
    public void newConnectionCallbackRunningOutOfMemoryCostsOneConnection() throws Exception {
        AtomicInteger failures = new AtomicInteger(1);
        start(new FailingServerSocket(0), new CallbackAdapter() {
            @Override
            public void onNewConnection(Socket socket, long connectionId) {
                failOnce(failures);
            }
        });
        assertDropped();
        assertServes();
    }

    @Test
    public void threadThatCanNotBeStartedCostsOneConnectionAndNoSlot() throws Exception {
        server = new SimpleHttpServer(OK, null);
        server.maxConnections = 1;
        AtomicInteger failures = new AtomicInteger(1);
        ThreadFactory real = server.threadPoolExecutor.getThreadFactory();
        server.threadPoolExecutor.setThreadFactory(task -> {
            failOnce(failures);
            return real.newThread(task);
        });
        listen(new FailingServerSocket(0));
        assertDropped();
        //with a leaked slot this one would be over the limit
        assertServes();
    }

    @Test
    public void servingRunningOutOfMemoryCostsOneConnection() throws Exception {
        AtomicInteger failures = new AtomicInteger(1);
        BlockingQueue<String> closeReasons = new LinkedBlockingQueue<>();
        start(new FailingServerSocket(0), new CallbackAdapter() {
            @Override
            public void onConnectionRequest(RequestContext context, Request request) {
                failOnce(failures);
            }

            @Override
            public void onConnectionClosed(Socket socket, String reason, long connectionId) {
                closeReasons.add(String.valueOf(reason));
            }
        });
        try (RawHttpClient client = new RawHttpClient(port)) {
            client.send("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n");
            assertTrue(client.isClosedByServer());
        }
        assertEquals(SimpleHttpServer.CLOSE_REASON_OUT_OF_MEMORY, closeReasons.poll(5, TimeUnit.SECONDS));
        assertServes();
    }

    @Test
    public void trackingCallbackRunningOutOfMemoryLeavesNoTrackedSocket() throws Exception {
        AtomicInteger failures = new AtomicInteger(1);
        start(new FailingServerSocket(0), new CallbackAdapter() {
            @Override
            public void onConnectionTracked(Socket socket, long connectionId) {
                failOnce(failures);
            }
        });
        assertDropped();
        //the socket is untracked before it is closed, and the client has seen it closed
        assertFalse(server.hasOpenConnections());
        assertServes();
    }
}
