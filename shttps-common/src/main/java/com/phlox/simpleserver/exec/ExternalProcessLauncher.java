package com.phlox.simpleserver.exec;

import com.phlox.server.request.Request;
import com.phlox.server.responses.Response;
import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.server.utils.Utils;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.auth.User;
import com.phlox.simpleserver.utils.AbstractDataStreamer;

import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

public abstract class ExternalProcessLauncher {

    /**
     * Destroys the process forcibly when the runtime supports it (Java 8+ / Android API 26+),
     * otherwise calls {@link Process#destroy()}. Uses reflection so the same code works on
     * Android with min API &lt; 26 where {@link Process#destroyForcibly()} is not available.
     */
    protected static void destroyProcessForcibly(Process process) {
        try {
            Method method = Process.class.getMethod("destroyForcibly");
            method.invoke(process);
        } catch (Exception e) {
            process.destroy();
        }
    }

    /**
     * Starts a daemon thread that reads the process's stderr and logs each line to the given logger.
     * Call this instead of {@link ProcessBuilder#redirectErrorStream(boolean) redirectErrorStream(true)}.
     */
    protected static void startStderrLoggerThread(Process process, SHTTPSLoggerProxy.Logger logger, String threadName) {
        InputStream err = process.getErrorStream();
        Thread t = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(err))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    logger.w(line);
                }
            } catch (Exception e) {
                logger.stackTrace(e);
            }
        }, threadName);
        t.setDaemon(true);
        t.start();
    }
    protected final File cgiFolder;
    protected final SHTTPSConfig config;

    public ExternalProcessLauncher(File cgiFolder, SHTTPSConfig config) {
        this.cgiFolder = cgiFolder;
        this.config = config;
    }

    /**
     * Launches an external process for the given request.
     * @param executionTimeout Max time in milliseconds before the process is forcibly destroyed; null for no limit.
     */
    abstract Response launch(Request request, String executeWith, File cgiScriptFile, User user,
                            @Nullable Integer executionTimeout) throws Exception;

    /**
     * Destroys the process if it is still running after {@code executionTimeout} milliseconds.
     *
     * @return set to true once that has happened; never set if there is no limit
     */
    protected static AtomicBoolean startTimeoutThread(Process process, @Nullable Integer executionTimeout,
                                                      String threadName) {
        AtomicBoolean timedOut = new AtomicBoolean(false);
        if (executionTimeout == null || executionTimeout <= 0) {
            return timedOut;
        }
        Thread timeoutThread = new Thread(() -> {
            try {
                Thread.sleep(executionTimeout);
                if (process.isAlive()) {
                    timedOut.set(true);
                    destroyProcessForcibly(process);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, threadName);
        timeoutThread.setDaemon(true);
        timeoutThread.start();
        return timedOut;
    }

    protected static class ProcessDataStreamer extends AbstractDataStreamer {
        private final Process process;
        private final InputStream processInputStream;
        private final AtomicBoolean timedOut;

        public ProcessDataStreamer(Process process, InputStream processInputStream, AtomicBoolean timedOut) {
            super();
            this.process = process;
            this.processInputStream = processInputStream;
            this.timedOut = timedOut;
        }

        @Override
        protected void generateData(OutputStream output) throws Exception {
            try {
                // Copy remaining data from process input stream to output
                Utils.copyStream(processInputStream, output);
                //asked here and not after the wait below: a script that has closed its output is
                //done with it, however long it goes on doing something else
                if (timedOut.get()) {
                    throw new IOException("The process was stopped by its execution time limit");
                }
            } finally {
                //if the client is gone nobody reads the output any more, and a process with more
                //to say would block on it - and this thread on the process - forever
                try {
                    processInputStream.close();
                } catch (IOException ignored) {
                }
                // Wait for process to complete and cleanup
                try {
                    process.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
