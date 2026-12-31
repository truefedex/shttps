package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.phlox.simpleserver.ddns.DomainNameSettings;
import com.phlox.simpleserver.ddns.HostVerification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** The settings reach the server, also one that is running already. */
public class HostVerificationOfTheServerTest {
    @TempDir Path temp;

    /** @return the status line on a connection that stays open, or null if the server has closed it */
    private static String ask(Socket socket, String host) throws IOException {
        try {
            socket.getOutputStream().write(("OPTIONS / HTTP/1.1\r\nHost: " + host + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            String status = reader.readLine();
            for (String line = status; line != null && !line.isEmpty(); line = reader.readLine()) { }
            return status;
        } catch (java.net.SocketException e) {
            return null;
        }
    }

    private static String ask(LiveServer server, String host) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", server.port)) {
            return ask(socket, host);
        }
    }

    @Test
    void changesApplyWithoutARestart() throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> config.setVerifyHost(true));
             Socket open = new Socket("127.0.0.1", server.port)) {
            String fine = ask(open, "localhost:" + server.port);
            assertEquals("HTTP/1.1", fine.substring(0, 8));
            assertNull(ask(server, "home.example.com"));

            DomainNameSettings settings = DomainNameSettings.load(server.config);
            settings.host = "home.example.com";
            SHTTPSApp.getInstance().onDomainNameSettingsChanged(settings.save(server.config));
            assertEquals(fine, ask(open, "home.example.com"), "on the connection from before");
            assertNull(ask(server, "my-pc"));

            HostVerification.save(server.config, true, "my-pc");
            SHTTPSApp.getInstance().onHostVerificationChanged();
            assertEquals(fine, ask(server, "my-pc"));
            assertNull(ask(server, "evil.example"));

            HostVerification.save(server.config, false, "my-pc");
            SHTTPSApp.getInstance().onHostVerificationChanged();
            assertEquals(fine, ask(server, "evil.example"));
        }
    }
}
