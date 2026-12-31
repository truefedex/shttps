package com.phlox.simpleserver.mdns;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The messages of DNS (RFC 1035), as far as multicast DNS (RFC 6762) needs them here. */
final class MdnsMessage {
    static final int TYPE_A = 1;
    static final int TYPE_AAAA = 28;
    static final int TYPE_NSEC = 47;
    static final int TYPE_ANY = 255;
    static final int CLASS_IN = 1;
    static final int CLASS_ANY = 255;
    /** In a record: forget what you know. In a question: the answer may come by unicast. */
    private static final int TOP_BIT = 0x8000;
    private static final int FLAG_RESPONSE = 0x8000;
    private static final int FLAG_AUTHORITATIVE = 0x0400;
    /** Opcode and response code; messages with one are to be ignored. */
    private static final int MASK_CODES = 0x780F;

    static final class Question {
        final String name;
        final int type;
        final int dnsClass;

        Question(String name, int type, int dnsClass) {
            this.name = name;
            this.type = type;
            this.dnsClass = dnsClass;
        }
    }

    static final class Record {
        final String name;
        final int type;
        final int dnsClass;
        final long ttl;
        /** As it is in the message, so names in it may be compressed. */
        final byte[] data;

        Record(String name, int type, int dnsClass, long ttl, byte[] data) {
            this.name = name;
            this.type = type;
            this.dnsClass = dnsClass;
            this.ttl = ttl;
            this.data = data;
        }
    }

    final int id;
    final boolean response;
    final List<Question> questions = new ArrayList<>();
    final List<Record> answers = new ArrayList<>();
    final List<Record> authorities = new ArrayList<>();
    final List<Record> additionals = new ArrayList<>();

    private MdnsMessage(int id, boolean response) {
        this.id = id;
        this.response = response;
    }

    /** @return null for what is broken or not of this protocol; it comes from anybody. */
    static @Nullable MdnsMessage parse(byte[] data, int length) {
        try {
            return new Reader(data, length).read();
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    /** Whether the name is mentioned at all, except as something others look for. */
    boolean concerns(String name) {
        for (Question question : questions) {
            if (question.name.equals(name)) return true;
        }
        for (List<Record> section : List.of(answers, authorities, additionals)) {
            for (Record record : section) {
                if (record.name.equals(name)) return true;
            }
        }
        return false;
    }

    private static final class Reader {
        private final byte[] data;
        private final int length;
        private int position = 0;

        Reader(byte[] data, int length) {
            this.data = data;
            this.length = length;
        }

        @Nullable MdnsMessage read() {
            int id = readShort();
            int flags = readShort();
            if ((flags & MASK_CODES) != 0) return null;
            MdnsMessage message = new MdnsMessage(id, (flags & FLAG_RESPONSE) != 0);
            int questions = readShort(), answers = readShort(), authorities = readShort(), additionals = readShort();
            for (int i = 0; i < questions; i++) {
                message.questions.add(new Question(readName(), readShort(), readShort() & ~TOP_BIT));
            }
            readRecords(answers, message.answers);
            readRecords(authorities, message.authorities);
            readRecords(additionals, message.additionals);
            return message;
        }

        private void readRecords(int count, List<Record> to) {
            for (int i = 0; i < count; i++) {
                String name = readName();
                int type = readShort();
                int dnsClass = readShort() & ~TOP_BIT;
                long ttl = (long) readShort() << 16 | readShort();
                byte[] value = new byte[readShort()];
                for (int j = 0; j < value.length; j++) value[j] = (byte) readByte();
                to.add(new Record(name, type, dnsClass, ttl, value));
            }
        }

        private int readByte() {
            if (position >= length) throw new IndexOutOfBoundsException();
            return data[position++] & 0xFF;
        }

        private int readShort() {
            return readByte() << 8 | readByte();
        }

        private String readName() {
            StringBuilder name = new StringBuilder();
            int end = -1;
            int lowest = position;
            while (true) {
                int size = readByte();
                if (size == 0) break;
                if ((size & 0xC0) == 0xC0) {
                    int target = (size & 0x3F) << 8 | readByte();
                    if (end < 0) end = position;
                    //only ever backwards, or it might never end
                    if (target >= lowest) throw new IndexOutOfBoundsException();
                    position = lowest = target;
                    continue;
                }
                if (size > 63 || name.length() + size > 255) throw new IndexOutOfBoundsException();
                if (name.length() > 0) name.append('.');
                for (int i = 0; i < size; i++) {
                    char c = (char) readByte();
                    //a dot within a label is not the one between two
                    name.append(c == '.' ? '\uFFFD' : c);
                }
            }
            if (end >= 0) position = end;
            return name.toString().toLowerCase(Locale.ROOT);
        }
    }

    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final int id;
        private final int flags;
        private int questions = 0;
        private final int[] records = new int[3];

        private Writer(int id, int flags) {
            this.id = id;
            this.flags = flags;
        }

        static Writer query() {
            return new Writer(0, 0);
        }

        /** @param id 0 except for a client that does not speak the multicast kind */
        static Writer answer(int id) {
            return new Writer(id, FLAG_RESPONSE | FLAG_AUTHORITATIVE);
        }

        /** The sections have to be written in their order. */
        Writer question(String name, int type) {
            questions++;
            writeName(out, name);
            writeShort(out, type);
            writeShort(out, CLASS_IN);
            return this;
        }

        /** @param unique whether others are to forget what they know, for a name that has one owner */
        Writer address(Section section, String name, InetAddress address, int ttl, boolean unique) {
            return record(section, name, TYPE_A, ttl, unique, address.getAddress());
        }

        /** Says that the name has IPv4 addresses and nothing else. */
        Writer nothingButAddresses(Section section, String name, int ttl) {
            ByteArrayOutputStream value = new ByteArrayOutputStream();
            writeName(value, name);
            value.write(0);//the types up to 255
            value.write(1);//in one byte
            value.write(0x80 >> TYPE_A);
            return record(section, name, TYPE_NSEC, ttl, true, value.toByteArray());
        }

        private Writer record(Section section, String name, int type, int ttl, boolean unique, byte[] value) {
            records[section.ordinal()]++;
            writeName(out, name);
            writeShort(out, type);
            writeShort(out, unique ? CLASS_IN | TOP_BIT : CLASS_IN);
            writeShort(out, ttl >> 16);
            writeShort(out, ttl);
            writeShort(out, value.length);
            out.write(value, 0, value.length);
            return this;
        }

        byte[] toBytes() {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            writeShort(result, id);
            writeShort(result, flags);
            writeShort(result, questions);
            for (int count : records) writeShort(result, count);
            byte[] body = out.toByteArray();
            result.write(body, 0, body.length);
            return result.toByteArray();
        }

        private static void writeShort(ByteArrayOutputStream out, int value) {
            out.write(value >> 8);
            out.write(value);
        }

        private static void writeName(ByteArrayOutputStream out, String name) {
            for (String label : name.split("\\.")) {
                byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
                out.write(bytes.length);
                out.write(bytes, 0, bytes.length);
            }
            out.write(0);
        }
    }

    enum Section { ANSWER, AUTHORITY, ADDITIONAL }
}
