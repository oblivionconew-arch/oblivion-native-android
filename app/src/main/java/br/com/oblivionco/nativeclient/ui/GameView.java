package br.com.oblivionco.nativeclient.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import br.com.oblivionco.nativeclient.net.ConquerClient;

/**
 * Native 60 FPS Isometric 2D Canvas renderer for Oblivion-CO 7032.
 * Supports direct touch-to-walk and toggleable Jump mode (Ctrl+Click equivalent).
 */
public class GameView extends View {
    private static final float TILE_W = 64f;
    private static final float TILE_H = 32f;

    private ConquerClient client;
    private boolean jumpMode = false;

    // Smooth jump arc animation
    private long jumpAnimStart = 0;
    private static final long JUMP_ANIM_MS = 380;
    private float targetMarkerX = -1, targetMarkerY = -1;
    private long targetMarkerTime = 0;

    private final Paint groundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint heroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint entityPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path diamond = new Path();

    public GameView(Context ctx) {
        super(ctx);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1.2f);
        gridPaint.setColor(Color.argb(55, 255, 255, 255));

        shadowPaint.setColor(Color.argb(110, 0, 0, 0));

        heroPaint.setStyle(Paint.Style.FILL);
        entityPaint.setStyle(Paint.Style.FILL);

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(26f);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setShadowLayer(4f, 1f, 2f, Color.BLACK);

        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeWidth(3f);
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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        int mapId = (client != null) ? client.hero.mapId : 1002;
        int hx = (client != null) ? client.hero.x : 438;
        int hy = (client != null) ? client.hero.y : 377;

        // Map themed background
        canvas.drawColor(mapBgColor(mapId));

        float cx = w * 0.5f;
        float cy = h * 0.52f;

        // Draw isometric tiles around hero (-16..16)
        int radius = 15;
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                float sx = cx + (dx - dy) * (TILE_W * 0.5f);
                float sy = cy + (dx + dy) * (TILE_H * 0.5f);
                if (sx < -TILE_W || sx > w + TILE_W || sy < -TILE_H || sy > h + TILE_H) continue;

                int tx = hx + dx;
                int ty = hy + dy;
                boolean alt = ((tx + ty) & 1) == 0;
                groundPaint.setColor(tileColor(mapId, alt));

                diamond.reset();
                diamond.moveTo(sx, sy - TILE_H * 0.5f);
                diamond.lineTo(sx + TILE_W * 0.5f, sy);
                diamond.lineTo(sx, sy + TILE_H * 0.5f);
                diamond.lineTo(sx - TILE_W * 0.5f, sy);
                diamond.close();

                canvas.drawPath(diamond, groundPaint);
                canvas.drawPath(diamond, gridPaint);
            }
        }

        // Draw touch target ring
        long now = System.currentTimeMillis();
        if (targetMarkerX >= 0 && now - targetMarkerTime < 700) {
            float p = (now - targetMarkerTime) / 700f;
            markerPaint.setColor(jumpMode ? Color.argb((int) (255 * (1 - p)), 255, 215, 0)
                    : Color.argb((int) (255 * (1 - p)), 80, 220, 255));
            canvas.drawCircle(targetMarkerX, targetMarkerY, 16f + p * 28f, markerPaint);
            postInvalidateOnAnimation();
        }

        // Draw nearby entities (NPCs, players, monsters)
        if (client != null) {
            for (ConquerClient.WorldEntity ent : client.entities.values()) {
                int dx = ent.x - hx;
                int dy = ent.y - hy;
                if (Math.abs(dx) > 18 || Math.abs(dy) > 18) continue;
                float sx = cx + (dx - dy) * (TILE_W * 0.5f);
                float sy = cy + (dx + dy) * (TILE_H * 0.5f);

                canvas.drawOval(sx - 18, sy - 6, sx + 18, sy + 10, shadowPaint);
                if (ent.type == 1) {
                    entityPaint.setColor(Color.rgb(255, 198, 45)); // NPC gold
                } else if (ent.type == 0) {
                    entityPaint.setColor(Color.rgb(70, 175, 255)); // Player blue
                } else {
                    entityPaint.setColor(Color.rgb(235, 75, 75));  // Monster red
                }
                canvas.drawCircle(sx, sy - 22, 16f, entityPaint);
                textPaint.setTextSize(22f);
                textPaint.setColor(ent.type == 1 ? Color.YELLOW : Color.WHITE);
                canvas.drawText(ent.name, sx, sy - 44, textPaint);
            }
        }

        // Draw Hero at center with smooth jump arc
        float jumpLift = 0f;
        if (jumpAnimStart > 0) {
            long elapsed = now - jumpAnimStart;
            if (elapsed < JUMP_ANIM_MS) {
                float t = elapsed / (float) JUMP_ANIM_MS;
                jumpLift = (float) (Math.sin(t * Math.PI) * 62.0);
                postInvalidateOnAnimation();
            } else {
                jumpAnimStart = 0;
            }
        }

        // Hero shadow
        canvas.drawOval(cx - 22, cy - 8, cx + 22, cy + 12, shadowPaint);
        // Hero body (armored avatar silhouette)
        heroPaint.setColor(Color.rgb(245, 180, 40)); // Gold trim
        canvas.drawCircle(cx, cy - 26 - jumpLift, 21f, heroPaint);
        heroPaint.setColor(Color.rgb(32, 120, 230)); // Blue cloak
        canvas.drawCircle(cx, cy - 26 - jumpLift, 16f, heroPaint);
        heroPaint.setColor(Color.rgb(255, 224, 185)); // Head
        canvas.drawCircle(cx, cy - 46 - jumpLift, 10f, heroPaint);

        // Hero name + coords
        String heroName = (client != null && !client.hero.name.isEmpty()) ? client.hero.name : "Hero";
        textPaint.setTextSize(26f);
        textPaint.setColor(Color.rgb(120, 255, 150));
        canvas.drawText(heroName + " (" + hx + ", " + hy + ")", cx, cy - 64 - jumpLift, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN && client != null) {
            float txScreen = event.getX();
            float tyScreen = event.getY();
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.52f;

            float rx = txScreen - cx;
            float ry = tyScreen - cy;

            // Inverse isometric projection -> (dx, dy) in map tiles
            float dxF = (rx / (TILE_W * 0.5f) + ry / (TILE_H * 0.5f)) * 0.5f;
            float dyF = (ry / (TILE_H * 0.5f) - rx / (TILE_W * 0.5f)) * 0.5f;
            int dx = Math.round(dxF);
            int dy = Math.round(dyF);

            targetMarkerX = txScreen;
            targetMarkerY = tyScreen;
            targetMarkerTime = System.currentTimeMillis();

            if (jumpMode) {
                // Clamp jump distance to 16 tiles (Conquer server limit)
                dx = Math.max(-16, Math.min(16, dx));
                dy = Math.max(-16, Math.min(16, dy));
                if (dx != 0 || dy != 0) {
                    jumpAnimStart = System.currentTimeMillis();
                    client.sendJump(client.hero.x + dx, client.hero.y + dy);
                }
            } else {
                if (dx != 0 || dy != 0) {
                    int dir = ConquerClient.angleFromDelta(dx, dy);
                    client.sendWalk(dir);
                }
            }
            postInvalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }

    private int mapBgColor(int mapId) {
        switch (mapId) {
            case 1000: return Color.rgb(74, 56, 36);  // Desert
            case 1011: return Color.rgb(42, 54, 34);  // Phoenix
            case 1036: return Color.rgb(46, 48, 62);  // Market
            default:   return Color.rgb(34, 48, 38);  // Twin City
        }
    }

    private int tileColor(int mapId, boolean alt) {
        switch (mapId) {
            case 1000: return alt ? Color.rgb(168, 138, 92) : Color.rgb(154, 124, 80);
            case 1036: return alt ? Color.rgb(92, 96, 112)  : Color.rgb(80, 84, 98);
            default:   return alt ? Color.rgb(68, 96, 66)   : Color.rgb(58, 84, 58);
        }
    }
}
