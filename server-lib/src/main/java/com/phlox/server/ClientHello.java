package com.phlox.server;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Reads the first message of a TLS client, for platforms that do not tell what is in it in time. */
public final class ClientHello {
    public enum Answer {
        YES,
        /** Also for anything that is not TLS. */
        NO,
        /** More bytes are needed. */
        INCOMPLETE
    }

    private static final int RECORD_HANDSHAKE = 22;
    private static final int MESSAGE_CLIENT_HELLO = 1;
    private static final int EXTENSION_ALPN = 16;
    private static final int RECORD_HEADER = 5;
    private static final int MAX_RECORD = 1 << 14;
    /** Clients with post-quantum keys send about 2 KB. */
    public static final int MAX_LENGTH = 1 << 14;

    private ClientHello() {}

    /** @return whether the client that has sent these bytes offers the protocol (ALPN) */
    public static Answer offers(byte[] data, int length, String protocol) {
        //the message may be spread over several records
        ByteArrayOutputStream message = new ByteArrayOutputStream(length);
        int position = 0;
        while (true) {
            if (length > position && data[position] != RECORD_HANDSHAKE) return Answer.NO;
            if (length < position + RECORD_HEADER) break;
            int size = (data[position + 3] & 0xff) << 8 | data[position + 4] & 0xff;
            if (size == 0 || size > MAX_RECORD) return Answer.NO;
            position += RECORD_HEADER;
            message.write(data, position, Math.min(size, length - position));
            if (message.size() >= 4) {
                byte[] bytes = message.toByteArray();
                int end = 4 + ((bytes[1] & 0xff) << 16 | (bytes[2] & 0xff) << 8 | bytes[3] & 0xff);
                if (bytes[0] != MESSAGE_CLIENT_HELLO || end > MAX_LENGTH) return Answer.NO;
                if (bytes.length >= end) return contains(bytes, end, protocol) ? Answer.YES : Answer.NO;
            }
            if (length - position < size) break;
            position += size;
        }
        return length >= MAX_LENGTH ? Answer.NO : Answer.INCOMPLETE;
    }

    private static boolean contains(byte[] message, int end, String protocol) {
        try (DataInputStream hello = new DataInputStream(new ByteArrayInputStream(message, 4, end - 4))) {
            take(hello, 2 + 32);//version, random
            take(hello, hello.readUnsignedByte());//session id
            take(hello, hello.readUnsignedShort());//cipher suites
            take(hello, hello.readUnsignedByte());//compression methods
            hello.readUnsignedShort();//length of the extensions, which are the rest
            while (hello.available() > 0) {
                int type = hello.readUnsignedShort();
                byte[] body = take(hello, hello.readUnsignedShort());
                if (type != EXTENSION_ALPN) continue;
                DataInputStream names = new DataInputStream(new ByteArrayInputStream(body));
                names.readUnsignedShort();
                while (names.available() > 0) {
                    byte[] name = take(names, names.readUnsignedByte());
                    if (protocol.equals(new String(name, StandardCharsets.ISO_8859_1))) return true;
                }
            }
        } catch (IOException ignored) {
            //no extensions, or malformed; the handshake will say so
        }
        return false;
    }

    private static byte[] take(DataInputStream input, int count) throws IOException {
        byte[] result = new byte[count];
        input.readFully(result);
        return result;
    }
}
