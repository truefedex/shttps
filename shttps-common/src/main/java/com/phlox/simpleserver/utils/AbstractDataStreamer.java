package com.phlox.simpleserver.utils;

import com.phlox.server.utils.SHTTPSLoggerProxy;

import java.io.FilterInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.Pipe;
import java.nio.channels.WritableByteChannel;
import java.util.concurrent.atomic.AtomicBoolean;

public abstract class AbstractDataStreamer {
    private Pipe pipe;
    private Pipe.SinkChannel sinkChannel;
    private Pipe.SourceChannel sourceChannel;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final int bufferSize;
    //set before the sink is closed, so whoever sees the end of the data knows whether it is all
    private volatile boolean completed = false;

    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());

    public AbstractDataStreamer() {
        this(2 * 1024 * 1024); // 2MB buffer - increased from 1MB
    }

    public AbstractDataStreamer(int bufferSize) {
        this.bufferSize = bufferSize;
    }

    private void setupPipe() throws IOException {
        pipe = Pipe.open();
        sinkChannel = pipe.sink();
        sourceChannel = pipe.source();
        
        // Configure channels for better performance
        sinkChannel.configureBlocking(true); // Keep blocking for simplicity
        sourceChannel.configureBlocking(true);
    }

    protected void executeInBackground(Runnable runnable) {
        new Thread(runnable, "DataStreamer-" + getClass().getSimpleName()).start();
    }

    public void startDataGenerationThread() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("Data generation thread is already started");
        }
        
        try {
            setupPipe();
        } catch (IOException e) {
            logger.e("Error creating pipe", e);
            started.set(false);
            throw new RuntimeException("Failed to setup pipe", e);
        }
        
        executeInBackground(() -> {
            try {
                generateAndCloseSink();
            } catch (OutOfMemoryError e) {
                //uncaught on this thread it would take the whole process down on Android
                try {
                    logger.e("Out of memory while generating data", e);
                } catch (OutOfMemoryError ignored) {
                    //logging allocates as well
                }
            }
        });
    }

    private void generateAndCloseSink() {
        try {
            // Create a WritableByteChannel wrapper for the sink
            WritableByteChannel outputChannel = new WritableByteChannel() {
                @Override
                public int write(ByteBuffer src) throws IOException {
                    return sinkChannel.write(src);
                }

                @Override
                public boolean isOpen() {
                    return sinkChannel.isOpen();
                }

                @Override
                public void close() {
                    //not the sink: a generator that closes its stream (a zip has to) is not done
                    //until it returns, and the reader must not see the end before that is known
                }
            };
            
            // Create OutputStream adapter for the channel
            OutputStream output = Channels.newOutputStream(outputChannel);
            generateData(output);
            completed = true;
        } catch (Exception e) {
            logger.e("Error generating data", e);
        } finally {
            try {
                if (sinkChannel != null && sinkChannel.isOpen()) {
                    sinkChannel.close();
                }
            } catch (IOException e) {
                logger.e("Error closing sink channel", e);
            }
        }
    }

    /** Writes the data. Whoever reads it gets an error at the end of it if this one fails. */
    protected abstract void generateData(OutputStream output) throws Exception;

    /**
     * The generated data. Reading past what has been produced by a {@link #generateData} that
     * failed throws instead of reporting the end: data that broke off must not pass for complete.
     */
    public InputStream getInputStream() {
        if (!started.get()) {
            throw new IllegalStateException("Data generation thread has not been started");
        }
        
        return new FilterInputStream(Channels.newInputStream(sourceChannel)) {
            @Override
            public int read() throws IOException {
                return checkEnd(super.read());
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                return checkEnd(super.read(buffer, offset, length));
            }

            private int checkEnd(int result) throws IOException {
                if (result == -1 && !completed) {
                    throw new IOException("The data broke off: its generation has failed");
                }
                return result;
            }
        };
    }
}

