package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/** What the web interface uploads has to arrive byte for byte, wherever the blocks of it end. */
public class MultipartUploadOverHttpTest {
    private static final String BOUNDARY = "----WebKitFormBoundary7MA4YWxkTrZu0gW";

    private static Map<String, byte[]> files() {
        Random random = new Random(7);
        Map<String, byte[]> files = new LinkedHashMap<>();
        byte[] noise = new byte[3_000_017];
        random.nextBytes(noise);
        files.put("noise.bin", noise);
        files.put("empty.txt", new byte[0]);
        //nothing but things that look like the start of the boundary
        StringBuilder almost = new StringBuilder();
        String delimiter = "\r\n--" + BOUNDARY;
        while (almost.length() < 400_000) {
            almost.append(delimiter, 0, random.nextInt(delimiter.length()));
        }
        files.put("almost.txt", almost.toString().getBytes(StandardCharsets.US_ASCII));
        files.put("dir/line.txt", "\r\n".getBytes(StandardCharsets.US_ASCII));
        return files;
    }

    private static byte[] body(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            body.write(("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"files[]\"; filename=\"" +
                    file.getKey() + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            body.write(file.getValue());
            body.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        body.write(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return body.toByteArray();
    }

    private static void upload(Path temp, boolean atomic) throws Exception {
        Map<String, byte[]> files = files();
        byte[] body = body(files);
        try (LiveServer server = LiveServer.start(temp, config -> config.setAtomicUploadsEnabled(atomic));
             Socket socket = new Socket("127.0.0.1", server.port)) {
            socket.setSoTimeout(20_000);
            OutputStream out = socket.getOutputStream();
            Random random = new Random(11);
            //twice over one connection: what follows the first body must not be taken for part of it
            for (int round = 0; round < 2; round++) {
                out.write(("PUT /api/file/upload?path=/ HTTP/1.1\r\nHost: x\r\nContent-Type: multipart/form-data; boundary=" +
                        BOUNDARY + "\r\nContent-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                for (int sent = 0; sent < body.length; ) {
                    int count = Math.min(body.length - sent, 1 + random.nextInt(60_000));
                    out.write(body, sent, count);
                    sent += count;
                }
                assertEquals("HTTP/1.1 204", readHead(socket.getInputStream()).substring(0, 12));
                for (Map.Entry<String, byte[]> file : files.entrySet()) {
                    Path uploaded = server.root.resolve(file.getKey());
                    assertArrayEquals(file.getValue(), Files.readAllBytes(uploaded), file.getKey());
                    Files.delete(uploaded);
                }
            }
        }
    }

    private static String readHead(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") == -1) {
            int b = in.read();
            if (b == -1) throw new IOException("Connection closed after: " + head);
            head.append((char) b);
        }
        return head.toString();
    }

    @Test
    public void filesArriveUnchanged(@TempDir Path temp) throws Exception {
        upload(temp, false);
    }

    @Test
    public void stagedFilesArriveUnchanged(@TempDir Path temp) throws Exception {
        upload(temp, true);
    }
}
