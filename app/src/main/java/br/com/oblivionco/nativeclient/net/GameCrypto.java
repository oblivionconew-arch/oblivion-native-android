package br.com.oblivionco.nativeclient.net;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Exact Java port of CO2_CORE_DLL.Security.Cryptography.CAST5 + DiffieHellman (Rayzo 7032).
 * Matches ZeroKey -> BE74E401399F96DF and XCheatLoaderMeGo -> BBB815B4660157E3... byte-for-byte.
 */
public class GameCrypto {
    public static final String INITIAL_KEY = "XCheatLoaderMeGo";

    private final int[] key = new int[32];
    private boolean shortKey = false;
    private final byte[] encIv = new byte[8];
    private final byte[] decIv = new byte[8];
    private int encNum = 0;
    private int decNum = 0;

    public GameCrypto(byte[] keyBytes) {
        setKey(keyBytes);
    }

    private static int rotl(int x, int n) {
        n &= 31;
        return (x << n) | (x >>> (32 - n));
    }

    private static void castExp(int l, int[] K, int[] x, int index) {
        K[index >>> 2] = l;
        x[index + 3] = l & 0xFF;
        x[index + 2] = (l >>> 8) & 0xFF;
        x[index + 1] = (l >>> 16) & 0xFF;
        x[index]     = (l >>> 24) & 0xFF;
    }

    public synchronized void setKey(byte[] data) {
        int n = Math.min(data.length, 16);
        shortKey = (data.length <= 10);
        int[] x = new int[16];
        int[] z = new int[16];
        int[] k = new int[32];
        int[] X = new int[4];
        int[] Z = new int[4];

        for (int i = 0; i < n; i++) {
            x[i] = data[i] & 0xFF;
        }

        castExp((x[0] << 24) | (x[1] << 16) | (x[2] << 8) | x[3], X, x, 0);
        castExp((x[4] << 24) | (x[5] << 16) | (x[6] << 8) | x[7], X, x, 4);
        castExp((x[8] << 24) | (x[9] << 16) | (x[10] << 8) | x[11], X, x, 8);
        castExp((x[12] << 24) | (x[13] << 16) | (x[14] << 8) | x[15], X, x, 12);

        int[][] S = Co2SBoxes.S;
        for (int pass = 0; pass < 2; pass++) {
            int offK = pass * 16;

            castExp(X[0] ^ S[4][x[13]] ^ S[5][x[15]] ^ S[6][x[12]] ^ S[7][x[14]] ^ S[6][x[8]], Z, z, 0);
            castExp(X[2] ^ S[4][z[0]] ^ S[5][z[2]] ^ S[6][z[1]] ^ S[7][z[3]] ^ S[7][x[10]], Z, z, 4);
            castExp(X[3] ^ S[4][z[7]] ^ S[5][z[6]] ^ S[6][z[5]] ^ S[7][z[4]] ^ S[4][x[9]], Z, z, 8);
            castExp(X[1] ^ S[4][z[10]] ^ S[5][z[9]] ^ S[6][z[11]] ^ S[7][z[8]] ^ S[5][x[11]], Z, z, 12);

            k[offK + 0] = S[4][z[8]] ^ S[5][z[9]] ^ S[6][z[7]] ^ S[7][z[6]] ^ S[4][z[2]];
            k[offK + 1] = S[4][z[10]] ^ S[5][z[11]] ^ S[6][z[5]] ^ S[7][z[4]] ^ S[5][z[6]];
            k[offK + 2] = S[4][z[12]] ^ S[5][z[13]] ^ S[6][z[3]] ^ S[7][z[2]] ^ S[6][z[9]];
            k[offK + 3] = S[4][z[14]] ^ S[5][z[15]] ^ S[6][z[1]] ^ S[7][z[0]] ^ S[7][z[12]];

            castExp(Z[2] ^ S[4][z[5]] ^ S[5][z[7]] ^ S[6][z[4]] ^ S[7][z[6]] ^ S[6][z[0]], X, x, 0);
            castExp(Z[0] ^ S[4][x[0]] ^ S[5][x[2]] ^ S[6][x[1]] ^ S[7][x[3]] ^ S[7][z[2]], X, x, 4);
            castExp(Z[1] ^ S[4][x[7]] ^ S[5][x[6]] ^ S[6][x[5]] ^ S[7][x[4]] ^ S[4][z[1]], X, x, 8);
            castExp(Z[3] ^ S[4][x[10]] ^ S[5][x[9]] ^ S[6][x[11]] ^ S[7][x[8]] ^ S[5][z[3]], X, x, 12);

            k[offK + 4] = S[4][x[3]] ^ S[5][x[2]] ^ S[6][x[12]] ^ S[7][x[13]] ^ S[4][x[8]];
            k[offK + 5] = S[4][x[1]] ^ S[5][x[0]] ^ S[6][x[14]] ^ S[7][x[15]] ^ S[5][x[13]];
            k[offK + 6] = S[4][x[7]] ^ S[5][x[6]] ^ S[6][x[8]] ^ S[7][x[9]] ^ S[6][x[3]];
            k[offK + 7] = S[4][x[5]] ^ S[5][x[4]] ^ S[6][x[10]] ^ S[7][x[11]] ^ S[7][x[7]];

            castExp(X[0] ^ S[4][x[13]] ^ S[5][x[15]] ^ S[6][x[12]] ^ S[7][x[14]] ^ S[6][x[8]], Z, z, 0);
            castExp(X[2] ^ S[4][z[0]] ^ S[5][z[2]] ^ S[6][z[1]] ^ S[7][z[3]] ^ S[7][x[10]], Z, z, 4);
            castExp(X[3] ^ S[4][z[7]] ^ S[5][z[6]] ^ S[6][z[5]] ^ S[7][z[4]] ^ S[4][x[9]], Z, z, 8);
            castExp(X[1] ^ S[4][z[10]] ^ S[5][z[9]] ^ S[6][z[11]] ^ S[7][z[8]] ^ S[5][x[11]], Z, z, 12);

            k[offK + 8] = S[4][z[3]] ^ S[5][z[2]] ^ S[6][z[12]] ^ S[7][z[13]] ^ S[4][z[9]];
            k[offK + 9] = S[4][z[1]] ^ S[5][z[0]] ^ S[6][z[14]] ^ S[7][z[15]] ^ S[5][z[12]];
            k[offK + 10] = S[4][z[7]] ^ S[5][z[6]] ^ S[6][z[8]] ^ S[7][z[9]] ^ S[6][z[2]];
            k[offK + 11] = S[4][z[5]] ^ S[5][z[4]] ^ S[6][z[10]] ^ S[7][z[11]] ^ S[7][z[6]];

            castExp(Z[2] ^ S[4][z[5]] ^ S[5][z[7]] ^ S[6][z[4]] ^ S[7][z[6]] ^ S[6][z[0]], X, x, 0);
            castExp(Z[0] ^ S[4][x[0]] ^ S[5][x[2]] ^ S[6][x[1]] ^ S[7][x[3]] ^ S[7][z[2]], X, x, 4);
            castExp(Z[1] ^ S[4][x[7]] ^ S[5][x[6]] ^ S[6][x[5]] ^ S[7][x[4]] ^ S[4][z[1]], X, x, 8);
            castExp(Z[3] ^ S[4][x[10]] ^ S[5][x[9]] ^ S[6][x[11]] ^ S[7][x[8]] ^ S[5][z[3]], X, x, 12);

            k[offK + 12] = S[4][x[8]] ^ S[5][x[9]] ^ S[6][x[7]] ^ S[7][x[6]] ^ S[4][x[3]];
            k[offK + 13] = S[4][x[10]] ^ S[5][x[11]] ^ S[6][x[5]] ^ S[7][x[4]] ^ S[5][x[7]];
            k[offK + 14] = S[4][x[12]] ^ S[5][x[13]] ^ S[6][x[3]] ^ S[7][x[2]] ^ S[6][x[8]];
            k[offK + 15] = S[4][x[14]] ^ S[5][x[15]] ^ S[6][x[1]] ^ S[7][x[0]] ^ S[7][x[13]];
        }

        for (int i = 0; i < 16; i++) {
            key[2 * i] = k[i];
            key[2 * i + 1] = (k[i + 16] + 16) & 31;
        }
        encNum = 0;
        decNum = 0;
    }

    public synchronized void setIvs(byte[] encryptIv, byte[] decryptIv) {
        Arrays.fill(encIv, (byte) 0);
        Arrays.fill(decIv, (byte) 0);
        if (encryptIv != null) System.arraycopy(encryptIv, 0, encIv, 0, Math.min(8, encryptIv.length));
        if (decryptIv != null) System.arraycopy(decryptIv, 0, decIv, 0, Math.min(8, decryptIv.length));
        encNum = 0;
        decNum = 0;
    }

    private static int applyOp(int a, int b, int op) {
        if (op == 0) return a + b;
        if (op == 1) return a - b;
        return a ^ b;
    }

    private int eCast(int r, int L, int R, int op1, int op2, int op3) {
        int km = key[2 * r];
        int kr = key[2 * r + 1];
        int t = rotl(applyOp(km, R, op1), kr);
        int[][] S = Co2SBoxes.S;
        int a = S[0][(t >>> 8) & 0xFF];
        int b = S[1][t & 0xFF];
        int c = S[2][(t >>> 24) & 0xFF];
        int d = S[3][(t >>> 16) & 0xFF];
        int f = applyOp(a, b, op2);
        f = applyOp(f, c, op3);
        f = applyOp(f, d, op1);
        return L ^ f;
    }

    private void encipher(byte[] iv) {
        int L = (iv[0] & 0xFF) | ((iv[1] & 0xFF) << 8) | ((iv[2] & 0xFF) << 16) | ((iv[3] & 0xFF) << 24);
        int R = (iv[4] & 0xFF) | ((iv[5] & 0xFF) << 8) | ((iv[6] & 0xFF) << 16) | ((iv[7] & 0xFF) << 24);
        int rounds = shortKey ? 12 : 16;
        int op1 = 0, op2 = 2, op3 = 1;
        for (int r = 0; r < rounds; r++) {
            if ((r & 1) == 0) L = eCast(r, L, R, op1, op2, op3);
            else R = eCast(r, R, L, op1, op2, op3);
            op1 = (op1 - 1) & 3; if (op1 == 3) op1 = 2;
            op2 = (op2 - 1) & 3; if (op2 == 3) op2 = 2;
            op3 = (op3 - 1) & 3; if (op3 == 3) op3 = 2;
        }
        // Write [R, L] in little-endian order matching CO2_CORE_DLL.CAST5.Encipher
        iv[0] = (byte) (R & 0xFF); iv[1] = (byte) ((R >>> 8) & 0xFF);
        iv[2] = (byte) ((R >>> 16) & 0xFF); iv[3] = (byte) ((R >>> 24) & 0xFF);
        iv[4] = (byte) (L & 0xFF); iv[5] = (byte) ((L >>> 8) & 0xFF);
        iv[6] = (byte) ((L >>> 16) & 0xFF); iv[7] = (byte) ((L >>> 24) & 0xFF);
    }

    public synchronized void encrypt(byte[] data, int offset, int length) {
        for (int i = 0; i < length; i++) {
            if (encNum == 0) {
                encipher(encIv);
            }
            int idx = encNum ^ 3;
            byte c = (byte) ((data[offset + i] ^ encIv[idx]) & 0xFF);
            data[offset + i] = c;
            encIv[idx] = c;
            encNum = (encNum + 1) & 7;
        }
    }

    public synchronized void decrypt(byte[] data, int offset, int length) {
        for (int i = 0; i < length; i++) {
            if (decNum == 0) {
                encipher(decIv);
            }
            int idx = decNum ^ 3;
            byte c = data[offset + i];
            data[offset + i] = (byte) ((c ^ decIv[idx]) & 0xFF);
            decIv[idx] = c;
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
        int start = (rawSecret.length > 1 && rawSecret[0] == 0) ? 1 : 0;
        byte[] secretBytes = Arrays.copyOfRange(rawSecret, start, rawSecret.length);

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
