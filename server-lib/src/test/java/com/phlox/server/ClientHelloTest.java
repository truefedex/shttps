package com.phlox.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.phlox.server.ClientHello.Answer;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;

class ClientHelloTest {
    private static final String PROTOCOL = "acme-tls/1";

    /** What a real client sends. */
    private static byte[] hello(String version, String... protocols) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, null, null);
        SSLEngine engine = context.createSSLEngine("example.com", 443);
        engine.setUseClientMode(true);
        SSLParameters parameters = engine.getSSLParameters();
        parameters.setProtocols(new String[]{version});
        parameters.setApplicationProtocols(protocols);
        engine.setSSLParameters(parameters);
        ByteBuffer out = ByteBuffer.allocate(engine.getSession().getPacketBufferSize());
        engine.wrap(ByteBuffer.allocate(0), out);
        return Arrays.copyOf(out.array(), out.position());
    }

    private static Answer offers(byte[] data) {
        return ClientHello.offers(data, data.length, PROTOCOL);
    }

    @Test
    void findsTheProtocol() throws Exception {
        for (String version : new String[]{"TLSv1.2", "TLSv1.3"}) {
            assertEquals(Answer.YES, offers(hello(version, PROTOCOL)));
            assertEquals(Answer.YES, offers(hello(version, "h2", PROTOCOL)));
            assertEquals(Answer.NO, offers(hello(version, "h2", "http/1.1")));
            assertEquals(Answer.NO, offers(hello(version, "acme-tls/10")));
            assertEquals(Answer.NO, offers(hello(version)));
        }
    }

    @Test
    void waitsForTheWholeMessage() throws Exception {
        byte[] hello = hello("TLSv1.3", PROTOCOL);
        for (int length = 0; length < hello.length; length++) {
            assertEquals(Answer.INCOMPLETE, ClientHello.offers(hello, length, PROTOCOL), "after " + length);
        }
    }

    @Test
    void readsAMessageInSeveralRecords() throws Exception {
        byte[] hello = hello("TLSv1.3", PROTOCOL);
        ByteArrayOutputStream split = new ByteArrayOutputStream();
        for (int at = 5; at < hello.length; at += 3) {
            int size = Math.min(3, hello.length - at);
            split.write(new byte[]{22, 3, 1, 0, (byte) size});
            split.write(hello, at, size);
        }
        byte[] data = split.toByteArray();
        assertEquals(Answer.YES, offers(data));
        assertEquals(Answer.INCOMPLETE, ClientHello.offers(data, data.length - 1, PROTOCOL));
    }

    @Test
    void anythingElseIsANo() throws Exception {
        assertEquals(Answer.NO, offers("GET / HTTP/1.1\r\n\r\n".getBytes("US-ASCII")));
        assertEquals(Answer.NO, offers(new byte[]{22, 3, 1, 0, 0}));
        assertEquals(Answer.NO, offers(new byte[]{22, 3, 1, 0, 4, 1, 0, 0, 0}), "empty");
        assertEquals(Answer.NO, offers(new byte[]{22, 3, 1, 0, 4, 2, 0, 0, 0}), "not from a client");
        assertEquals(Answer.NO, offers(new byte[]{22, 3, 1, 0, 4, 1, 1, 0, 0}), "longer than any real one");
        byte[] hello = hello("TLSv1.3", PROTOCOL);
        for (int i = 9; i < hello.length; i++) {
            byte[] damaged = hello.clone();
            damaged[i] = (byte) 0xff;
            offers(damaged);//must not throw
        }
    }
}
