package com.phlox.simpleserver.acme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.ddns.DdnsProvider;
import com.phlox.simpleserver.ddns.FakeCloudflare;
import com.phlox.simpleserver.tls.IssuedCertificate;
import com.phlox.simpleserver.tls.ServerCertificate;
import com.phlox.simpleserver.tls.ServerKeyStore;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

class AcmeUpdaterTest {
    private static final long MINUTE = 60_000L;
    private static final long DAY = 24 * 60 * MINUTE;

    private final TestDBEnvironment.Config config = new TestDBEnvironment.Config();
    private FakeInternet internet;
    private long now = System.currentTimeMillis();
    private final List<Long> pauses = new ArrayList<>();
    private int certificateChanges = 0;
    private final List<AcmeStatus.Step> steps = new ArrayList<>();
    private AcmeUpdater updater;
    private boolean portSupported = true;
    private X509Certificate answering;

    @BeforeEach
    void setUp() throws Exception {
        internet = new FakeInternet();
        config.setAcmeDirectory(FakeInternet.DIRECTORY);
        config.setAcmeEnabled(true);
        config.setAcmeTermsAccepted(true);
        useDuckDns("home.duckdns.org");
        updater = create();
    }

    private void useDuckDns(String host) {
        config.setExternalHost(host);
        config.setDdnsProvider(DdnsProvider.DUCKDNS);
        config.setDdnsSecret("duck-token");
    }

    private void useDeSec(String host) {
        config.setExternalHost(host);
        config.setDdnsProvider(DdnsProvider.DESEC);
        config.setDdnsSecret("desec-token");
    }

    /** As after a restart of the server. */
    private AcmeUpdater create() {
        AcmeUpdater[] created = new AcmeUpdater[1];
        created[0] = new AcmeUpdater(config, new AcmeUpdater.Host() {
            @Override public void onStatusChanged() {
                AcmeStatus.Step step = created[0].getStatus().step;
                if (step != null) steps.add(step);
            }
            @Override public void onCertificateChanged() { certificateChanges++; }
            @Override public Closeable answerProtocol(String protocol, KeyStore keyStore, String keyPassword)
                    throws GeneralSecurityException {
                if (!portSupported) return null;
                assertNull(answering);
                assertEquals("acme-tls/1", protocol);
                answering = (X509Certificate) keyStore.getCertificate("shttps");
                assertNotNull(keyStore.getKey("shttps", keyPassword.toCharArray()));
                return () -> answering = null;
            }
        }, "1.0", internet, new AcmeUpdater.Clock() {
            @Override public long wallMillis() { return now; }
            @Override public void sleep(long millis) {
                pauses.add(millis);
                pass(millis);
            }
        }, null);
        return created[0];
    }

    private void pass(long millis) {
        now += millis;
        internet.now = Instant.ofEpochMilli(now);
    }

    private AcmeError run() throws Exception {
        updater.runCycle();
        assertFalse(updater.getStatus().isBusy());
        return updater.getStatus().error;
    }

    @Test
    void obtainsACertificateThroughDuckDns() throws Exception {
        assertNull(run());
        IssuedCertificate stored = IssuedCertificate.load(config);
        assertNotNull(stored);
        assertEquals(List.of(internet.issued.get(0), internet.authority.certificate), stored.chain);
        assertEquals(1, certificateChanges);
        assertEquals(List.of(AcmeStatus.Step.CONNECTING, AcmeStatus.Step.WAITING_FOR_DNS, AcmeStatus.Step.VALIDATING,
                AcmeStatus.Step.ISSUING), steps);
        assertEquals(DnsTxtRecord.DELAY_MS, pauses.get(0));
        assertTrue(internet.txt.isEmpty(), "the record is removed");
        assertNull(config.getAcmePending());

        ServerCertificate used = ServerCertificate.of(config);
        assertEquals(ServerKeyStore.Source.LETS_ENCRYPT, used.source);
        assertEquals(internet.issued.get(0), used.certificate);
        assertNull(used.getMissingDomainName(config));
        assertNull(config.getGeneratedTLSCert(), "no self-signed one is needed");
    }

    /** Without "txt" DuckDNS would remove the address of the name instead. */
    @Test
    void theRequestsToDuckDnsAreTheDocumentedOnes() throws Exception {
        run();
        List<String> requests = internet.log.stream().filter(it -> it.contains("duckdns")).toList();
        assertEquals(2, requests.size());
        String set = requests.get(0);
        assertTrue(set.matches("GET https://www\\.duckdns\\.org/update\\?domains=home&token=duck-token&txt=[\\w-]{43}"), set);
        assertEquals(set + "&clear=true", requests.get(1));
    }

    @Test
    void aNameBelowOneOfDuckDnsUsesTheRecordOfThatOne() throws Exception {
        useDuckDns("files.home.duckdns.org");
        assertNull(run());
        assertEquals(2, internet.count("domains=home&"), "written and removed");
        assertTrue(ServerCertificate.covers(internet.issued.get(0), "files.home.duckdns.org"));
    }

    @Test
    void obtainsACertificateThroughDeSec() throws Exception {
        useDeSec("files.example.org");//below the domain in the account
        assertNull(run());
        assertTrue(internet.txt.isEmpty());
        assertEquals(1, internet.count("GET https://desec.io"), "the domain is only looked up once");

        internet.desecDomain = "me.dedyn.io";
        useDeSec("me.dedyn.io");//the domain itself
        assertNull(run());
        assertEquals(2, internet.issued.size());
    }

    private String useCloudflare() {
        config.setExternalHost("www.example.com");
        config.setDdnsProvider(DdnsProvider.CLOUDFLARE);
        config.setDdnsSecret(FakeCloudflare.TOKEN);
        return internet.cloudflare.addZone("example.com", "active");
    }

    @Test
    void obtainsACertificateThroughCloudflareAndLeavesOtherRecordsAlone() throws Exception {
        String zone = useCloudflare();
        String name = "_acme-challenge.www.example.com";
        internet.cloudflare.addRecord(zone, "TXT", name, "\"of another program\"");
        internet.cloudflare.addRecord(zone, "TXT", name, "\"left behind\"").put("comment", "SHTTPS");
        internet.cloudflare.addRecord(zone, "TXT", "www.example.com", "\"v=spf1 -all\"").put("comment", "SHTTPS");
        assertEquals(AcmeValidation.DNS, AcmeValidation.of(config), "without being told");
        assertNull(AcmeSettings.load(config).check(config));
        assertEquals("Cloudflare", AcmeSettings.getServiceName(config));
        assertNull(run());
        assertEquals("dns-01", internet.validatedBy);
        assertTrue(ServerCertificate.covers(internet.issued.get(0), "www.example.com"));
        assertEquals(List.of("\"of another program\""), internet.cloudflare.contents("TXT", name));
        assertEquals(List.of("\"v=spf1 -all\""), internet.cloudflare.contents("TXT", "www.example.com"));
        assertEquals(2, internet.cloudflare.records.size());
        assertEquals(2, internet.cloudflare.log.stream().filter(it -> it.startsWith("GET /zones?")).count(),
                "the domain is only looked up once: the name, then the one above it");
    }

    @Test
    void errorsOfCloudflareAreToldApart() throws Exception {
        useCloudflare();
        config.setDdnsSecret("another-token");
        assertEquals(AcmeError.DNS_AUTH, run());
        config.setDdnsSecret(FakeCloudflare.TOKEN);
        internet.cloudflare.mayEdit = false;
        updater.renewNow();
        assertEquals(AcmeError.DNS_FORBIDDEN, run());
        internet.cloudflare.zones.clear();
        updater.renewNow();
        assertEquals(AcmeError.DNS_REJECTED, run());
        internet.cloudflare.status = 503;
        updater.renewNow();
        assertEquals(AcmeError.DNS_FAILURE, run());
        assertEquals(0, internet.issued.size());
    }

    /** The name belongs to someone who sells domains, and leads here. */
    private void useOwnName() {
        config.setExternalHost("www.example.com");
        internet.port443 = host -> {
            if (answering == null) throw new AssertionError("nothing special there");
            return answering;
        };
    }

    @Test
    void obtainsACertificateForAnyNameThroughPort443() throws Exception {
        useOwnName();
        assertEquals(AcmeValidation.PORT_443, AcmeValidation.of(config), "without being told");
        assertNull(run());
        assertEquals("tls-alpn-01", internet.validatedBy);
        assertTrue(ServerCertificate.covers(internet.issued.get(0), "www.example.com"));
        assertNull(answering, "only during the validation");
        assertEquals(List.of(AcmeStatus.Step.CONNECTING, AcmeStatus.Step.VALIDATING, AcmeStatus.Step.ISSUING), steps);
        assertEquals(0, internet.count("duckdns") + internet.count("desec"));
    }

    @Test
    void aClosedPortIsReported() throws Exception {
        useOwnName();
        internet.port443 = null;
        assertEquals(AcmeError.VALIDATION_FAILED, run());
        assertEquals("Connection refused", updater.getStatus().detail);
        assertNull(answering);
        portSupported = false;
        updater.renewNow();
        assertEquals(AcmeError.PORT_UNSUPPORTED, run());
    }

    @Test
    void aCnameSendsTheAuthorityToAnotherName() throws Exception {
        for (String alias : new String[]{"only-this.duckdns.org", "me.dedyn.io"}) {
            boolean duckDns = alias.endsWith("duckdns.org");
            config.setExternalHost("www.example.com");
            //the name itself may be updated by somebody else
            config.setDdnsProvider(DdnsProvider.NOIP);
            config.setDdnsSecret("something else");
            AcmeSettings settings = AcmeSettings.load(config);
            settings.validation = AcmeValidation.CNAME;
            settings.alias = " _acme-challenge." + alias + ". ";
            settings.aliasToken = duckDns ? " duck-token " : "desec-token";
            assertNull(settings.check(config));
            assertTrue(settings.isChangedFrom(AcmeSettings.load(config)));
            settings.save(config);
            assertFalse(settings.isChangedFrom(AcmeSettings.load(config)));

            //an alias out of use is no change to be stored, but not the same settings either
            AcmeSettings other = settings.copy();
            assertTrue(other.isSameAs(settings));
            other.validation = AcmeValidation.PORT_443;
            AcmeSettings another = other.copy();
            another.alias = "";
            another.aliasToken = "";
            assertFalse(other.isChangedFrom(another));
            assertFalse(other.isSameAs(another));
            assertEquals(alias, config.getAcmeAlias());
            internet.desecDomain = "me.dedyn.io";
            internet.aliases.clear();

            updater.renewNow();
            assertEquals(AcmeError.VALIDATION_FAILED, run(), "without the record");
            internet.aliases.put(AcmeSettings.getRecordName(config), settings.getRecordValue());
            updater.renewNow();
            assertNull(run());
            assertEquals("dns-01", internet.validatedBy);
            assertTrue(internet.txt.isEmpty(), "the record is removed");
        }
        assertEquals(2, internet.issued.size());
        for (X509Certificate certificate : internet.issued) {
            assertTrue(ServerCertificate.covers(certificate, "www.example.com"));
        }
    }

    @Test
    void theWayOfValidatingFollowsTheNameUntilOneIsChosen() {
        assertEquals(AcmeValidation.DNS, AcmeValidation.of(config));
        config.setDdnsSecret("");
        assertEquals(AcmeValidation.DNS, AcmeValidation.of(config), "only the token is missing");
        assertEquals(AcmeSettings.Problem.NO_DNS_SERVICE, AcmeSettings.load(config).check(config));
        useDeSec("example.org");
        assertEquals(AcmeValidation.DNS, AcmeValidation.of(config));
        config.setExternalHost("home.ddns.net");
        config.setDdnsProvider(DdnsProvider.NOIP);
        assertEquals(AcmeValidation.PORT_443, AcmeValidation.of(config));
        AcmeSettings settings = AcmeSettings.load(config);
        settings.validation = AcmeValidation.DNS;
        settings.save(config);
        assertEquals(AcmeValidation.DNS, AcmeValidation.of(config));
        assertEquals(AcmeSettings.Problem.NO_DNS_SERVICE, AcmeSettings.load(config).check(config));
    }

    @Test
    void incompleteSettingsForACnameAreNoticed() {
        config.setExternalHost("home.duckdns.org");
        AcmeSettings settings = AcmeSettings.load(config);
        settings.validation = AcmeValidation.CNAME;
        settings.aliasToken = "x";
        for (String alias : new String[]{"", "myhome", "home.duckdns.org", "a b.example.com", "192.0.2.1"}) {
            settings.alias = alias;
            assertEquals(AcmeSettings.Problem.BAD_ALIAS, settings.check(config), alias);
        }
        settings.alias = "other.duckdns.org";
        assertNull(settings.check(config));
        settings.aliasToken = " ";
        assertEquals(AcmeSettings.Problem.NO_ALIAS_TOKEN, settings.check(config));
    }

    @Test
    void theSettingsAreExported() {
        config.setAcmeValidation("cname");
        config.setAcmeAlias("other.duckdns.org");
        config.setAcmeAliasToken("t");
        TestDBEnvironment.Config copy = new TestDBEnvironment.Config();
        copy.applyAll(new org.json.JSONObject(config.serializeAll().toString()));
        assertEquals(AcmeValidation.CNAME, AcmeValidation.of(copy));
        assertEquals("other.duckdns.org", copy.getAcmeAlias());
        assertEquals("t", copy.getAcmeAliasToken());
    }

    @Test
    void nothingIsSentWithoutAUsableDomainName() throws Exception {
        config.setExternalHost("");
        assertEquals(AcmeError.NOT_CONFIGURED, run());
        useDuckDns("my_home.duckdns.org");
        assertEquals(AcmeError.NOT_CONFIGURED, run(), "not allowed in certificates");
        useDuckDns("home.duckdns.org");
        config.setDdnsSecret("");
        assertEquals(AcmeError.NOT_CONFIGURED, run());
        for (String host : new String[]{"192.0.2.1", "nas", "my_home.example.com"}) {
            config.setExternalHost(host);//which would be validated through port 443
            assertEquals(AcmeError.NOT_CONFIGURED, run(), host);
        }
        assertEquals(List.of(), internet.log);
    }

    @Test
    void aGoodCertificateIsLeftAlone() throws Exception {
        run();
        int requests = internet.log.size();
        for (int i = 0; i < 5; i++) {
            pass(15 * MINUTE);
            updater = create();
            assertNull(run());
        }
        //at most a question about the renewal once an hour, as this authority does not answer it
        assertEquals(1, internet.issued.size());
        assertTrue(internet.log.size() - requests <= 2 * 2, internet.log.toString());
        assertNull(updater.getStatus().error);
        assertTrue(updater.getStatus().renewAt > now);
    }

    @Test
    void renewsWhenAThirdOfTheTimeIsLeft() throws Exception {
        run();
        X509Certificate first = internet.issued.get(0);
        pass(59 * DAY);
        run();
        assertEquals(1, internet.issued.size());
        pass(2 * DAY);
        assertNull(run());
        assertEquals(2, internet.issued.size());
        assertNotEquals(first, IssuedCertificate.load(config).getCertificate());
        assertEquals(1, internet.accounts, "the account is kept");
        //the serial number has a leading zero, which belongs to the identifier (RFC 9773)
        assertEquals(List.of("AQIDBAUGBwg." + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(first.getSerialNumber().toByteArray())), internet.replaced);
    }

    @Test
    void renewsWhenTheAuthorityWantsIt() throws Exception {
        internet.renewFrom = Instant.ofEpochMilli(now + 70 * DAY);
        internet.renewTo = Instant.ofEpochMilli(now + 71 * DAY);
        run();
        long planned = updater.getStatus().renewAt;
        assertTrue(planned >= internet.renewFrom.toEpochMilli() && planned <= internet.renewTo.toEpochMilli());
        pass(DAY);
        updater = create();
        run();
        assertEquals(planned, updater.getStatus().renewAt, "not chosen anew each time");

        //it has to revoke the certificate
        internet.renewFrom = Instant.ofEpochMilli(now - 2 * DAY);
        internet.renewTo = Instant.ofEpochMilli(now - DAY);
        pass(DAY);
        run();
        assertEquals(2, internet.issued.size());
    }

    @Test
    void aRenewalTheAuthorityDoesNotKnowBecomesAnOrdinaryOrder() throws Exception {
        run();
        internet.replaced.add(AcmeIssuer.getCertificateId(internet.issued.get(0)));
        updater.renewNow();
        assertNull(run());
        assertEquals(2, internet.issued.size());
    }

    @Test
    void anotherDomainNameNeedsAnotherCertificate() throws Exception {
        run();
        useDuckDns("cabin.duckdns.org");
        assertNull(run());
        assertEquals(2, internet.issued.size());
        assertTrue(internet.replaced.isEmpty(), "it does not replace the other one");
    }

    @Test
    void aWrongTokenIsTriedLessAndLessOften() throws Exception {
        config.setDdnsSecret("wrong");
        long[] expected = {MINUTE, 10 * MINUTE, 100 * MINUTE, DAY, DAY};
        for (long delay : expected) {
            updater = create();//a restart must not start from the beginning
            assertEquals(AcmeError.DNS_REJECTED, run());
            AcmeStatus status = updater.getStatus();
            assertEquals(now + delay, status.nextAttemptAt);
            int orders = internet.count("new-order");
            pass(delay - 1000);
            assertEquals(AcmeError.DNS_REJECTED, run());
            assertEquals(orders, internet.count("new-order"));
            pass(1000);
        }
        config.setDdnsSecret("duck-token");
        updater.renewNow();
        assertNull(run());
        assertEquals(0, updater.getStatus().nextAttemptAt);
    }

    @Test
    void aFailedValidationIsExplainedAndGetsMoreTimeAfterwards() throws Exception {
        internet.hooks.put("challenge/", () -> internet.txt.clear());
        assertEquals(AcmeError.VALIDATION_FAILED, run());
        assertEquals("Incorrect TXT record", updater.getStatus().detail);
        assertNull(config.getAcmePending());
        pauses.clear();
        pass(MINUTE);
        assertNull(run());
        assertEquals(DnsTxtRecord.LONG_DELAY_MS, pauses.get(0));
    }

    @Test
    void errorsOfDeSecAreToldApart() throws Exception {
        useDeSec("files.example.org");
        config.setDdnsSecret("wrong");
        assertEquals(AcmeError.DNS_AUTH, run());
        config.setDdnsSecret("desec-token");
        internet.desecStatus = 403;
        updater.renewNow();
        assertEquals(AcmeError.DNS_FORBIDDEN, run());
        internet.desecStatus = 429;
        updater.renewNow();
        assertEquals(AcmeError.DNS_FAILURE, run());
        assertEquals(now + 120 * MINUTE, updater.getStatus().nextAttemptAt);
        internet.desecStatus = 200;
        internet.desecDomain = "example.com";
        updater.renewNow();
        assertEquals(AcmeError.DNS_REJECTED, run());
    }

    @Test
    void theAuthorityMayAskForAPauseOrRefuse() throws Exception {
        internet.orderProblem = "rateLimited";
        assertEquals(AcmeError.RATE_LIMITED, run());
        assertEquals(now + 180 * MINUTE, updater.getStatus().nextAttemptAt);
        assertEquals("Because of rateLimited", updater.getStatus().detail);
        internet.orderProblem = "rejectedIdentifier";
        updater.renewNow();
        assertEquals(AcmeError.REFUSED, run());
    }

    @Test
    void anExpiredNonceIsNoFailure() throws Exception {
        internet.badNonces = 2;
        assertNull(run());
        assertEquals(1, internet.issued.size());
    }

    @Test
    void withoutAConnectionItIsTriedSoonAndNothingIsHeldAgainstIt() throws Exception {
        internet.offline = true;
        assertEquals(AcmeError.NO_CONNECTION, run());
        assertNull(updater.getStatus().detail, "it may contain a URL with the token");
        assertEquals("", config.getAcmeState());
        internet.offline = false;
        assertNull(run());
    }

    /** Five certificates a week: one that has been issued must not get lost with the connection. */
    @Test
    void anOrderIsResumedAfterALostConnection() throws Exception {
        internet.hooks.put("certificate/", () -> { throw new java.io.IOException(); });
        assertEquals(AcmeError.NO_CONNECTION, run());
        assertNotNull(config.getAcmePending());
        updater = create();
        assertNull(run());
        assertEquals(1, internet.issued.size());
        assertEquals(1, internet.count("new-order"));
        assertEquals(internet.issued.get(0), IssuedCertificate.load(config).getCertificate());
        assertNull(config.getAcmePending());
    }

    @Test
    void anOrderIsKeptWhileTheAuthorityHasTrouble() throws Exception {
        internet.unavailable = "certificate/";
        assertEquals(AcmeError.AUTHORITY_FAILURE, run());
        assertEquals("HTTP 503", updater.getStatus().detail);
        for (String address : new String[]{"order/", "certificate/"}) {
            internet.unavailable = address;
            updater.renewNow();
            assertEquals(AcmeError.AUTHORITY_FAILURE, run());
        }
        internet.unavailable = null;
        updater.renewNow();
        assertNull(run());
        assertEquals(1, internet.issued.size());
    }

    @Test
    void anOrderIsKeptWhenIssuingTakesTooLong() throws Exception {
        internet.processingPolls = 100;
        for (int i = 0; i < 2; i++) {
            updater.renewNow();
            assertEquals(AcmeError.AUTHORITY_FAILURE, run());
            assertNull(updater.getStatus().detail, "nothing the authority has said");
        }
        updater.renewNow();
        assertNull(run());
        assertEquals(1, internet.issued.size());
        assertEquals(1, internet.count("new-order"));
    }

    @Test
    void aCertificateThatCannotBeStoredIsNoLostConnection() throws Exception {
        TestDBEnvironment.Config failing = new TestDBEnvironment.Config() {
            @Override public void setAcmeKey(String value) { }
        };
        failing.applyAll(new org.json.JSONObject(config.serializeAll().toString()));
        AcmeUpdater other = new AcmeUpdater(failing, new AcmeUpdater.Host() {
            @Override public void onStatusChanged() { }
            @Override public void onCertificateChanged() { }
            @Override public Closeable answerProtocol(String protocol, KeyStore keyStore, String keyPassword) { return null; }
        }, "1.0", internet, new AcmeUpdater.Clock() {
            @Override public long wallMillis() { return now; }
            @Override public void sleep(long millis) { pass(millis); }
        }, null);
        other.runCycle();
        assertEquals(1, internet.issued.size());
        assertEquals(AcmeError.INTERNAL, other.getStatus().error);
        assertNull(other.getStatus().detail);
        assertNotNull(failing.getAcmePending(), "the next attempt needs no new one");
    }

    @Test
    void aStoppedServerStoresNothingAndTheNextOneGoesOn() throws Exception {
        internet.hooks.put("finalize/", () -> updater.stop());
        assertThrows(InterruptedException.class, () -> updater.runCycle());
        assertNull(config.getAcmeCert());
        assertEquals("", config.getAcmeState());
        updater = create();
        assertNull(run());
        assertEquals(1, internet.issued.size());
    }

    @Test
    void stoppingWhileWaitingRemovesTheRecord() throws Exception {
        internet.hooks.put("duckdns", () -> updater.stop());
        assertThrows(InterruptedException.class, () -> updater.runCycle());
        assertTrue(internet.txt.isEmpty());
        assertEquals(0, internet.count("challenge/"));
    }

    @Test
    void anOrderTheAuthorityHasForgottenIsReplaced() throws Exception {
        internet.hooks.put("certificate/", () -> { throw new java.io.IOException(); });
        run();
        config.setAcmePending(config.getAcmePending().replace("order/", "order/9"));
        assertNull(run());
        assertEquals(2, internet.issued.size());
    }

    @Test
    void keepsWarningWhenTheRenewalFailsUntilItExpires() throws Exception {
        run();
        config.setDdnsSecret("wrong");
        pass(65 * DAY);
        assertEquals(AcmeError.DNS_REJECTED, run());
        assertFalse(updater.getStatus().urgent, "there is time");
        pass(15 * DAY);
        run();
        assertTrue(updater.getStatus().urgent);
        assertEquals(1, certificateChanges);
        pass(11 * DAY);
        run();
        assertEquals(2, certificateChanges, "the server has to do without it");
        run();
        assertEquals(2, certificateChanges, "once is enough");
    }

    @Test
    void aFailedExtraRenewalLeavesTheCertificateAlone() throws Exception {
        run();
        internet.orderProblem = "rateLimited";
        updater.renewNow();
        assertEquals(AcmeUpdater.CHECK_INTERVAL_MS, updater.runCycle());
        assertEquals(AcmeError.RATE_LIMITED, updater.getStatus().error);
        assertFalse(updater.getStatus().urgent);
        assertTrue(IssuedCertificate.isInUse(config));
    }

    @Test
    void aTimeFarInTheFutureIsNotBelieved() throws Exception {
        internet.orderProblem = "rejectedIdentifier";
        now += 3650 * DAY;
        run();
        now -= 3650 * DAY;
        internet.orderProblem = null;
        assertNull(run());
    }

    /** One of the test environment must not stay when the real one is chosen. */
    @Test
    void aCertificateOfAnotherAuthorityIsReplaced() throws Exception {
        run();
        IssuedCertificate stored = IssuedCertificate.load(config);
        new IssuedCertificate(stored.chain, stored.privateKey, "https://staging.test/directory").store(config);
        assertNull(run());
        assertEquals(2, internet.issued.size());
    }

    @Test
    void aBackupContainsTheCertificateButNotTheState() throws Exception {
        run();
        TestDBEnvironment.Config other = new TestDBEnvironment.Config();
        other.applyAll(new org.json.JSONObject(config.serializeAll().toString()));
        assertEquals(internet.issued.get(0), IssuedCertificate.load(other).getCertificate());
        assertTrue(other.isAcmeEnabled() && other.isAcmeTermsAccepted());
        assertEquals(config.getAcmeAccountKey(), other.getAcmeAccountKey());
        assertEquals("", other.getAcmeState());
        assertFalse(config.serializeAll().has(SHTTPSConfig.KEY_ACME_PENDING));
    }

    @Test
    void theOldCertificateIsNotUsedOnceItIsSwitchedOff() throws Exception {
        run();
        config.setAcmeEnabled(false);
        assertEquals(ServerKeyStore.Source.SELF_SIGNED, ServerCertificate.of(config).source);
        config.setAcmeEnabled(true);
        assertEquals(ServerKeyStore.Source.LETS_ENCRYPT, ServerCertificate.of(config).source);
    }
}
