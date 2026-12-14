package ecgberht;

import org.bk.ass.path.Jps;
import org.bk.ass.path.PPMap;
import org.bk.ass.path.Position;
import org.bk.ass.path.Result;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.WalkPosition;

import static ecgberht.Ecgberht.getGs;

public class Cartographer {
    private int mapTileHeight;
    private int mapTileWidth;
    public TilePosition mapCenter;
    private boolean[][] walkableGrid;
    private boolean[][] tileWalkableGrid;
    private Jps mapJPS;
    private Jps mapJPSTile;

    public Cartographer(int width, int height) {
        mapTileWidth = Math.max(1, width);
        mapTileHeight = Math.max(1, height);
        walkableGrid = new boolean[mapTileWidth * 4][mapTileHeight * 4];
        tileWalkableGrid = new boolean[mapTileWidth][mapTileHeight];
        mapCenter = new TilePosition(mapTileWidth / 2, mapTileHeight / 2);
        initWalkableGrids();
    }

    public Result getWalkablePath(WalkPosition start, WalkPosition end) {
        return mapJPS.findPath(new Position(start.getX(), start.getY()), new Position(end.getX(), end.getY()));
    }

    public Result getWalkablePath(TilePosition start, TilePosition end) {
        return mapJPSTile.findPath(new Position(start.getX(), start.getY()), new Position(end.getX(), end.getY()));
    }

    private void initWalkableGrids() {
        for (int ii = 0; ii < mapTileWidth * 4; ii++) {
            for (int jj = 0; jj < mapTileHeight * 4; jj++) {
                walkableGrid[ii][jj] = getGs().getGame().getBWMap().isWalkable(ii, jj);
            }
        }
        for (int ii = 0; ii < mapTileWidth; ii++) {
            for (int jj = 0; jj < mapTileHeight; jj++) {
                tileWalkableGrid[ii][jj] = getGs().getGame().getBWMap().isWalkable(ii * 4, jj * 4);
            }
        }
        if (getGs().bwem != null && getGs().bwem.getMap() != null
                && getGs().bwem.getMap().getNeutralData() != null) {
            for (bwem.StaticBuilding sb : getGs().bwem.getMap().getNeutralData().getStaticBuildings()) {
                if (sb == null || sb.getTopLeft() == null || sb.getSize() == null) continue;
                markTileFootprintUnwalkable(sb.getTopLeft().getX(), sb.getTopLeft().getY(),
                        sb.getSize().getX(), sb.getSize().getY());
            }
            for (bwem.Mineral m : getGs().bwem.getMap().getNeutralData().getMinerals()) {
                if (m == null || !m.isBlocking() || m.getTopLeft() == null || m.getSize() == null) continue;
                markTileFootprintUnwalkable(m.getTopLeft().getX(), m.getTopLeft().getY(),
                        m.getSize().getX(), m.getSize().getY());
            }
        }
        mapJPS = new Jps(PPMap.fromBooleanArray(walkableGrid));
        mapJPSTile = new Jps(PPMap.fromBooleanArray(tileWalkableGrid));
    }

    private void markTileFootprintUnwalkable(int topLeftTx, int topLeftTy, int tileW, int tileH) {
        int w = Math.max(1, tileW);
        int h = Math.max(1, tileH);
        for (int tx = topLeftTx; tx < topLeftTx + w; tx++) {
            for (int ty = topLeftTy; ty < topLeftTy + h; ty++) {
                if (tx < 0 || ty < 0 || tx >= mapTileWidth || ty >= mapTileHeight) continue;
                tileWalkableGrid[tx][ty] = false;
                for (int wx = tx * 4; wx < (tx + 1) * 4; wx++) {
                    for (int wy = ty * 4; wy < (ty + 1) * 4; wy++) {
                        walkableGrid[wx][wy] = false;
                    }
                }
            }
        }
    }

    enum Resolution {
        TilePosition, WalkPosition
    }
}





