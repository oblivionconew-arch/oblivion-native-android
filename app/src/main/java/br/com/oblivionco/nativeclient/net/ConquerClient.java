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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ConquerClient {
    public static final String SERVER_HOST = "163.176.168.106";
    public static final int AUTH_PORT = 9958;
    public static final String SERVER_NAME = "Oblivion";

    public static final int TYPE_PLAYER = 0;
    public static final int TYPE_NPC = 1;
    public static final int TYPE_MONSTER = 2;
    public static final int TYPE_GUARD = 3;
    public static final int TYPE_SOB_NPC = 4;

    public static class WorldEntity {
        public long uid;
        public String name;
        public int mesh;
        public int level;
        public int x, y;
        public int facing;
        public int hp, maxHp;
        public int type; // 0=player, 1=npc, 2=monster, 3=guard, 4=sobnpc
        public long lastUpdate;
    }

    public static class HeroState {
        public volatile long uid = 0;
        public volatile String name = "";
        public volatile int mesh = 0;
        public volatile int level = 1;
        public volatile int cls = 0;
        public volatile int hp = 100, maxHp = 100;
        public volatile int mp = 100, maxMp = 100;
        public volatile int mapId = 1002;
        public volatile int x = 438, y = 377;
        public volatile int facing = 0;
        public volatile long money = 0;
        public volatile long cps = 0;
    }

    public static class NpcOption {
        public final int optionId;
        public final String text;

        public NpcOption(int optionId, String text) {
            this.optionId = optionId;
            this.text = text;
        }
    }

    public static class NpcDialog {
        public long npcUid;
        public String npcName;
        public final StringBuilder text = new StringBuilder();
        public final List<NpcOption> options = new ArrayList<>();
        public boolean hasInput = false;
        public int inputMaxLen = 16;
        public boolean isMessageBox = false;
    }

    public interface Listener {
        void onStatus(String status);
        void onLoggedIn(HeroState hero);
        void onWorldUpdated();
        void onCombatEvent(long attackerUid, long targetUid, int x, int y, int damage, boolean killed);
        void onNpcDialog(NpcDialog dialog);
        void onChatMessage(String from, String text, int chatType);
        void onError(String error);
        void onDisconnected(String reason);
    }

    public final HeroState hero = new HeroState();
    public final Map<Long, WorldEntity> entities = new ConcurrentHashMap<>();
    public volatile long selectedTargetUid = 0;

    private final Listener listener;
    private final ExecutorService sendExec = Executors.newSingleThreadExecutor();
    private volatile Socket gameSocket;
    private volatile OutputStream gameOut;
    private volatile GameCrypto gameCrypto;
    private volatile boolean running = false;
    private volatile boolean loginConfirmed = false;
    private volatile NpcDialog pendingDialog = null;
    private volatile long lastNpcClickedUid = 0;

    public ConquerClient(Listener listener) {
        this.listener = listener;
    }

    public void connect(final String username, final String password) {
        disconnect();
        running = true;
        loginConfirmed = false;
        selectedTargetUid = 0;
        pendingDialog = null;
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
                byte[] srvBytes = SERVER_NAME.getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(srvBytes, 0, authPkt, 136, Math.min(srvBytes.length, 16));
                byte[] macBytes = "001122334455".getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(macBytes, 0, authPkt, 152, macBytes.length);

                authCrypto.encrypt(authPkt, authPkt.length);
                aOut.write(authPkt);
                aOut.flush();

                byte[] resp = new byte[128];
                int respTotal = 0;
                while (respTotal < 40) {
                    int r = aIn.read(resp, respTotal, resp.length - respTotal);
                    if (r <= 0) break;
                    respTotal += r;
                }
                authSock.close();
                if (respTotal < 32) {
                    listener.onError("Resposta invalida do AuthServer (" + respTotal + " bytes).");
                    return;
                }
                authCrypto.decrypt(resp, respTotal);

                long token = getU32(resp, 4);
                int gamePort = getU16(resp, 16);
                String gameIp = readCString(resp, 24, 16);

                if (token == 0 || gameIp.isEmpty() || gamePort == 0) {
                    listener.onError("Login recusado (usuario/senha invalidos ou IP bloqueado).");
                    return;
                }

                // 2. GameServer (5816) with CO2_CORE_DLL.CAST5
                listener.onStatus("Autenticando no GameServer (" + gameIp + ":" + gamePort + ")...");
                Socket gs = new Socket();
                gs.connect(new InetSocketAddress(gameIp, gamePort), 7000);
                gs.setSoTimeout(8000);
                gs.setTcpNoDelay(true);
                gameSocket = gs;
                InputStream gIn = gs.getInputStream();
                gameOut = gs.getOutputStream();

                GameCrypto gc = new GameCrypto(GameCrypto.INITIAL_KEY.getBytes(StandardCharsets.US_ASCII));
                gameCrypto = gc;

                // Read DH server key packet (~333 bytes ending with TQServer)
                ByteArrayOutputStream dhStream = new ByteArrayOutputStream();
                byte[] tmp = new byte[2048];
                while (dhStream.size() < 512) {
                    int r = gIn.read(tmp);
                    if (r <= 0) throw new Exception("Conexao encerrada durante handshake DH.");
                    gc.decrypt(tmp, 0, r);
                    dhStream.write(tmp, 0, r);
                    byte[] cur = dhStream.toByteArray();
                    if (cur.length >= 250) {
                        String tail = new String(cur, cur.length - 8, 8, StandardCharsets.US_ASCII);
                        if ("TQServer".equals(tail)) break;
                    }
                }
                byte[] dhRaw = dhStream.toByteArray();

                // Parse ServerDH packet: 11 junk + 4 len + 4 junkLen + junk + iv2 + iv1 + P + G + srvPub
                int pos = 11 + 4;
                int junkLen = (int) getU32(dhRaw, pos);
                pos += 4 + junkLen;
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

                // Build Client DH reply (11 junk + 4(156) + 4(12) + 12 junk + 4(128) + 128 hex + TQClient)
                SecureRandom rng = new SecureRandom();
                byte[] j11 = new byte[11];
                byte[] j12 = new byte[12];
                rng.nextBytes(j11);
                rng.nextBytes(j12);
                byte[] pubAscii = dh.clientPublicKeyHex.getBytes(StandardCharsets.US_ASCII);
                ByteArrayOutputStream dhCli = new ByteArrayOutputStream();
                dhCli.write(j11);
                dhCli.write(u32Bytes(156));
                dhCli.write(u32Bytes(12));
                dhCli.write(j12);
                dhCli.write(u32Bytes(pubAscii.length));
                dhCli.write(pubAscii);
                dhCli.write("TQClient".getBytes(StandardCharsets.US_ASCII));
                byte[] dhCliBytes = dhCli.toByteArray();
                gc.encrypt(dhCliBytes, 0, dhCliBytes.length);
                gameOut.write(dhCliBytes);
                gameOut.flush();

                // Switch to negotiated CAST5 key + IVs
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
                startKeepAliveLoop();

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
                        if (pLen2 < 4 || fullLen > 65536) {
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

    private void startKeepAliveLoop() {
        new Thread(() -> {
            while (running) {
                try {
                    Thread.sleep(15000);
                    if (running && loginConfirmed && hero.uid != 0) {
                        sendPing();
                    }
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }, "ConquerPingThread").start();
    }

    private void handlePacket(int type, int len, byte[] pkt) {
        try {
            switch (type) {
                case 1006: { // CharacterInfo (HeroInformation)
                    hero.uid = getU32(pkt, 8);
                    hero.mesh = (int) getU32(pkt, 14);
                    hero.money = getU32(pkt, 22);
                    hero.cps = getU32(pkt, 30);
                    if (len > 80) hero.level = pkt[80] & 0xFF;
                    if (len > 81) hero.cls = pkt[81] & 0xFF;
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
                            selectedTargetUid = 0;
                            if (actId == 74) {
                                sendAction(114, 0, hero.x, hero.y); // GetSurroundings
                            }
                            if (!loginConfirmed && hero.uid != 0) {
                                loginConfirmed = true;
                                listener.onLoggedIn(hero);
                            }
                            listener.onWorldUpdated();
                        }
                    } else if (actId == 135) { // RemoveEntity
                        entities.remove(uid);
                        if (selectedTargetUid == uid) selectedTargetUid = 0;
                        listener.onWorldUpdated();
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
                            if (e != null) {
                                e.x = jx;
                                e.y = jy;
                                e.facing = facing;
                                e.lastUpdate = System.currentTimeMillis();
                            }
                        }
                        listener.onWorldUpdated();
                    } else if (actId == 145) { // Die
                        WorldEntity e = entities.get(uid);
                        if (e != null) {
                            e.hp = 0;
                            if (e.type == TYPE_MONSTER) entities.remove(uid);
                            listener.onWorldUpdated();
                        }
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
                            e.facing = dir;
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
                case 10017: { // UpdateProto (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    long uid = f.getLong(2, 0);
                    List<byte[]> flags = f.getBytesList(3);
                    for (byte[] item : flags) {
                        ProtoCodec.Fields uf = ProtoCodec.decode(item, 0, item.length);
                        int uType = uf.getInt(1, -1);
                        long val = uf.getLong(2, 0);
                        if (uid == hero.uid) {
                            switch (uType) {
                                case 0: hero.hp = (int) val; break;
                                case 1: hero.maxHp = Math.max(1, (int) val); break;
                                case 2: hero.mp = (int) val; break;
                                case 3: hero.maxMp = Math.max(1, (int) val); break;
                                case 4: hero.money = val; break;
                                case 12: hero.level = (int) val; break;
                                case 29: hero.cps = val; break;
                            }
                        } else {
                            WorldEntity e = entities.get(uid);
                            if (e != null && uType == 0) {
                                e.hp = (int) val;
                                if (e.hp > e.maxHp) e.maxHp = e.hp;
                            }
                        }
                    }
                    listener.onWorldUpdated();
                    break;
                }
                case 2030: { // NpcSpawnProto (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    long uid = f.getLong(2, 0);
                    int nx = f.getInt(4, 0);
                    int ny = f.getInt(5, 0);
                    int mesh = f.getInt(6, 0);
                    List<byte[]> nameBytes = f.getBytesList(9);
                    String name = !nameBytes.isEmpty()
                            ? new String(nameBytes.get(0), StandardCharsets.ISO_8859_1).trim()
                            : "NPC #" + uid;
                    if (uid > 0 && nx > 0 && ny > 0) {
                        WorldEntity npc = new WorldEntity();
                        npc.uid = uid;
                        npc.x = nx;
                        npc.y = ny;
                        npc.mesh = mesh;
                        npc.type = TYPE_NPC;
                        npc.name = name.isEmpty() ? ("NPC #" + uid) : name;
                        npc.hp = 100;
                        npc.maxHp = 100;
                        npc.lastUpdate = System.currentTimeMillis();
                        entities.put(uid, npc);
                        listener.onWorldUpdated();
                    }
                    break;
                }
                case 1109: { // SobNpcSpawnProto (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    long uid = f.getLong(1, 0);
                    int maxHp = f.getInt(4, 100);
                    int hp = f.getInt(5, maxHp);
                    int sx = f.getInt(6, 0);
                    int sy = f.getInt(7, 0);
                    int mesh = f.getInt(8, 0);
                    List<byte[]> nameBytes = f.getBytesList(12);
                    String name = !nameBytes.isEmpty()
                            ? new String(nameBytes.get(0), StandardCharsets.ISO_8859_1).trim()
                            : "Alvo #" + uid;
                    if (uid > 0 && sx > 0 && sy > 0) {
                        WorldEntity ent = new WorldEntity();
                        ent.uid = uid;
                        ent.x = sx;
                        ent.y = sy;
                        ent.mesh = mesh;
                        ent.hp = hp;
                        ent.maxHp = Math.max(1, maxHp);
                        ent.type = TYPE_SOB_NPC;
                        ent.name = name.isEmpty() ? ("Alvo #" + uid) : name;
                        ent.lastUpdate = System.currentTimeMillis();
                        entities.put(uid, ent);
                        listener.onWorldUpdated();
                    }
                    break;
                }
                case 10014: { // PlayerProto (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    int mesh = f.getInt(1, 0);
                    long uid = f.getLong(2, 0);
                    int hp = f.getInt(23, 0);
                    int monsterLvl = f.getInt(26, 0);
                    int ex = f.getInt(27, 0);
                    int ey = f.getInt(28, 0);
                    int facing = f.getInt(30, 0);
                    int lvl = f.getInt(35, 1);
                    List<byte[]> nameBytes = f.getBytesList(97);
                    String name = "";
                    for (byte[] nb : nameBytes) {
                        if (nb.length > 0) {
                            name = new String(nb, StandardCharsets.ISO_8859_1).trim();
                            if (!name.isEmpty()) break;
                        }
                    }

                    if (uid == hero.uid) {
                        if (hp > 0) {
                            hero.hp = hp;
                            if (hp > hero.maxHp) hero.maxHp = hp;
                        }
                        if (ex > 0 && ey > 0) {
                            hero.x = ex;
                            hero.y = ey;
                        }
                        if (lvl > 0) hero.level = lvl;
                        listener.onWorldUpdated();
                    } else if (uid > 0 && ex > 0 && ey > 0) {
                        WorldEntity ent = entities.get(uid);
                        if (ent == null) ent = new WorldEntity();
                        ent.uid = uid;
                        ent.mesh = mesh;
                        ent.x = ex;
                        ent.y = ey;
                        ent.facing = facing;
                        ent.level = monsterLvl > 0 ? monsterLvl : lvl;
                        if (hp > 0) {
                            ent.hp = hp;
                            if (hp > ent.maxHp) ent.maxHp = hp;
                        }
                        if (name.startsWith("Guard") || mesh == 900) {
                            ent.type = TYPE_GUARD;
                        } else if (uid >= 1000000) {
                            ent.type = TYPE_PLAYER;
                        } else {
                            ent.type = TYPE_MONSTER;
                        }
                        ent.name = name.isEmpty() ? ("Mob #" + uid) : name;
                        ent.lastUpdate = System.currentTimeMillis();
                        entities.put(uid, ent);
                        listener.onWorldUpdated();
                    }
                    break;
                }
                case 1022: { // AttackProto (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    long attacker = f.getLong(4, 0);
                    long attacked = f.getLong(5, 0);
                    int ax = f.getInt(7, 0);
                    int ay = f.getInt(8, 0);
                    int atkType = f.getInt(13, 0);
                    int dmg = f.getInt(15, 0);
                    boolean killed = (atkType == 14); // Death
                    if (attacked > 0) {
                        WorldEntity target = entities.get(attacked);
                        if (target != null) {
                            if (dmg > 0) target.hp = Math.max(0, target.hp - dmg);
                            if (killed) target.hp = 0;
                        } else if (attacked == hero.uid && dmg > 0) {
                            hero.hp = Math.max(0, hero.hp - dmg);
                        }
                    }
                    listener.onCombatEvent(attacker, attacked, ax, ay, dmg, killed);
                    listener.onWorldUpdated();
                    break;
                }
                case 1105: { // SpellUseSkill (Protobuf)
                    int protoLen = Math.max(0, len - 4);
                    ProtoCodec.Fields f = ProtoCodec.decode(pkt, 4, protoLen);
                    long attacker = f.getLong(1, 0);
                    int sx = f.getInt(3, hero.x);
                    int sy = f.getInt(4, hero.y);
                    List<byte[]> targets = f.getBytesList(10);
                    for (byte[] tb : targets) {
                        ProtoCodec.Fields df = ProtoCodec.decode(tb, 0, tb.length);
                        long tid = df.getLong(1, 0);
                        int dmg = df.getInt(2, 0);
                        WorldEntity target = entities.get(tid);
                        int tx = sx, ty = sy;
                        if (target != null) {
                            tx = target.x; ty = target.y;
                            if (dmg > 0) target.hp = Math.max(0, target.hp - dmg);
                        }
                        listener.onCombatEvent(attacker, tid, tx, ty, dmg, false);
                    }
                    listener.onWorldUpdated();
                    break;
                }
                case 2032: { // NpcReply (binary: OptionID@14, InteractType@15, DontDisplay@16, TextLen@17, Text@18)
                    if (len >= 18) {
                        int optId = pkt[14] & 0xFF;
                        int itype = pkt[15] & 0xFF;
                        int tlen = pkt[17] & 0xFF;
                        String rawTxt = (tlen > 0 && 18 + tlen <= len)
                                ? new String(pkt, 18, tlen, StandardCharsets.ISO_8859_1).replace('~', ' ')
                                : "";
                        if (itype == 4) { // Avatar -> start fresh dialog
                            pendingDialog = createNewDialog();
                        } else if (pendingDialog == null) {
                            pendingDialog = createNewDialog();
                        }
                        if (itype == 1 && !rawTxt.isEmpty()) { // Dialog text
                            if (pendingDialog.text.length() > 0) pendingDialog.text.append('\n');
                            pendingDialog.text.append(rawTxt);
                        } else if (itype == 2 && !rawTxt.isEmpty()) { // Option
                            pendingDialog.options.add(new NpcOption(optId, rawTxt));
                        } else if (itype == 3) { // Input prompt
                            pendingDialog.hasInput = true;
                            if (!rawTxt.isEmpty()) {
                                if (pendingDialog.text.length() > 0) pendingDialog.text.append('\n');
                                pendingDialog.text.append(rawTxt);
                            }
                        } else if (itype == 6) { // MessageBox
                            NpcDialog mb = createNewDialog();
                            mb.isMessageBox = true;
                            mb.text.append(rawTxt);
                            mb.options.add(new NpcOption(255, "OK"));
                            mb.options.add(new NpcOption(0, "Cancelar"));
                            pendingDialog = null;
                            listener.onNpcDialog(mb);
                        } else if (itype == 100) { // Finish
                            NpcDialog done = pendingDialog;
                            pendingDialog = null;
                            if (done != null && (done.text.length() > 0 || !done.options.isEmpty())) {
                                listener.onNpcDialog(done);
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

    private NpcDialog createNewDialog() {
        NpcDialog d = new NpcDialog();
        d.npcUid = lastNpcClickedUid;
        WorldEntity ent = entities.get(lastNpcClickedUid);
        d.npcName = (ent != null && ent.name != null) ? ent.name : "NPC";
        return d;
    }

    public void sendPing() {
        byte[] pkt = new byte[112];
        putU16(pkt, 0, 104);
        putU16(pkt, 2, 1009);
        putU32(pkt, 4, System.currentTimeMillis() & 0x7FFFFFFFL);
        putU32(pkt, 8, hero.uid);
        pkt[20] = 27; // ItemUsage.Ping
        System.arraycopy("TQClient".getBytes(StandardCharsets.US_ASCII), 0, pkt, 104, 8);
        sendRawEncrypted(pkt);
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
        int oldX = hero.x;
        int oldY = hero.y;
        int dx = targetX - oldX;
        int dy = targetY - oldY;
        int facing = angleFromDelta(dx, dy);
        long dwParam = (targetX & 0xFFFFL) | ((targetY & 0xFFFFL) << 16);

        // Server reads NewX(7)/NewY(8) as target destination, and wParam1(14)/wParam2(15) as origin!
        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, hero.uid);
        ProtoCodec.writeTagVarint(pb, 3, dwParam);
        ProtoCodec.writeTagVarint(pb, 5, 0);
        ProtoCodec.writeTagVarint(pb, 7, targetX);
        ProtoCodec.writeTagVarint(pb, 8, targetY);
        ProtoCodec.writeTagVarint(pb, 9, System.currentTimeMillis() & 0x7FFFFFFFL);
        ProtoCodec.writeTagVarint(pb, 10, 0);
        ProtoCodec.writeTagVarint(pb, 12, 137); // Jump
        ProtoCodec.writeTagVarint(pb, 13, facing);
        ProtoCodec.writeTagVarint(pb, 14, oldX);
        ProtoCodec.writeTagVarint(pb, 15, oldY);
        ProtoCodec.writeTagVarint(pb, 16, 0);
        ProtoCodec.writeTagVarint(pb, 22, 0);
        ProtoCodec.writeTagVarint(pb, 23, 0);
        ProtoCodec.writeTagBytes(pb, 24, new byte[0]);
        sendProtoPacket(10010, pb.toByteArray());

        hero.x = targetX;
        hero.y = targetY;
        hero.facing = facing;
        listener.onWorldUpdated();
    }

    public void sendUsePortal(int px, int py) {
        if (!running || hero.uid == 0) return;
        long dwParam = (px & 0xFFFFL) | ((py & 0xFFFFL) << 16);
        sendAction(85, dwParam, px, py);
    }

    public void sendNpcClick(long npcUid) {
        if (!running || hero.uid == 0 || npcUid <= 0) return;
        lastNpcClickedUid = npcUid;
        pendingDialog = null;
        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, 0);
        ProtoCodec.writeTagVarint(pb, 2, npcUid);
        ProtoCodec.writeTagVarint(pb, 3, 0);
        ProtoCodec.writeTagVarint(pb, 4, 0);
        sendProtoPacket(2031, pb.toByteArray());
    }

    public void sendNpcOption(int optionId, int interactType, String input) {
        if (!running || hero.uid == 0) return;
        byte[] inBytes = (input != null && !input.isEmpty())
                ? input.getBytes(StandardCharsets.ISO_8859_1)
                : new byte[0];
        int inLen = Math.min(inBytes.length, 250);
        int payloadLen = Math.max(21 + inLen, 28);
        byte[] pkt = new byte[payloadLen + 8];
        putU16(pkt, 0, payloadLen);
        putU16(pkt, 2, 2032);
        putU32(pkt, 4, System.currentTimeMillis() & 0x7FFFFFFFL);
        pkt[14] = (byte) (optionId & 0xFF);
        pkt[15] = (byte) (interactType & 0xFF);
        pkt[16] = 1;
        pkt[17] = (byte) inLen;
        if (inLen > 0) System.arraycopy(inBytes, 0, pkt, 18, inLen);
        System.arraycopy("TQClient".getBytes(StandardCharsets.US_ASCII), 0, pkt, payloadLen, 8);
        sendRawEncrypted(pkt);
    }

    public void sendAttack(WorldEntity target, int spellId) {
        if (!running || hero.uid == 0) return;
        long targetUid = target != null ? target.uid : 0;
        int tx = target != null ? target.x : (hero.x + dirDelta(hero.facing)[0]);
        int ty = target != null ? target.y : (hero.y + dirDelta(hero.facing)[1]);
        int atkType = (spellId > 0) ? 24 : 2; // 2=Physical Melee, 24=Magic

        long now = System.currentTimeMillis() & 0x7FFFFFFFL;
        ByteArrayOutputStream pb = new ByteArrayOutputStream();
        ProtoCodec.writeTagVarint(pb, 1, now);
        ProtoCodec.writeTagVarint(pb, 2, now);
        ProtoCodec.writeTagVarint(pb, 4, hero.uid);
        ProtoCodec.writeTagVarint(pb, 5, targetUid);
        ProtoCodec.writeTagVarint(pb, 7, tx);
        ProtoCodec.writeTagVarint(pb, 8, ty);
        ProtoCodec.writeTagVarint(pb, 13, atkType);
        ProtoCodec.writeTagVarint(pb, 15, spellId);
        ProtoCodec.writeTagVarint(pb, 16, 0);
        ProtoCodec.writeTagVarint(pb, 17, 0);
        ProtoCodec.writeTagVarint(pb, 19, spellId);
        ProtoCodec.writeTagVarint(pb, 25, 0);
        ProtoCodec.writeTagVarint(pb, 26, 0);
        sendProtoPacket(1022, pb.toByteArray());
    }

    public WorldEntity findNearestAttackable(int maxRange) {
        WorldEntity best = null;
        int bestDist = Integer.MAX_VALUE;
        for (WorldEntity e : entities.values()) {
            if (e.type != TYPE_MONSTER && e.type != TYPE_SOB_NPC && e.type != TYPE_PLAYER) continue;
            int d = Math.max(Math.abs(e.x - hero.x), Math.abs(e.y - hero.y));
            if (d <= maxRange && d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    public WorldEntity findNearestNpc(int maxRange) {
        WorldEntity best = null;
        int bestDist = Integer.MAX_VALUE;
        for (WorldEntity e : entities.values()) {
            if (e.type != TYPE_NPC) continue;
            int d = Math.max(Math.abs(e.x - hero.x), Math.abs(e.y - hero.y));
            if (d <= maxRange && d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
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
        ProtoCodec.writeTagBytes(pb, 24, new byte[0]);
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
        double a = Math.atan2(dy, dx);
        double deg = Math.toDegrees(a);
        if (deg < 0) deg += 360;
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
