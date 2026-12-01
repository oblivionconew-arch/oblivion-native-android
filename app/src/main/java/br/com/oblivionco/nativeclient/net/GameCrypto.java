package br.com.oblivionco.nativeclient.net;

import org.bouncycastle.crypto.engines.CAST5Engine;
import org.bouncycastle.crypto.params.KeyParameter;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * CAST5-CFB64 + Conquer 7032 Diffie-Hellman Key Exchange (matches CO2_CORE_DLL.CAST5 & DHKeyExchange.cs).
 */
public class GameCrypto {
    public static final String INITIAL_KEY = "XCheatLoaderMeGo";

    private final CAST5Engine engine = new CAST5Engine();
    private final byte[] encIv = new byte[8];
    private final byte[] decIv = new byte[8];
    private final byte[] encBuf = new byte[8];
    private final byte[] decBuf = new byte[8];
    private int encNum = 0;
    private int decNum = 0;

    public GameCrypto(byte[] key) {
        setKey(key);
    }

    public synchronized void setKey(byte[] key) {
        int len = Math.min(key.length, 16);
        byte[] k = Arrays.copyOf(key, len);
        engine.init(true, new KeyParameter(k));
    }

    public synchronized void setIvs(byte[] encryptIv, byte[] decryptIv) {
        Arrays.fill(encIv, (byte) 0);
        Arrays.fill(decIv, (byte) 0);
        if (encryptIv != null) System.arraycopy(encryptIv, 0, encIv, 0, Math.min(8, encryptIv.length));
        if (decryptIv != null) System.arraycopy(decryptIv, 0, decIv, 0, Math.min(8, decryptIv.length));
        encNum = 0;
        decNum = 0;
    }

    public synchronized void encrypt(byte[] data, int offset, int length) {
        for (int i = 0; i < length; i++) {
            if (encNum == 0) {
                engine.processBlock(encIv, 0, encBuf, 0);
                System.arraycopy(encBuf, 0, encIv, 0, 8);
            }
            byte c = (byte) ((data[offset + i] ^ encIv[encNum]) & 0xFF);
            data[offset + i] = c;
            encIv[encNum] = c;
            encNum = (encNum + 1) & 7;
        }
    }

    public synchronized void decrypt(byte[] data, int offset, int length) {
        for (int i = 0; i < length; i++) {
            if (decNum == 0) {
                engine.processBlock(decIv, 0, decBuf, 0);
                System.arraycopy(decBuf, 0, decIv, 0, 8);
            }
            byte c = data[offset + i];
            data[offset + i] = (byte) ((c ^ decIv[decNum]) & 0xFF);
            decIv[decNum] = c;
            decNum = (decNum + 1) & 7;
        }
    }

    public static class DhResult {
        public String clientPublicKeyHex;
        public byte[] sharedCastKey;
    }

    public static DhResult computeDiffieHellman(String pHex, String gHex, String serverPubHex) throws Exception {
        BigInteger P = new BigInteger(pHex, 16);
        BigInteger G = new BigInteger(gHex, 16);
        BigInteger srvPub = new BigInteger(serverPubHex, 16);

        byte[] privBytes = new byte[32];
        new SecureRandom().nextBytes(privBytes);
        privBytes[0] &= 0x7F;
        privBytes[31] |= 0x01;
        BigInteger priv = new BigInteger(1, privBytes);

        BigInteger cliPub = G.modPow(priv, P);
        StringBuilder pubHex = new StringBuilder(cliPub.toString(16).toUpperCase());
        while (pubHex.length() < 128) pubHex.insert(0, '0');
        if (pubHex.length() > 128) pubHex.delete(0, pubHex.length() - 128);

        BigInteger secret = srvPub.modPow(priv, P);
        byte[] rawSecret = secret.toByteArray();
        // Strip leading sign byte 0x00 if present
        int start = (rawSecret.length > 1 && rawSecret[0] == 0) ? 1 : 0;
        byte[] secretBytes = Arrays.copyOfRange(rawSecret, start, rawSecret.length);

        // Exact port of DHKeyExchange.cs: TakeWhile(x => x != 0)
        int nzLen = 0;
        while (nzLen < secretBytes.length && secretBytes[nzLen] != 0) nzLen++;

        MessageDigest md5 = MessageDigest.getInstance("MD5");
        md5.update(secretBytes, 0, nzLen);
        byte[] first16 = md5.digest();

        byte[] firstRun = new byte[32];
        System.arraycopy(first16, 0, firstRun, 0, 16);
        System.arraycopy(first16, 0, firstRun, 16, 16);

        byte[] hexFirstRun = toLowerHex(firstRun).getBytes(StandardCharsets.US_ASCII);
        md5.reset();
        md5.update(hexFirstRun);
        byte[] second16 = md5.digest();
        System.arraycopy(second16, 0, firstRun, 16, 16);

        DhResult res = new DhResult();
        res.clientPublicKeyHex = pubHex.toString();
        res.sharedCastKey = toLowerHex(firstRun).getBytes(StandardCharsets.US_ASCII);
        return res;
    }

    private static String toLowerHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
