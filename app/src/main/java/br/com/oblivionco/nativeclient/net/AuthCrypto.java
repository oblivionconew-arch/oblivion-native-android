package br.com.oblivionco.nativeclient.net;

import java.nio.charset.StandardCharsets;

public class AuthCrypto {
    private static final byte[] KEY1 = new byte[256];
    private static final byte[] KEY2 = new byte[256];
    private static final byte[] LOADER_KEY = new byte[] {
        (byte)180,(byte)152,(byte)187,(byte)196,(byte)231,(byte)208,(byte)204,(byte)120,
        (byte)177,(byte)164,(byte)184,(byte)77, (byte)9,  (byte)125,(byte)114,(byte)49,
        (byte)9,  (byte)191,(byte)20, (byte)122,(byte)9,  (byte)39, (byte)123,(byte)17,
        (byte)115,(byte)222,(byte)188,(byte)120,(byte)109,(byte)9,  (byte)65, (byte)206,
        (byte)85, (byte)10, (byte)29, (byte)215,(byte)143,(byte)108,(byte)231,(byte)114
    };

    static {
        int k1 = 0x9D;
        int k2 = 0x62;
        for (int i = 0; i < 256; i++) {
            KEY1[i] = (byte) k1;
            KEY2[i] = (byte) k2;
            k1 = ((0x0F + ((k1 * 0xFA) & 0xFF)) * k1 + 0x13) & 0xFF;
            k2 = ((0x79 - ((k2 * 0x5C) & 0xFF)) * k2 + 0x6D) & 0xFF;
        }
    }

    private int encCounter = 0;
    private int decCounter = 0;

    public void encrypt(byte[] buf, int len) {
        for (int i = 0; i < len; i++) {
            int b = buf[i] & 0xFF;
            b ^= ((KEY2[(encCounter >> 8) & 0xFF] & 0xFF) ^ (KEY1[encCounter & 0xFF] & 0xFF));
            b = ((b >> 4) | ((b << 4) & 0xFF)) & 0xFF;
            b ^= 0xAB;
            buf[i] = (byte) b;
            encCounter = (encCounter + 1) & 0xFFFF;
        }
    }

    public void decrypt(byte[] buf, int len) {
        for (int i = 0; i < len; i++) {
            int b = buf[i] & 0xFF;
            b ^= ((KEY2[(decCounter >> 8) & 0xFF] & 0xFF) ^ (KEY1[decCounter & 0xFF] & 0xFF));
            b = ((b >> 4) | ((b << 4) & 0xFF)) & 0xFF;
            b ^= 0xAB;
            buf[i] = (byte) b;
            decCounter = (decCounter + 1) & 0xFFFF;
        }
    }

    public static byte[] encryptPassword(String password) {
        byte[] arr = new byte[32];
        byte[] raw = password.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(raw, 0, arr, 0, Math.min(raw.length, 32));
        int l = LOADER_KEY.length;
        for (int i = 0; i < 32; i++) {
            arr[i] ^= LOADER_KEY[i % l];
            arr[i] ^= LOADER_KEY[(i + 1) % l];
        }
        return arr;
    }
}
