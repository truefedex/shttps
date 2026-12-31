package com.phlox.simpleserver.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicReference;

@Timeout(30)
public class AbstractDataStreamerTest {

    /** Uncaught on the generator's thread the error would kill the whole process on Android. */
    @Test
    public void outOfMemoryEndsTheStreamAndDoesNotEscapeTheThread() throws Exception {
        AtomicReference<Throwable> uncaught = new AtomicReference<>();
        AtomicReference<Thread> generator = new AtomicReference<>();
        AbstractDataStreamer streamer = new AbstractDataStreamer() {
            @Override
            protected void executeInBackground(Runnable runnable) {
                Thread thread = new Thread(runnable);
                thread.setUncaughtExceptionHandler((t, error) -> uncaught.set(error));
                generator.set(thread);
                thread.start();
            }

            @Override
            protected void generateData(OutputStream output) throws IOException {
                output.write(42);
                throw new OutOfMemoryError("test");
            }
        };
        streamer.startDataGenerationThread();
        try (InputStream input = streamer.getInputStream()) {
            assertEquals(42, input.read());
            assertThrows(IOException.class, input::read, "data that broke off passed for complete");
        }
        generator.get().join();
        assertNull(uncaught.get());
    }

    private interface Generator {
        void generate(OutputStream output) throws Exception;
    }

    private static InputStream stream(Generator generator) {
        AbstractDataStreamer streamer = new AbstractDataStreamer() {
            @Override
            protected void generateData(OutputStream output) throws Exception {
                generator.generate(output);
            }
        };
        streamer.startDataGenerationThread();
        return streamer.getInputStream();
    }

    @Test
    public void completeDataEndsNormallyEvenIfTheGeneratorClosesItsStream() throws Exception {
        try (InputStream input = stream(output -> {
            output.write(new byte[]{1, 2, 3});
            output.close();
            Thread.sleep(100);//the reader is at the end by now, and must not take it for a failure
        })) {
            assertArrayEquals(new byte[]{1, 2, 3}, input.readAllBytes());
            assertEquals(-1, input.read());
        }
    }

    @Test
    public void failureReachesTheReader() throws Exception {
        try (InputStream input = stream(output -> {
            output.write(new byte[]{1, 2, 3});
            throw new IllegalStateException("test");
        })) {
            assertThrows(IOException.class, input::readAllBytes);
        }
    }
}
