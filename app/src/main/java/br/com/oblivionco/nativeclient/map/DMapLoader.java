package br.com.oblivionco.nativeclient.map;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Loads compressed Conquer .map / .DMap collision grids from res/raw/map_<id>.gz.
 * Binary format (after gunzip):
 *   uint32 width, uint32 height, followed by byte[width * height] (y-major):
 *     0 = blocked / wall / water / obstacle
 *     1 = walkable floor
 *     2 = portal tile
 */
public class DMapLoader {
    public static final int CELL_UNKNOWN = -1;
    public static final int CELL_BLOCKED = 0;
    public static final int CELL_WALKABLE = 1;
    public static final int CELL_PORTAL = 2;

    public static class MapGrid {
        public final int mapId;
        public final int width;
        public final int height;
        public final byte[] cells;

        public MapGrid(int mapId, int width, int height, byte[] cells) {
            this.mapId = mapId;
            this.width = width;
            this.height = height;
            this.cells = cells;
        }

        public int getCell(int x, int y) {
            if (x < 0 || y < 0 || x >= width || y >= height) return CELL_BLOCKED;
            return cells[y * width + x] & 0xFF;
        }

        public boolean isWalkable(int x, int y) {
            int c = getCell(x, y);
            return c == CELL_WALKABLE || c == CELL_PORTAL;
        }
    }

    private final Context appContext;
    private final Map<Integer, MapGrid> cache = new HashMap<>();
    private volatile MapGrid activeMap;

    public DMapLoader(Context ctx) {
        this.appContext = ctx.getApplicationContext();
    }

    public synchronized MapGrid loadMap(int mapId) {
        if (activeMap != null && activeMap.mapId == mapId) {
            return activeMap;
        }
        MapGrid cached = cache.get(mapId);
        if (cached != null) {
            activeMap = cached;
            return cached;
        }
        int resId = appContext.getResources().getIdentifier("map_" + mapId, "raw", appContext.getPackageName());
        if (resId == 0) {
            activeMap = null;
            return null;
        }
        try (InputStream rawIn = appContext.getResources().openRawResource(resId);
             GZIPInputStream gz = new GZIPInputStream(rawIn);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int r;
            while ((r = gz.read(buf)) > 0) {
                out.write(buf, 0, r);
            }
            byte[] data = out.toByteArray();
            if (data.length < 8) return null;
            int w = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8) | ((data[2] & 0xFF) << 16) | ((data[3] & 0xFF) << 24);
            int h = (data[4] & 0xFF) | ((data[5] & 0xFF) << 8) | ((data[6] & 0xFF) << 16) | ((data[7] & 0xFF) << 24);
            if (w <= 0 || h <= 0 || data.length < 8 + w * h) return null;
            byte[] cells = new byte[w * h];
            System.arraycopy(data, 8, cells, 0, w * h);
            MapGrid grid = new MapGrid(mapId, w, h, cells);
            // Keep max 2 maps in memory to stay ultra lightweight
            if (cache.size() >= 2) cache.clear();
            cache.put(mapId, grid);
            activeMap = grid;
            return grid;
        } catch (Exception e) {
            return null;
        }
    }

    public int getCell(int mapId, int x, int y) {
        MapGrid g = activeMap;
        if (g == null || g.mapId != mapId) {
            g = loadMap(mapId);
        }
        if (g == null) return CELL_UNKNOWN;
        return g.getCell(x, y);
    }

    public boolean isWalkable(int mapId, int x, int y) {
        int c = getCell(mapId, x, y);
        return c != CELL_BLOCKED; // Allow unknown maps cleanly
    }

    public boolean isPortal(int mapId, int x, int y) {
        return getCell(mapId, x, y) == CELL_PORTAL;
    }
}
