package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** When the provider is talked to and when it is left alone, on a clock of the test's own. */
@Timeout(30)
public class DdnsUpdaterTest {
    private static final long MINUTE = 60_000;
    private static final long DAY = 24 * 60 * MINUTE;
    private static final String SECRET = "t0ken-s3cret";

    private final SHTTPSConfig config = new TestDBEnvironment.Config();
    private final List<String> updates = Collections.synchronizedList(new ArrayList<>());
    private final List<String> agents = Collections.synchronizedList(new ArrayList<>());
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private volatile String externalAddress = "203.0.113.1";
    private volatile int code = 200;
    private volatile String answer = "OK";
    private volatile boolean providerReachable = true;
    private volatile boolean wifi = true;
    private volatile Runnable duringUpdate = () -> {};
    private volatile int statusChanges = 0;
    private long now = 1_800_000_000_000L;

    private final DdnsHttp http = (method, url, userAgent, authorization, json) -> {
        for (String service : ExternalAddressDetector.SERVICES) {
            if (url.equals(service)) {
                if (externalAddress == null) throw new IOException("offline");
                return new DdnsHttp.Response(200, externalAddress + "\n", null);
            }
        }
        updates.add(url);
        agents.add(userAgent);
        duringUpdate.run();
        if (!providerReachable) throw new IOException("cannot connect to " + url);
        return new DdnsHttp.Response(code, answer, null);
    };
    private final DdnsUpdater.Clock clock = new DdnsUpdater.Clock() {
        @Override public long wallMillis() { return now; }
        @Override public long steadyMillis() { return now; }
    };
    private final DdnsUpdater.Host host = new DdnsUpdater.Host() {
        @Override public boolean isNetworkSuitable() { return wifi; }
        @Override public void onStatusChanged() { statusChanges++; }
    };

    @BeforeEach
    void setUp() {
        SHTTPSLoggerProxy.setFactory(tag -> new SHTTPSLoggerProxy.EmptyLogger() {
            @Override public void e(String message) { log.add(message); }
            @Override public void e(String message, Throwable t) { log.add(message + t); }
            @Override public void i(String message) { log.add(message); }
            @Override public void w(String message) { log.add(message); }
            @Override public void w(String message, Throwable t) { log.add(message + t); }
            @Override public void d(String message) { log.add(message); }
            @Override public void stackTrace(Throwable t) { log.add(t.toString()); }
        });
        config.setDdnsEnabled(true);
        config.setExternalHost("myhome.duckdns.org");
        config.setDdnsSecret(SECRET);
    }

    @AfterEach
    void nothingSecretWasLoggedOrStored() {
        SHTTPSLoggerProxy.setFactory(tag -> new SHTTPSLoggerProxy.EmptyLogger());
        for (String line : log) assertFalse(line.contains(SECRET), line);
        assertFalse(config.getDdnsState().contains(SECRET), config.getDdnsState());
    }

    private DdnsUpdater updater() {
        return new DdnsUpdater(config, host, "1.2", http, clock, null);
    }

    @Test
    void theProviderHearsOnlyAboutANewAddress() {
        DdnsUpdater updater = updater();
        assertEquals(DdnsUpdater.CHECK_INTERVAL_MS, updater.runCycle());
        assertEquals(1, updates.size());
        assertEquals("203.0.113.1", updater.getStatus().address);
        assertEquals(now, updater.getStatus().updatedAt);
        assertNull(updater.getStatus().error);
        assertFalse(updater.getStatus().busy);
        assertTrue(statusChanges > 0);

        now += 10 * MINUTE;
        updater.runCycle();
        assertEquals(1, updates.size(), "nothing has changed");

        externalAddress = "203.0.113.2";
        updater.runCycle();
        assertEquals(2, updates.size());
        assertTrue(updates.get(1).endsWith("ip=203.0.113.2"), updates.get(1));
    }

    @Test
    void cloudflareHearsOnlyAboutANewAddress() throws Exception {
        FakeCloudflare cloudflare = new FakeCloudflare();
        String zone = cloudflare.addZone("example.com", "active");
        cloudflare.addRecord(zone, "A", "home.example.com", "198.51.100.1");
        config.setExternalHost("home.example.com");
        config.setDdnsProvider(DdnsProvider.CLOUDFLARE);
        config.setDdnsSecret(FakeCloudflare.TOKEN);
        DdnsHttp both = (method, url, userAgent, authorization, json) -> {
            if (!url.startsWith(FakeCloudflare.API)) return http.send(method, url, userAgent, authorization, json);
            try {
                String body = cloudflare.answer(method, url, authorization, json);
                return new DdnsHttp.Response(cloudflare.lastStatus(), body, null);
            } catch (Exception e) {
                throw new IOException(e);
            }
        };
        DdnsUpdater updater = new DdnsUpdater(config, host, "1.2", both, clock, null);
        updater.runCycle();
        assertNull(updater.getStatus().error);
        assertEquals(List.of("203.0.113.1"), cloudflare.contents("A", "home.example.com"));
        int requests = cloudflare.log.size();
        now += 10 * MINUTE;
        updater.runCycle();
        assertEquals(requests, cloudflare.log.size(), "nothing has changed");

        cloudflare.mayEdit = false;
        externalAddress = "203.0.113.2";
        updater.runCycle();
        assertEquals(DdnsError.BAD_AUTH, updater.getStatus().error);
        for (String line : log) assertFalse(line.contains(FakeCloudflare.TOKEN), line);
        assertFalse(config.getDdnsState().contains(FakeCloudflare.TOKEN));
    }

    @Test
    void aRestartIsNotAnUpdate() {
        updater().runCycle();
        DdnsUpdater second = updater();
        assertEquals("203.0.113.1", second.getStatus().address, "known before the first cycle already");
        second.runCycle();
        assertEquals(1, updates.size());
    }

    @Test
    void anotherNameOrProviderIsAnUpdate() {
        updater().runCycle();
        config.setExternalHost("other.duckdns.org");
        updater().runCycle();
        assertEquals(2, updates.size());
        config.setDdnsProvider(DdnsProvider.DESEC);
        answer = "good";
        updater().runCycle();
        assertEquals(3, updates.size());
    }

    @Test
    void theRecordIsRefreshedOnceInAWhile() {
        DdnsUpdater updater = updater();
        updater.runCycle();
        now += 24 * DAY;
        updater.runCycle();
        assertEquals(1, updates.size());
        now += 2 * DAY;
        updater.runCycle();
        assertEquals(2, updates.size());
        updater.runCycle();
        assertEquals(2, updates.size());
    }

    @Test
    void aRefusalIsFinalUntilTheUserSaysOtherwise() {
        answer = "KO";
        DdnsUpdater updater = updater();
        updater.runCycle();
        assertEquals(DdnsError.REJECTED, updater.getStatus().error);
        assertNull(updater.getStatus().address);
        for (int i = 0; i < 5; i++) {
            now += DAY;
            externalAddress = "203.0.113.1" + i;
            updater.runCycle();
        }
        assertEquals(1, updates.size());
        assertEquals(DdnsError.REJECTED, updater.getStatus().error);

        answer = "OK";
        updater.updateNow();
        updater.runCycle();
        assertEquals(2, updates.size());
        assertNull(updater.getStatus().error);
    }

    @Test
    void updateNowSendsAnUnchangedAddressOnce() {
        DdnsUpdater updater = updater();
        updater.runCycle();
        updater.updateNow();
        updater.runCycle();
        updater.runCycle();
        assertEquals(2, updates.size());
    }

    @Test
    void aFailingProviderIsLeftAloneForHalfAnHour() {
        code = 503;
        DdnsUpdater updater = updater();
        updater.runCycle();
        assertEquals(DdnsError.PROVIDER_FAILURE, updater.getStatus().error);
        now += 10 * MINUTE;
        externalAddress = "203.0.113.9";
        updater.runCycle();
        now += 19 * MINUTE;
        assertEquals(MINUTE, updater.runCycle(), "back as soon as the wait is over");
        assertEquals(1, updates.size());
        assertEquals(DdnsError.PROVIDER_FAILURE, updater.getStatus().error);
        now += MINUTE;
        code = 200;
        updater.runCycle();
        assertEquals(2, updates.size());
        assertNull(updater.getStatus().error);
    }

    @Test
    void withoutAConnectionTheAttemptsGetRarer() {
        providerReachable = false;
        DdnsUpdater updater = updater();
        assertEquals(MINUTE, updater.runCycle());
        assertEquals(5 * MINUTE, updater.runCycle());
        externalAddress = null;
        assertEquals(15 * MINUTE, updater.runCycle());
        assertEquals(30 * MINUTE, updater.runCycle());
        assertEquals(30 * MINUTE, updater.runCycle());
        assertEquals(DdnsError.NO_CONNECTION, updater.getStatus().error);
        providerReachable = true;
        externalAddress = "203.0.113.1";
        assertEquals(DdnsUpdater.CHECK_INTERVAL_MS, updater.runCycle());
        providerReachable = false;
        updater.updateNow();
        assertEquals(MINUTE, updater.runCycle(), "counted anew after a success");
    }

    @Test
    void anotherNetworkIsCountedAnew() {
        externalAddress = null;
        DdnsUpdater updater = updater();
        assertEquals(MINUTE, updater.runCycle());
        updater.onNetworkChanged();
        assertEquals(MINUTE, updater.runCycle());
        assertEquals(5 * MINUTE, updater.runCycle());
    }

    @Test
    void aPageOfACaptivePortalIsNotAnAddress() {
        externalAddress = "<html>Please log in</html>";
        DdnsUpdater updater = updater();
        updater.runCycle();
        externalAddress = "10.0.0.5";
        updater.runCycle();
        assertTrue(updates.isEmpty());
        assertEquals(DdnsError.NO_CONNECTION, updater.getStatus().error);
    }

    @Test
    void theNameDoesNotFollowThePhoneOntoAMobileNetwork() {
        DdnsUpdater updater = updater();
        updater.runCycle();
        wifi = false;
        externalAddress = "198.51.100.1";
        updater.runCycle();
        updater.updateNow();
        updater.runCycle();
        assertEquals(1, updates.size());
        assertEquals(DdnsError.WAITING_FOR_WIFI, updater.getStatus().error);
        assertEquals("203.0.113.1", updater.getStatus().address);
        wifi = true;
        externalAddress = "203.0.113.1";
        updater.runCycle();
        assertEquals(1, updates.size());
        assertNull(updater.getStatus().error);
    }

    @Test
    void incompleteSettingsNeverLeaveTheDevice() {
        config.setDdnsSecret("");
        externalAddress = null;
        DdnsUpdater updater = updater();
        updater.runCycle();
        assertEquals(DdnsError.BAD_SETTINGS, updater.getStatus().error);
        assertTrue(updates.isEmpty());
    }

    @Test
    void onlyNoIpIsToldWhoMaintainsTheClient() {
        DdnsUpdater updater = updater();
        updater.runCycle();
        assertFalse(agents.get(0).contains("@"), agents.get(0));
        config.setDdnsProvider(DdnsProvider.NOIP);
        config.setDdnsUsername("me");
        answer = "good";
        updater().runCycle();
        assertTrue(agents.get(1).matches("Phlox SHTTPS/\\S+-1\\.2 \\S+@\\S+"), agents.get(1));
    }

    @Test
    void aStopDuringAnUpdateLeavesNothingBehind() {
        DdnsUpdater updater = updater();
        duringUpdate = updater::stop;
        updater.runCycle();
        assertEquals(1, updates.size());
        assertEquals("", config.getDdnsState());
        assertNull(updater.getStatus().address);
    }

    @Test
    void damagedStateCountsAsNone() {
        config.setDdnsState("{nonsense");
        updater().runCycle();
        assertEquals(1, updates.size());
    }

    @Test
    void theRealThreadRunsAndCanBeStoppedInTheMiddleOfARequest() throws Exception {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
        CountDownLatch inRequest = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        duringUpdate = () -> {
            inRequest.countDown();
            boolean interrupted = false;
            //like a socket, which does not care about an interrupt
            while (true) {
                try {
                    release.await();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        };
        DdnsUpdater updater = new DdnsUpdater(config, host, "1.2", http, clock, executor);
        updater.start();
        assertTrue(inRequest.await(10, TimeUnit.SECONDS));
        assertTrue(updater.getStatus().busy);
        long before = System.nanoTime();
        updater.stop();
        assertTrue(System.nanoTime() - before < TimeUnit.SECONDS.toNanos(2), "stop() waited for the request");
        release.countDown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        assertEquals("", config.getDdnsState());
    }

    @Test
    void aWakeUpDuringACycleIsNotLost() throws Exception {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
        CountDownLatch second = new CountDownLatch(2);
        DdnsUpdater updater = new DdnsUpdater(config, host, "1.2", http, clock, executor);
        duringUpdate = () -> {
            second.countDown();
            if (second.getCount() == 1) updater.updateNow();
        };
        updater.start();
        assertTrue(second.await(10, TimeUnit.SECONDS), "the click in the middle of a cycle was ignored");
        updater.stop();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }
}
