package br.com.oblivionco.nativeclient.net;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ConquerClient {
    public static final String SERVER_HOST = "163.176.168.106";
    public static final int AUTH_PORT = 9958;
    public static final String SERVER_NAME = "Oblivion";

    public static class WorldEntity {
        public long uid;
        public String name;
        public int x, y;
        public int hp, maxHp;
        public int type; // 0=player, 1=npc, 2=monster
        public long lastUpdate;
    }

    public static class HeroState {
        public volatile long uid = 0;
        public volatile String name = "";
        public volatile int level = 1;
        public volatile int hp = 100, maxHp = 100;
        public volatile int mp = 100, maxMp = 100;
        public volatile int mapId = 1002;
        public volatile int x = 438, y = 377;
        public volatile int facing = 0;
        public volatile long money = 0;
        public volatile long cps = 0;
    }

    public interface Listener {
        void onStatus(String status);
        void onLoggedIn(HeroState hero);
        void onWorldUpdated();
        void onChatMessage(String from, String text, int chatType);
        void onError(String error);
        void onDisconnected(String reason);
    }

    public final HeroState hero = new HeroState();
    public final Map<Long, WorldEntity> entities = new ConcurrentHashMap<>();

    private final Listener listener;
    private final ExecutorService sendExec = Executors.newSingleThreadExecutor();
    private volatile Socket gameSocket;
    private volatile OutputStream gameOut;
    private volatile GameCrypto gameCrypto;
    private volatile boolean running = false;
    private volatile boolean loginConfirmed = false;

    public ConquerClient(Listener listener) {
        this.listener = listener;
    }

    public void connect(final String username, final String password) {
        disconnect();
        running = true;
        loginConfirmed = false;
        entities.clear();

        new Thread(() -> {
            try {
                // 1. AuthServer (9958)
                listener.onStatus("Conectando ao AuthServer (" + SERVER_HOST + ":" + AUTH_PORT + ")...");
                Socket authSock = new Socket();
                authSock.connect(new InetSocketAddress(SERVER_HOST, AUTH_PORT), 7000);
                authSock.setSoTimeout(7000);
                InputStream aIn = authSock.getInputStream();
                OutputStream aOut = authSock.getOutputStream();

                AuthCrypto authCrypto = new AuthCrypto();
                byte[] seedBuf = new byte[64];
                int seedRead = aIn.read(seedBuf);
                if (seedRead < 8) {
                    authSock.close();
                    listener.onError("AuthServer nao respondeu ao handshake.");
                    return;
                }
                authCrypto.decrypt(seedBuf, seedRead);

                // Build Authentications packet (312 bytes)
                byte[] authPkt = new byte[312];
                putU16(authPkt, 0, 312);
                putU16(authPkt, 2, 1636);
                byte[] uBytes = username.getBytes(StandardCharsets.ISO_8859_1);
                System.arraycopy(uBytes, 0, authPkt, 4, Math.min(uBytes.length, 32));
                byte[] pwEnc = AuthCrypto.encryptPassword(password);
                System.arraycopy(pwEnc, 0, authPkt, 72, 32);
                byte[] sBytes = SERVER_NAME.getBytes(StandardCharsets.ISO_8859_1);
                System.arraycopy(sBytes, 0, authPkt, 136, Math.min(sBytes.length, 16));
                byte[] macBytes = "001122334455".getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(macBytes, 0, authPkt, 152, 12);

                authCrypto.encrypt(authPkt, authPkt.length);
                aOut.write(authPkt);
                aOut.flush();

                byte[] fwdBuf = new byte[128];
                int fwdRead = aIn.read(fwdBuf);
                authSock.close();
                if (fwdRead < 40) {
                    listener.onError("Resposta invalida do AuthServer.");
                    return;
                }
                authCrypto.decrypt(fwdBuf, fwdRead);
                long token = getU32(fwdBuf, 4);
                long ftype = getU32(fwdBuf, 12);
                int gamePort = getU16(fwdBuf, 16);
                String gameIp = readCString(fwdBuf, 24, 16);

                if (ftype == 1) {
                    listener.onError("Senha incorreta!");
                    return;
                } else if (ftype == 57) {
                    listener.onError("Conta '" + username + "' nao encontrada!");
                    return;
                } else if (ftype == 25) {
                    listener.onError("Conta banida!");
                    return;
                }
                if (gameIp.isEmpty() || gamePort == 0) {
                    gameIp = SERVER_HOST;
                    gamePort = 5816;
                }

                // 2. GameServer (5816) + DH Key Exchange
                listener.onStatus("Autenticado! Conectando ao GameServer " + gameIp + ":" + gamePort + "...");
                Socket gs = new Socket();
                gs.connect(new InetSocketAddress(gameIp, gamePort), 8000);
                gs.setTcpNoDelay(true);
                gs.setSoTimeout(15000);
                gameSocket = gs;
                InputStream gIn = gs.getInputStream();
                gameOut = gs.getOutputStream();

                GameCrypto gc = new GameCrypto(GameCrypto.INITIAL_KEY.getBytes(StandardCharsets.US_ASCII));
                gameCrypto = gc;

                // Read ServerKeyPacket dynamically until decrypted tail ends with "TQServer"
                ByteArrayOutputStream dhStream = new ByteArrayOutputStream();
                byte[] dhTmp = new byte[1024];
                byte[] dhRaw = null;
                long dhDeadline = System.currentTimeMillis() + 8000;
                while (System.currentTimeMillis() < dhDeadline) {
                    int n = gIn.read(dhTmp);
                    if (n <= 0) break;
                    gc.decrypt(dhTmp, 0, n);
                    dhStream.write(dhTmp, 0, n);
                    byte[] cur = dhStream.toByteArray();
                    if (cur.length >= 64) {
                        String tail = new String(cur, cur.length - 8, 8, StandardCharsets.US_ASCII);
                        if ("TQServer".equals(tail)) {
                            dhRaw = cur;
                            break;
                        }
                    }
                }
                if (dhRaw == null) {
                    listener.onError("Falha no handshake DH com GameServer.");
                    disconnect();
                    return;
                }

                // Parse ServerKeyPacket
                int pos = 11;
                pos += 4; // total size
                int junkLen = (int) getU32(dhRaw, pos); pos += 4 + junkLen;
                int iv2Len = (int) getU32(dhRaw, pos); pos += 4;
                byte[] clientIv = new byte[iv2Len];
                System.arraycopy(dhRaw, pos, clientIv, 0, iv2Len); pos += iv2Len;
                int iv1Len = (int) getU32(dhRaw, pos); pos += 4;
                byte[] serverIv = new byte[iv1Len];
                System.arraycopy(dhRaw, pos, serverIv, 0, iv1Len); pos += iv1Len;
                int pLen = (int) getU32(dhRaw, pos); pos += 4;
                String pHex = new String(dhRaw, pos, pLen, StandardCharsets.US_ASCII); pos += pLen;
                int gLen = (int) getU32(dhRaw, pos); pos += 4;
                String gHex = new String(dhRaw, pos, gLen, StandardCharsets.US_ASCII); pos += gLen;
                int pubLen = (int) getU32(dhRaw, pos); pos += 4;
                String srvPubHex = new String(dhRaw, pos, pubLen, StandardCharsets.US_ASCII);

                GameCrypto.DhResult dh = GameCrypto.computeDiffieHellman(pHex, gHex, srvPubHex);

                // Send Client DH packet
                SecureRandom rng = new SecureRandom();
                byte[] pad = new byte[11]; rng.nextBytes(pad);
                byte[] junk = new byte[12]; rng.nextBytes(junk);
                ByteArrayOutputStream dhOut = new ByteArrayOutputStream();
                dhOut.write(pad);
                dhOut.write(u32Bytes(4 + 12 + 4 + 128 + 8));
                dhOut.write(u32Bytes(12));
                dhOut.write(junk);
                dhOut.write(u32Bytes(128));
                dhOut.write(dh.clientPublicKeyHex.getBytes(StandardCharsets.US_ASCII));
                dhOut.write("TQClient".getBytes(StandardCharsets.US_ASCII));
                byte[] dhCliBytes = dhOut.toByteArray();
                gc.encrypt(dhCliBytes, 0, dhCliBytes.length);
                gameOut.write(dhCliBytes);
                gameOut.flush();

                // Switch to negotiated CAST5 key + IVs
                // Server calls SetIvs(_clientIv, _serverIv) -> server encrypt uses _clientIv, decrypt uses _serverIv.
                // So client encrypt uses _serverIv, decrypt uses _clientIv!
                gc.setKey(dh.sharedCastKey);
                gc.setIvs(serverIv, clientIv);

                // Send Connect packet (1052, 32 + 8 = 40 bytes)
                byte[] connPkt = new byte[40];
                putU16(connPkt, 0, 32);
                putU16(connPkt, 2, 1052);
                putU32(connPkt, 4, token);
                putU32(connPkt, 8, 2); // ForwardType.Ready
                connPkt[14] = 'E';
                connPkt[15] = 'n';
                System.arraycopy("TQClient".getBytes(StandardCharsets.US_ASCII), 0, connPkt, 32, 8);
                sendRawEncrypted(connPkt);

                listener.onStatus("Entrando no mundo de Oblivion-CO...");
                gs.setSoTimeout(0);

                // 3. Receive loop
                byte[] rxTmp = new byte[8192];
                ByteArrayOutputStream acc = new ByteArrayOutputStream();
                while (running) {
                    int n = gIn.read(rxTmp);
                    if (n <= 0) break;
                    gc.decrypt(rxTmp, 0, n);
                    acc.write(rxTmp, 0, n);

                    byte[] buf = acc.toByteArray();
                    int off = 0;
                    while (off + 4 <= buf.length) {
                        int pLen2 = getU16(buf, off);
                        int pType = getU16(buf, off + 2);
                        int fullLen = pLen2 + 8;
                        if (pLen2 < 4 || fullLen > 32768) {
                            off = buf.length;
                            break;
                        }
                        if (off + fullLen > buf.length) break;
                        byte[] pkt = new byte[fullLen];
                        System.arraycopy(buf, off, pkt, 0, fullLen);
                        handlePacket(pType, pLen2, pkt);
                        off += fullLen;
                    }
                    acc.reset();
                    if (off < buf.length) {
                        acc.write(buf, off, buf.length - off);
                    }
                }
                if (running) {
                    listener.onDisconnected("Conexao encerrada pelo servidor.");
                }
            } catch (Exception e) {
                if (running) {
                    listener.onError("Erro de conexao: " + e.getMessage());
                }
            }
        }, "ConquerNetThread").start();
    }

    private void handlePacket(int type, int len, byte[] pkt) {
        try {
            switch (type) {
                case 1006: { // CharacterInfo (HeroInformation)
                    hero.uid = getU32(pkt, 8);
                    hero.money = getU32(pkt, 22);
                    hero.cps = getU32(pkt, 30);
                    if (len > 80) hero.level = pkt[80] & 0xFF;
                    String foundName = "";
                    if (len > 151) {
                        int nLen = pkt[149] & 0xFF;
                        if (nLen > 0 && nLen <= 32 && 150 + nLen <= len) {
                            foundName = new String(pkt, 150, nLen, StandardCharsets.ISO_8859_1);
                        }
                    }
                    if (foundName.isEmpty()) foundName = extractHeroName(pkt, len);
                    if (!foundName.isEmpty()) hero.name = foundName;
                    if (!loginConfirmed) {
                        loginConfirmed = true;
                        sendAction(74, hero.mapId, hero.x, hero.y); // SetLocation
                        sendAction(251, 0, hero.x, hero.y);         // CompleteLogin
                        listener.onLoggedIn(hero);
                    }
                    listener.onWorldUpdated();
                    break;
                }
                case 10010: { // MsgActionProto (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    long uid = f.getLong(1, 0);
                    int dwParam = f.getInt(3, 0);
                    int newX = f.getInt(7, 0);
                    int newY = f.getInt(8, 0);
                    int actId = f.getInt(12, 0);
                    int facing = f.getInt(13, 0);
                    int wParam1 = f.getInt(14, 0);
                    int wParam2 = f.getInt(15, 0);

                    if (actId == 74 || actId == 86) { // SetLocation / ChangeMap
                        if (uid == hero.uid || hero.uid == 0) {
                            if (dwParam > 0) hero.mapId = dwParam;
                            if (wParam1 > 0 && wParam2 > 0) {
                                hero.x = wParam1;
                                hero.y = wParam2;
                            } else if (newX > 0 && newY > 0) {
                                hero.x = newX;
                                hero.y = newY;
                            }
                            entities.clear();
                            if (!loginConfirmed && hero.uid != 0) {
                                loginConfirmed = true;
                                listener.onLoggedIn(hero);
                            }
                            listener.onWorldUpdated();
                        }
                    } else if (actId == 137) { // Jump
                        int jx = (dwParam & 0xFFFF);
                        int jy = ((dwParam >>> 16) & 0xFFFF);
                        if (jx == 0 && jy == 0) { jx = newX; jy = newY; }
                        if (uid == hero.uid) {
                            hero.x = jx;
                            hero.y = jy;
                            hero.facing = facing;
                        } else {
                            WorldEntity e = entities.get(uid);
                            if (e != null) { e.x = jx; e.y = jy; e.lastUpdate = System.currentTimeMillis(); }
                        }
                        listener.onWorldUpdated();
                    }
                    break;
                }
                case 10005: { // GroundMovement (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    int dir = f.getInt(1, 0) % 8;
                    long uid = f.getLong(2, 0);
                    int[] delta = dirDelta(dir);
                    if (uid == hero.uid) {
                        hero.x += delta[0];
                        hero.y += delta[1];
                        hero.facing = dir;
                    } else {
                        WorldEntity e = entities.get(uid);
                        if (e != null) {
                            e.x += delta[0];
                            e.y += delta[1];
                            e.lastUpdate = System.currentTimeMillis();
                        }
                    }
                    listener.onWorldUpdated();
                    break;
                }
                case 1004: { // CMsgTalk (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    int chatType = f.getInt(2, 2000);
                    List<byte[]> strs = f.getBytesList(10);
                    String from = strs.size() > 0 ? new String(strs.get(0), StandardCharsets.ISO_8859_1) : "SYSTEM";
                    String msg = strs.size() > 3 ? new String(strs.get(3), StandardCharsets.ISO_8859_1)
                            : (strs.size() > 2 ? new String(strs.get(2), StandardCharsets.ISO_8859_1) : "");
                    if ("NEW_ROLE".equals(msg)) {
                        listener.onError("Conta sem personagem! Crie um personagem primeiro.");
                    } else if (!msg.isEmpty()) {
                        listener.onChatMessage(from, msg, chatType);
                    }
                    break;
                }
                case 2030: { // NpcSpawn
                    if (len >= 20) {
                        long uid = getU32(pkt, 4);
                        int nx = getU16(pkt, 12);
                        int ny = getU16(pkt, 14);
                        WorldEntity npc = new WorldEntity();
                        npc.uid = uid;
                        npc.x = nx;
                        npc.y = ny;
                        npc.type = 1;
                        npc.name = "NPC #" + uid;
                        npc.lastUpdate = System.currentTimeMillis();
                        entities.put(uid, npc);
                        listener.onWorldUpdated();
                    }
                    break;
                }
                case 10014: { // EntitySpawn
                    if (len >= 60) {
                        long uid = getU32(pkt, 8);
                        if (uid != 0 && uid != hero.uid) {
                            int ex = getU16(pkt, 52);
                            int ey = getU16(pkt, 54);
                            if (ex > 0 && ex < 2000 && ey > 0 && ey < 2000) {
                                WorldEntity ent = new WorldEntity();
                                ent.uid = uid;
                                ent.x = ex;
                                ent.y = ey;
                                ent.type = (uid >= 1000000) ? 0 : 2;
                                ent.name = extractEntityName(pkt, len, uid);
                                ent.lastUpdate = System.currentTimeMillis();
                                entities.put(uid, ent);
                                listener.onWorldUpdated();
                            }
                        }
                    }
                    break;
                }
                default:
                    break;
            }
        } catch (Exception ignored) {
        }
    }

    public void sendWalk(int dir) {
        if (!running || hero.uid == 0) return;
        int d = ((dir % 8) + 8) % 8;
        int[] delta = dirDelta(d);
        hero.x += delta[0];
        hero.y += delta[1];
        hero.facing = d;
        listener.onWorldUpdated();

        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, d);
        ProtoCodec.writeTagVarint(pb, 2, hero.uid);
        ProtoCodec.writeTagVarint(pb, 3, 1); // Run
        ProtoCodec.writeTagVarint(pb, 4, System.currentTimeMillis() & 0x7FFFFFFFL);
        ProtoCodec.writeTagVarint(pb, 5, hero.mapId);
        sendProtoPacket(10005, pb.toByteArray());
    }

    public void sendJump(int targetX, int targetY) {
        if (!running || hero.uid == 0) return;
        int dx = targetX - hero.x;
        int dy = targetY - hero.y;
        int facing = angleFromDelta(dx, dy);
        long dwParam = (targetX & 0xFFFFL) | ((targetY & 0xFFFFL) << 16);

        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, hero.uid);
        ProtoCodec.writeTagVarint(pb, 3, dwParam);
        ProtoCodec.writeTagVarint(pb, 5, 0);
        ProtoCodec.writeTagVarint(pb, 7, hero.x);
        ProtoCodec.writeTagVarint(pb, 8, hero.y);
        ProtoCodec.writeTagVarint(pb, 9, System.currentTimeMillis() & 0x7FFFFFFFL);
        ProtoCodec.writeTagVarint(pb, 10, 0);
        ProtoCodec.writeTagVarint(pb, 12, 137); // Jump
        ProtoCodec.writeTagVarint(pb, 13, facing);
        ProtoCodec.writeTagVarint(pb, 14, targetX);
        ProtoCodec.writeTagVarint(pb, 15, targetY);
        ProtoCodec.writeTagVarint(pb, 16, 0);
        ProtoCodec.writeTagVarint(pb, 22, 0);
        ProtoCodec.writeTagVarint(pb, 23, 0);
        sendProtoPacket(10010, pb.toByteArray());

        hero.x = targetX;
        hero.y = targetY;
        hero.facing = facing;
        listener.onWorldUpdated();
    }

    public void sendAction(int actionId, long dwParam, int x, int y) {
        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, hero.uid);
        ProtoCodec.writeTagVarint(pb, 3, dwParam);
        ProtoCodec.writeTagVarint(pb, 5, 0);
        ProtoCodec.writeTagVarint(pb, 7, x);
        ProtoCodec.writeTagVarint(pb, 8, y);
        ProtoCodec.writeTagVarint(pb, 9, System.currentTimeMillis() & 0x7FFFFFFFL);
        ProtoCodec.writeTagVarint(pb, 10, 0);
        ProtoCodec.writeTagVarint(pb, 12, actionId);
        ProtoCodec.writeTagVarint(pb, 13, hero.facing);
        ProtoCodec.writeTagVarint(pb, 14, x);
        ProtoCodec.writeTagVarint(pb, 15, y);
        ProtoCodec.writeTagVarint(pb, 16, 0);
        ProtoCodec.writeTagVarint(pb, 22, 0);
        ProtoCodec.writeTagVarint(pb, 23, 0);
        sendProtoPacket(10010, pb.toByteArray());
    }

    public void sendChat(String text) {
        if (!running || text == null || text.trim().isEmpty()) return;
        String clean = text.trim();
        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, 0x00FFFFFF); // White
        ProtoCodec.writeTagVarint(pb, 2, 2000);       // Talk
        ProtoCodec.writeTagVarint(pb, 3, hero.uid);
        ProtoCodec.writeTagVarint(pb, 4, 0);
        ProtoCodec.writeTagVarint(pb, 5, 0);
        ProtoCodec.writeTagVarint(pb, 6, 0);
        ProtoCodec.writeTagVarint(pb, 7, 0);
        ProtoCodec.writeTagVarint(pb, 8, 0);
        ProtoCodec.writeTagVarint(pb, 9, 0);
        ProtoCodec.writeTagString(pb, 10, hero.name.isEmpty() ? "Player" : hero.name);
        ProtoCodec.writeTagString(pb, 10, "ALLUSERS");
        ProtoCodec.writeTagString(pb, 10, "");
        ProtoCodec.writeTagString(pb, 10, clean);
        sendProtoPacket(1004, pb.toByteArray());
        listener.onChatMessage(hero.name.isEmpty() ? "Voce" : hero.name, clean, 2000);
    }

    private void sendProtoPacket(int packetId, byte[] protoPayload) {
        int payloadLen = 4 + protoPayload.length;
        byte[] full = new byte[payloadLen + 8];
        putU16(full, 0, payloadLen);
        putU16(full, 2, packetId);
        System.arraycopy(protoPayload, 0, full, 4, protoPayload.length);
        System.arraycopy("TQClient".getBytes(StandardCharsets.US_ASCII), 0, full, payloadLen, 8);
        sendRawEncrypted(full);
    }

    private void sendRawEncrypted(byte[] pkt) {
        sendExec.execute(() -> {
            try {
                OutputStream out = gameOut;
                GameCrypto gc = gameCrypto;
                if (out == null || gc == null) return;
                byte[] copy = pkt.clone();
                gc.encrypt(copy, 0, copy.length);
                out.write(copy);
                out.flush();
            } catch (Exception ignored) {
            }
        });
    }

    public void disconnect() {
        running = false;
        try { if (gameSocket != null) gameSocket.close(); } catch (Exception ignored) {}
        gameSocket = null;
        gameOut = null;
    }

    public static int[] dirDelta(int dir) {
        // Conquer 8 directions: 0=S, 1=SW, 2=W, 3=NW, 4=N, 5=NE, 6=E, 7=SE
        switch (dir & 7) {
            case 0: return new int[]{0, 1};
            case 1: return new int[]{-1, 1};
            case 2: return new int[]{-1, 0};
            case 3: return new int[]{-1, -1};
            case 4: return new int[]{0, -1};
            case 5: return new int[]{1, -1};
            case 6: return new int[]{1, 0};
            case 7: return new int[]{1, 1};
            default: return new int[]{0, 0};
        }
    }

    public static int angleFromDelta(int dx, int dy) {
        double a = Math.atan2(dy, dx); // radians
        // Map atan2 to Conquer 0..7 (0=S(+y), 2=W(-x), 4=N(-y), 6=E(+x))
        double deg = Math.toDegrees(a);
        if (deg < 0) deg += 360;
        // 90=S(0), 135=SW(1), 180=W(2), 225=NW(3), 270=N(4), 315=NE(5), 0=E(6), 45=SE(7)
        int sector = (int) Math.round((deg - 90.0) / 45.0);
        return ((sector % 8) + 8) % 8;
    }

    public static String mapName(int mapId) {
        switch (mapId) {
            case 1002: return "Twin City";
            case 1011: return "Phoenix Castle";
            case 1020: return "Ape City";
            case 1000: return "Desert City";
            case 1015: return "Bird Island";
            case 1036: return "Market";
            case 1004: return "Job Center";
            case 1038: return "Guild War";
            default: return "Mapa " + mapId;
        }
    }

    private static String extractHeroName(byte[] pkt, int len) {
        // Scan trailing printable ASCII name from end of 1006 packet
        for (int i = len - 2; i >= Math.max(80, len - 64); i--) {
            int slen = pkt[i] & 0xFF;
            if (slen >= 2 && slen <= 16 && i + 1 + slen <= len) {
                boolean ok = true;
                for (int j = 0; j < slen; j++) {
                    int c = pkt[i + 1 + j] & 0xFF;
                    if (c < 32 || c > 126) { ok = false; break; }
                }
                if (ok) {
                    String s = new String(pkt, i + 1, slen, StandardCharsets.US_ASCII);
                    if (!"None".equals(s)) return s;
                }
            }
        }
        return "";
    }

    private static String extractEntityName(byte[] pkt, int len, long uid) {
        for (int i = len - 2; i >= Math.max(60, len - 40); i--) {
            int slen = pkt[i] & 0xFF;
            if (slen >= 2 && slen <= 20 && i + 1 + slen <= len) {
                boolean ok = true;
                for (int j = 0; j < slen; j++) {
                    int c = pkt[i + 1 + j] & 0xFF;
                    if (c < 32 || c > 126) { ok = false; break; }
                }
                if (ok) return new String(pkt, i + 1, slen, StandardCharsets.US_ASCII);
            }
        }
        return (uid >= 1000000 ? "Player " : "Mob ") + uid;
    }

    private static byte[] readExact(InputStream in, int n) throws Exception {
        byte[] buf = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(buf, got, n - got);
            if (r <= 0) throw new Exception("EOF antes de receber " + n + " bytes");
            got += r;
        }
        return buf;
    }

    private static void putU16(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
    }

    private static void putU32(byte[] b, int off, long v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
        b[off + 2] = (byte) ((v >>> 16) & 0xFF);
        b[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    private static byte[] u32Bytes(long v) {
        ByteBuffer bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt((int) v);
        return bb.array();
    }

    private static int getU16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long getU32(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }

    private static String readCString(byte[] b, int off, int maxLen) {
        int end = off;
        while (end < off + maxLen && end < b.length && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.US_ASCII).trim();
    }
}
