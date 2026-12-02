package br.com.oblivionco.nativeclient.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import br.com.oblivionco.nativeclient.map.DMapLoader;
import br.com.oblivionco.nativeclient.net.ConquerClient;

/**
 * Native 60 FPS Isometric 2D Canvas renderer for Oblivion-CO 7032.
 * Features:
 * - Real compressed DMap/map walkability, walls, water, and portals
 * - Entities (NPCs, Monsters, Guards, Players) with HP bars & target lock ring
 * - Smart touch: tap entity to talk/attack, tap ground to walk or Jump (PULAR ON)
 * - Minimap radar + floating combat damage/status text
 */
public class GameView extends View {
    private static final float TILE_W = 64f;
    private static final float TILE_H = 32f;
    private static final long JUMP_ANIM_MS = 380;

    public static class FloatingText {
        public final float worldX, worldY;
        public final String text;
        public final int color;
        public final long createdAt;

        public FloatingText(float worldX, float worldY, String text, int color) {
            this.worldX = worldX;
            this.worldY = worldY;
            this.text = text;
            this.color = color;
            this.createdAt = System.currentTimeMillis();
        }
    }

    private ConquerClient client;
    private DMapLoader mapLoader;
    private boolean jumpMode = false;

    private long jumpAnimStart = 0;
    private long attackAnimStart = 0;
    private float targetMarkerX = -1, targetMarkerY = -1;
    private long targetMarkerTime = 0;

    private final List<FloatingText> floatingTexts = new ArrayList<>();

    private final Paint groundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wallTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint heroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint entityPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint radarBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint radarDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path diamond = new Path();
    private final Path wallDiamond = new Path();

    public GameView(Context ctx, DMapLoader mapLoader) {
        super(ctx);
        this.mapLoader = mapLoader;

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1.0f);
        gridPaint.setColor(Color.argb(38, 255, 255, 255));

        wallTopPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(Color.argb(120, 0, 0, 0));

        heroPaint.setStyle(Paint.Style.FILL);
        entityPaint.setStyle(Paint.Style.FILL);

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(24f);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setShadowLayer(4f, 1f, 2f, Color.BLACK);

        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeWidth(3.5f);

        barBgPaint.setColor(Color.argb(200, 15, 15, 20));
        radarBgPaint.setColor(Color.argb(175, 12, 16, 28));
    }

    public void setClient(ConquerClient client) {
        this.client = client;
        postInvalidate();
    }

    public void setJumpMode(boolean jumpMode) {
        this.jumpMode = jumpMode;
        postInvalidate();
    }

    public boolean isJumpMode() {
        return jumpMode;
    }

    public void triggerAttackVisual() {
        attackAnimStart = System.currentTimeMillis();
        postInvalidateOnAnimation();
    }

    public void addFloatingText(int worldX, int worldY, String text, int color) {
        synchronized (floatingTexts) {
            floatingTexts.add(new FloatingText(worldX, worldY, text, color));
            if (floatingTexts.size() > 24) floatingTexts.remove(0);
        }
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        int mapId = (client != null) ? client.hero.mapId : 1002;
        int hx = (client != null) ? client.hero.x : 438;
        int hy = (client != null) ? client.hero.y : 377;

        canvas.drawColor(mapBgColor(mapId));

        float cx = w * 0.5f;
        float cy = h * 0.50f;
        DMapLoader.MapGrid grid = (mapLoader != null) ? mapLoader.loadMap(mapId) : null;

        // Draw isometric tiles around hero (-16..16)
        int radius = 16;
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                float sx = cx + (dx - dy) * (TILE_W * 0.5f);
                float sy = cy + (dx + dy) * (TILE_H * 0.5f);
                if (sx < -TILE_W || sx > w + TILE_W || sy < -TILE_H || sy > h + TILE_H) continue;

                int tx = hx + dx;
                int ty = hy + dy;
                int cell = (grid != null) ? grid.getCell(tx, ty) : DMapLoader.CELL_WALKABLE;
                boolean alt = ((tx + ty) & 1) == 0;

                if (cell == DMapLoader.CELL_PORTAL) {
                    groundPaint.setColor(Color.rgb(35, 195, 225));
                } else if (cell == DMapLoader.CELL_BLOCKED) {
                    groundPaint.setColor(blockedTileColor(mapId, alt));
                } else {
                    groundPaint.setColor(walkableTileColor(mapId, tx, ty, alt));
                }

                diamond.reset();
                diamond.moveTo(sx, sy - TILE_H * 0.5f);
                diamond.lineTo(sx + TILE_W * 0.5f, sy);
                diamond.lineTo(sx, sy + TILE_H * 0.5f);
                diamond.lineTo(sx - TILE_W * 0.5f, sy);
                diamond.close();

                canvas.drawPath(diamond, groundPaint);
                canvas.drawPath(diamond, gridPaint);

                // Subtle 3D cap on blocked wall tiles bordering walkable space
                if (cell == DMapLoader.CELL_BLOCKED && grid != null &&
                        (grid.getCell(tx + 1, ty) == DMapLoader.CELL_WALKABLE
                                || grid.getCell(tx, ty + 1) == DMapLoader.CELL_WALKABLE)) {
                    wallTopPaint.setColor(Color.argb(65, 0, 0, 0));
                    wallDiamond.reset();
                    wallDiamond.moveTo(sx, sy - TILE_H * 0.5f - 8f);
                    wallDiamond.lineTo(sx + TILE_W * 0.5f, sy - 8f);
                    wallDiamond.lineTo(sx, sy + TILE_H * 0.5f - 8f);
                    wallDiamond.lineTo(sx - TILE_W * 0.5f, sy - 8f);
                    wallDiamond.close();
                    canvas.drawPath(wallDiamond, wallTopPaint);
                }
            }
        }

        long now = System.currentTimeMillis();

        // Touch target ring
        if (targetMarkerX >= 0 && now - targetMarkerTime < 700) {
            float p = (now - targetMarkerTime) / 700f;
            markerPaint.setColor(jumpMode
                    ? Color.argb((int) (255 * (1 - p)), 255, 215, 0)
                    : Color.argb((int) (255 * (1 - p)), 90, 225, 255));
            canvas.drawCircle(targetMarkerX, targetMarkerY, 16f + p * 28f, markerPaint);
            postInvalidateOnAnimation();
        }

        // Draw entities sorted roughly by isometric depth (dx + dy)
        if (client != null) {
            List<ConquerClient.WorldEntity> visible = new ArrayList<>();
            for (ConquerClient.WorldEntity ent : client.entities.values()) {
                int dx = ent.x - hx;
                int dy = ent.y - hy;
                if (Math.abs(dx) <= 20 && Math.abs(dy) <= 20) {
                    visible.add(ent);
                }
            }
            visible.sort((a, b) -> Integer.compare((a.x - hx) + (a.y - hy), (b.x - hx) + (b.y - hy)));

            for (ConquerClient.WorldEntity ent : visible) {
                int dx = ent.x - hx;
                int dy = ent.y - hy;
                float sx = cx + (dx - dy) * (TILE_W * 0.5f);
                float sy = cy + (dx + dy) * (TILE_H * 0.5f);

                // Selection highlight ring
                if (ent.uid == client.selectedTargetUid) {
                    markerPaint.setColor(Color.rgb(255, 80, 60));
                    canvas.drawOval(new RectF(sx - 26, sy - 11, sx + 26, sy + 14), markerPaint);
                }

                canvas.drawOval(sx - 18, sy - 6, sx + 18, sy + 10, shadowPaint);

                if (ent.type == ConquerClient.TYPE_NPC || ent.type == ConquerClient.TYPE_SOB_NPC) {
                    entityPaint.setColor(ent.type == ConquerClient.TYPE_NPC
                            ? Color.rgb(255, 200, 48)
                            : Color.rgb(215, 145, 70));
                    canvas.drawCircle(sx, sy - 22, 17f, entityPaint);
                    entityPaint.setColor(Color.rgb(255, 238, 175));
                    canvas.drawCircle(sx, sy - 41, 8.5f, entityPaint);
                } else if (ent.type == ConquerClient.TYPE_PLAYER) {
                    entityPaint.setColor(Color.rgb(65, 175, 255));
                    canvas.drawCircle(sx, sy - 22, 17f, entityPaint);
                    entityPaint.setColor(Color.rgb(255, 224, 185));
                    canvas.drawCircle(sx, sy - 41, 8.5f, entityPaint);
                } else if (ent.type == ConquerClient.TYPE_GUARD) {
                    entityPaint.setColor(Color.rgb(185, 198, 220));
                    canvas.drawCircle(sx, sy - 24, 19f, entityPaint);
                    entityPaint.setColor(Color.rgb(225, 190, 80));
                    canvas.drawCircle(sx, sy - 44, 9.5f, entityPaint);
                } else { // Monster
                    entityPaint.setColor(Color.rgb(228, 62, 62));
                    canvas.drawCircle(sx, sy - 20, 17f, entityPaint);
                    entityPaint.setColor(Color.rgb(160, 35, 35));
                    canvas.drawCircle(sx, sy - 36, 8f, entityPaint);
                }

                // HP Bar for monsters / guards / players / sobnpcs
                if (ent.type != ConquerClient.TYPE_NPC && ent.maxHp > 0) {
                    float pct = Math.max(0f, Math.min(1f, ent.hp / (float) ent.maxHp));
                    float bw = 46f;
                    canvas.drawRect(sx - bw * 0.5f, sy - 56, sx + bw * 0.5f, sy - 50, barBgPaint);
                    barFillPaint.setColor(ent.type == ConquerClient.TYPE_PLAYER
                            ? Color.rgb(75, 210, 255)
                            : Color.rgb(235, 58, 58));
                    canvas.drawRect(sx - bw * 0.5f, sy - 56, sx - bw * 0.5f + bw * pct, sy - 50, barFillPaint);
                }

                textPaint.setTextSize(20f);
                if (ent.type == ConquerClient.TYPE_NPC) {
                    textPaint.setColor(Color.rgb(255, 232, 110));
                } else if (ent.type == ConquerClient.TYPE_GUARD) {
                    textPaint.setColor(Color.rgb(255, 175, 95));
                } else if (ent.type == ConquerClient.TYPE_PLAYER) {
                    textPaint.setColor(Color.rgb(135, 220, 255));
                } else {
                    textPaint.setColor(Color.rgb(255, 145, 145));
                }
                String label = ent.name;
                if (ent.type == ConquerClient.TYPE_MONSTER && ent.level > 0) {
                    label = ent.name + " [" + ent.level + "]";
                }
                canvas.drawText(label, sx, sy - 60, textPaint);
            }
        }

        // Draw Hero at center with smooth jump arc
        float jumpLift = 0f;
        if (jumpAnimStart > 0) {
            long elapsed = now - jumpAnimStart;
            if (elapsed < JUMP_ANIM_MS) {
                float t = elapsed / (float) JUMP_ANIM_MS;
                jumpLift = (float) (Math.sin(t * Math.PI) * 64.0);
                postInvalidateOnAnimation();
            } else {
                jumpAnimStart = 0;
            }
        }

        // Hero shadow
        canvas.drawOval(cx - 22, cy - 8, cx + 22, cy + 12, shadowPaint);

        // Hero attack slash flash
        if (attackAnimStart > 0) {
            long ae = now - attackAnimStart;
            if (ae < 240) {
                float p = ae / 240f;
                markerPaint.setColor(Color.argb((int) (220 * (1 - p)), 255, 165, 45));
                canvas.drawArc(new RectF(cx - 42, cy - 58, cx + 42, cy + 6), -35 + p * 90, 120, false, markerPaint);
                postInvalidateOnAnimation();
            } else {
                attackAnimStart = 0;
            }
        }

        // Hero body (armored avatar silhouette)
        heroPaint.setColor(Color.rgb(245, 185, 45));
        canvas.drawCircle(cx, cy - 26 - jumpLift, 21f, heroPaint);
        heroPaint.setColor(Color.rgb(32, 120, 230));
        canvas.drawCircle(cx, cy - 26 - jumpLift, 16f, heroPaint);
        heroPaint.setColor(Color.rgb(255, 224, 185));
        canvas.drawCircle(cx, cy - 46 - jumpLift, 10f, heroPaint);

        String heroName = (client != null && !client.hero.name.isEmpty()) ? client.hero.name : "Hero";
        textPaint.setTextSize(23f);
        textPaint.setColor(Color.rgb(125, 255, 155));
        canvas.drawText(heroName + " (" + hx + "," + hy + ")", cx, cy - 64 - jumpLift, textPaint);

        // Floating combat text
        synchronized (floatingTexts) {
            Iterator<FloatingText> it = floatingTexts.iterator();
            while (it.hasNext()) {
                FloatingText ft = it.next();
                long age = now - ft.createdAt;
                if (age > 1100) {
                    it.remove();
                    continue;
                }
                float p = age / 1100f;
                float dx = ft.worldX - hx;
                float dy = ft.worldY - hy;
                float sx = cx + (dx - dy) * (TILE_W * 0.5f);
                float sy = cy + (dx + dy) * (TILE_H * 0.5f) - 70 - p * 48f;
                textPaint.setTextSize(28f);
                textPaint.setColor(Color.argb((int) (255 * (1 - p)), Color.red(ft.color), Color.green(ft.color), Color.blue(ft.color)));
                canvas.drawText(ft.text, sx, sy, textPaint);
                postInvalidateOnAnimation();
            }
        }

        // Draw compact Minimap Radar (top-right below top HUD)
        drawRadar(canvas, w, grid, hx, hy);
    }

    private void drawRadar(Canvas canvas, int screenW, DMapLoader.MapGrid grid, int hx, int hy) {
        int size = 136;
        int left = screenW - size - 18;
        int top = 96;
        RectF r = new RectF(left, top, left + size, top + size);
        canvas.drawRoundRect(r, 14, 14, radarBgPaint);
        markerPaint.setColor(Color.argb(160, 212, 168, 67));
        markerPaint.setStrokeWidth(2f);
        canvas.drawRoundRect(r, 14, 14, markerPaint);
        markerPaint.setStrokeWidth(3.5f);

        int halfTiles = 28;
        float step = size / (float) (halfTiles * 2);
        if (grid != null) {
            for (int dy = -halfTiles; dy <= halfTiles; dy += 2) {
                for (int dx = -halfTiles; dx <= halfTiles; dx += 2) {
                    int c = grid.getCell(hx + dx, hy + dy);
                    if (c == DMapLoader.CELL_WALKABLE) {
                        radarDotPaint.setColor(Color.argb(120, 75, 130, 88));
                    } else if (c == DMapLoader.CELL_PORTAL) {
                        radarDotPaint.setColor(Color.rgb(40, 225, 255));
                    } else {
                        radarDotPaint.setColor(Color.argb(150, 25, 32, 46));
                    }
                    float rx = left + (dx + halfTiles) * step;
                    float ry = top + (dy + halfTiles) * step;
                    canvas.drawRect(rx, ry, rx + step * 2.1f, ry + step * 2.1f, radarDotPaint);
                }
            }
        }

        if (client != null) {
            for (ConquerClient.WorldEntity ent : client.entities.values()) {
                int dx = ent.x - hx;
                int dy = ent.y - hy;
                if (Math.abs(dx) > halfTiles || Math.abs(dy) > halfTiles) continue;
                float rx = left + (dx + halfTiles) * step;
                float ry = top + (dy + halfTiles) * step;
                if (ent.type == ConquerClient.TYPE_NPC) radarDotPaint.setColor(Color.YELLOW);
                else if (ent.type == ConquerClient.TYPE_PLAYER) radarDotPaint.setColor(Color.CYAN);
                else if (ent.type == ConquerClient.TYPE_GUARD) radarDotPaint.setColor(Color.WHITE);
                else radarDotPaint.setColor(Color.RED);
                canvas.drawCircle(rx, ry, 3.2f, radarDotPaint);
            }
        }

        // Hero center dot
        radarDotPaint.setColor(Color.GREEN);
        canvas.drawCircle(left + size * 0.5f, top + size * 0.5f, 4.2f, radarDotPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN && client != null) {
            float txScreen = event.getX();
            float tyScreen = event.getY();
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.50f;
            int hx = client.hero.x;
            int hy = client.hero.y;
            int mapId = client.hero.mapId;

            targetMarkerX = txScreen;
            targetMarkerY = tyScreen;
            targetMarkerTime = System.currentTimeMillis();

            // 1. Check if tap hit an entity first
            ConquerClient.WorldEntity hit = null;
            float bestScreenDist = 48f;
            for (ConquerClient.WorldEntity ent : client.entities.values()) {
                int dx = ent.x - hx;
                int dy = ent.y - hy;
                if (Math.abs(dx) > 18 || Math.abs(dy) > 18) continue;
                float sx = cx + (dx - dy) * (TILE_W * 0.5f);
                float sy = cy + (dx + dy) * (TILE_H * 0.5f) - 20f;
                float dist = (float) Math.hypot(txScreen - sx, tyScreen - sy);
                if (dist < bestScreenDist) {
                    bestScreenDist = dist;
                    hit = ent;
                }
            }

            if (hit != null) {
                int tileDist = Math.max(Math.abs(hit.x - hx), Math.abs(hit.y - hy));
                if (hit.type == ConquerClient.TYPE_NPC) {
                    if (tileDist <= 17) {
                        client.sendNpcClick(hit.uid);
                        addFloatingText(hit.x, hit.y, hit.name, Color.YELLOW);
                    } else {
                        // Move closer first
                        jumpOrStepToward(mapId, hx, hy, hit.x, hit.y);
                    }
                    postInvalidate();
                    return true;
                } else {
                    client.selectedTargetUid = hit.uid;
                    if (tileDist <= 5) {
                        triggerAttackVisual();
                        client.sendAttack(hit, 0);
                    } else {
                        jumpOrStepToward(mapId, hx, hy, hit.x, hit.y);
                    }
                    postInvalidate();
                    return true;
                }
            }

            // 2. Ground tap -> Walk or Jump
            float rx = txScreen - cx;
            float ry = tyScreen - cy;
            float dxF = (rx / (TILE_W * 0.5f) + ry / (TILE_H * 0.5f)) * 0.5f;
            float dyF = (ry / (TILE_H * 0.5f) - rx / (TILE_W * 0.5f)) * 0.5f;
            int dx = Math.round(dxF);
            int dy = Math.round(dyF);

            if (jumpMode) {
                dx = Math.max(-15, Math.min(15, dx));
                dy = Math.max(-15, Math.min(15, dy));
                if (dx != 0 || dy != 0) {
                    int[] safe = findNearestWalkable(mapId, hx + dx, hy + dy);
                    if (safe != null) {
                        jumpAnimStart = System.currentTimeMillis();
                        client.sendJump(safe[0], safe[1]);
                        if (mapLoader != null && mapLoader.isPortal(mapId, safe[0], safe[1])) {
                            client.sendUsePortal(safe[0], safe[1]);
                        }
                    } else {
                        addFloatingText(hx, hy, "Bloqueado!", Color.rgb(255, 120, 120));
                    }
                }
            } else {
                if (dx != 0 || dy != 0) {
                    int dir = ConquerClient.angleFromDelta(dx, dy);
                    int chosenDir = pickWalkableDir(mapId, hx, hy, dir);
                    if (chosenDir >= 0) {
                        int[] delta = ConquerClient.dirDelta(chosenDir);
                        int nx = hx + delta[0];
                        int ny = hy + delta[1];
                        client.sendWalk(chosenDir);
                        if (mapLoader != null && mapLoader.isPortal(mapId, nx, ny)) {
                            client.sendUsePortal(nx, ny);
                        }
                    } else {
                        addFloatingText(hx, hy, "Bloqueado!", Color.rgb(255, 120, 120));
                    }
                }
            }
            postInvalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }

    private void jumpOrStepToward(int mapId, int hx, int hy, int tx, int ty) {
        int dx = tx - hx;
        int dy = ty - hy;
        if (jumpMode) {
            int jx = hx + Math.max(-14, Math.min(14, dx));
            int jy = hy + Math.max(-14, Math.min(14, dy));
            int[] safe = findNearestWalkable(mapId, jx, jy);
            if (safe != null) {
                jumpAnimStart = System.currentTimeMillis();
                client.sendJump(safe[0], safe[1]);
            }
        } else {
            int dir = ConquerClient.angleFromDelta(dx, dy);
            int chosen = pickWalkableDir(mapId, hx, hy, dir);
            if (chosen >= 0) client.sendWalk(chosen);
        }
    }

    private int[] findNearestWalkable(int mapId, int x, int y) {
        if (mapLoader == null || mapLoader.isWalkable(mapId, x, y)) {
            return new int[]{x, y};
        }
        for (int r = 1; r <= 2; r++) {
            for (int oy = -r; oy <= r; oy++) {
                for (int ox = -r; ox <= r; ox++) {
                    if (mapLoader.isWalkable(mapId, x + ox, y + oy)) {
                        return new int[]{x + ox, y + oy};
                    }
                }
            }
        }
        return null;
    }

    private int pickWalkableDir(int mapId, int x, int y, int desiredDir) {
        if (mapLoader == null) return desiredDir;
        int[] offsets = {0, 1, -1};
        for (int o : offsets) {
            int d = ((desiredDir + o) % 8 + 8) % 8;
            int[] delta = ConquerClient.dirDelta(d);
            if (mapLoader.isWalkable(mapId, x + delta[0], y + delta[1])) {
                return d;
            }
        }
        return -1;
    }

    private int mapBgColor(int mapId) {
        switch (mapId) {
            case 1000: return Color.rgb(66, 48, 30);  // Desert
            case 1011: return Color.rgb(36, 48, 30);  // Phoenix
            case 1036: return Color.rgb(38, 40, 56);  // Market
            default:   return Color.rgb(24, 34, 30);  // Twin City
        }
    }

    private int walkableTileColor(int mapId, int tx, int ty, boolean alt) {
        if (mapId == 1002 && tx >= 360 && tx <= 490 && ty >= 310 && ty <= 440) {
            // Twin City inner plaza stone pavement
            return alt ? Color.rgb(104, 108, 114) : Color.rgb(92, 96, 102);
        }
        switch (mapId) {
            case 1000: return alt ? Color.rgb(172, 142, 95) : Color.rgb(158, 128, 82);
            case 1036: return alt ? Color.rgb(94, 98, 118)  : Color.rgb(82, 86, 104);
            default:   return alt ? Color.rgb(72, 102, 68)  : Color.rgb(62, 90, 58);
        }
    }

    private int blockedTileColor(int mapId, boolean alt) {
        switch (mapId) {
            case 1000: return alt ? Color.rgb(72, 54, 42) : Color.rgb(64, 48, 36);
            case 1036: return alt ? Color.rgb(42, 46, 62) : Color.rgb(36, 40, 54);
            default:   return alt ? Color.rgb(32, 46, 56) : Color.rgb(26, 38, 48); // Twin City water/walls
        }
    }
}
