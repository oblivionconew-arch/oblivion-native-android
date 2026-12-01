package br.com.oblivionco.nativeclient.net;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal zero-dependency Protobuf wire-format codec for Conquer 7032 packets:
 * - GroundMovement (10005)
 * - MsgActionProto (10010)
 * - CMsgTalk (1004)
 */
public class ProtoCodec {
    public static void writeVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        out.write((int) (v & 0x7F));
    }

    public static void writeTagVarint(ByteArrayOutputStream out, int fieldNum, long value) {
        writeVarint(out, ((long) fieldNum << 3) | 0);
        writeVarint(out, value);
    }

    public static void writeTagBytes(ByteArrayOutputStream out, int fieldNum, byte[] data) {
        writeVarint(out, ((long) fieldNum << 3) | 2);
        writeVarint(out, data.length);
        out.write(data, 0, data.length);
    }

    public static void writeTagString(ByteArrayOutputStream out, int fieldNum, String s) {
        byte[] b = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        writeTagBytes(out, fieldNum, b);
    }

    public static class Fields {
        public final Map<Integer, Long> varints = new HashMap<>();
        public final Map<Integer, List<byte[]>> bytesList = new HashMap<>();

        public long getLong(int field, long def) {
            Long v = varints.get(field);
            return v != null ? v : def;
        }

        public int getInt(int field, int def) {
            return (int) getLong(field, def);
        }

        public List<byte[]> getBytesList(int field) {
            List<byte[]> l = bytesList.get(field);
            return l != null ? l : new ArrayList<>();
        }
    }

    public static Fields decode(byte[] data, int offset, int length) {
        Fields f = new Fields();
        int pos = offset;
        int end = offset + length;
        try {
            while (pos < end) {
                long[] tagRes = readVarint(data, pos, end);
                long tag = tagRes[0];
                pos = (int) tagRes[1];
                int fieldNum = (int) (tag >>> 3);
                int wireType = (int) (tag & 0x7);
                if (fieldNum <= 0) break;

                if (wireType == 0) {
                    long[] valRes = readVarint(data, pos, end);
                    f.varints.put(fieldNum, valRes[0]);
                    pos = (int) valRes[1];
                } else if (wireType == 2) {
                    long[] lenRes = readVarint(data, pos, end);
                    int bLen = (int) lenRes[0];
                    pos = (int) lenRes[1];
                    if (bLen < 0 || pos + bLen > end) break;
                    byte[] slice = new byte[bLen];
                    System.arraycopy(data, pos, slice, 0, bLen);
                    f.bytesList.computeIfAbsent(fieldNum, k -> new ArrayList<>()).add(slice);
                    pos += bLen;
                } else if (wireType == 1) {
                    pos += 8;
                } else if (wireType == 5) {
                    pos += 4;
                } else {
                    break;
                }
            }
        } catch (Exception ignored) {
        }
        return f;
    }

    private static long[] readVarint(byte[] data, int pos, int end) {
        long result = 0;
        int shift = 0;
        while (pos < end && shift < 64) {
            int b = data[pos++] & 0xFF;
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        return new long[] { result, pos };
    }
}
