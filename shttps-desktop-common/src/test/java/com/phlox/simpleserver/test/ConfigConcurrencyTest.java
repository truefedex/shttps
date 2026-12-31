package com.phlox.simpleserver.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.phlox.server.SHTTPSConfigImpl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** The user interface and the DDNS thread write into the same config, each at its own time. */
@Timeout(60)
public class ConfigConcurrencyTest {
    @Test
    void nothingIsLostWhenSeveralThreadsWrite(@TempDir Path temp) throws Exception {
        Path file = temp.resolve("config.json");
        SHTTPSConfigImpl config = new SHTTPSConfigImpl(file.toFile());
        int threads = 6, keys = 40;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int thread = t;
                done.add(pool.submit(() -> {
                    for (int k = 0; k < keys; k++) config.setInt("test_" + thread + "_" + k, k);
                }));
            }
            for (Future<?> future : done) future.get();
        } finally {
            pool.shutdownNow();
        }
        SHTTPSConfigImpl reread = new SHTTPSConfigImpl(file.toFile());
        for (int t = 0; t < threads; t++) {
            for (int k = 0; k < keys; k++) assertEquals(k, reread.getInt("test_" + t + "_" + k, -1));
        }
    }
}
