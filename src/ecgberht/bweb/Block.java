package ecgberht.bweb;

import bwem.Area;
import ecgberht.Ecgberht;
import org.openbw.bwapi4j.BWMap;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;

import java.util.*;

public class Block {
    public enum Piece {
        Small, Medium, Large, Wide, Addon, Row, Space
    }

    public enum BlockType {
        None, Start, Production, Proxy, Defensive, Supply, Tech
    }

    private int w = 0, h = 0;
    private TilePosition tile;
    private Position center;
    private Set<TilePosition> smallTiles = new LinkedHashSet<>();
    private Set<TilePosition> mediumTiles = new LinkedHashSet<>();
    private Set<TilePosition> largeTiles = new LinkedHashSet<>();
    private Set<TilePosition> wideTiles = new LinkedHashSet<>();
    private BlockType type = BlockType.None;

    public Block() {}

    public Block(TilePosition tile, Map<TilePosition, Piece> pieces, int w, int h, BlockType type) {
        this.tile = tile;
        this.type = type;
        this.w = w;
        this.h = h;
        this.center = new Position(tile.getX() * 32 + (w * 16), tile.getY() * 32 + (h * 16));

        for (Map.Entry<TilePosition, Piece> entry : pieces.entrySet()) {
            Piece piece = entry.getValue();
            TilePosition placement = entry.getKey();
            if (piece == Piece.Small || piece == Piece.Addon) {
                smallTiles.add(placement);
            } else if (piece == Piece.Medium) {
                mediumTiles.add(placement);
            } else if (piece == Piece.Large) {
                largeTiles.add(placement);
            } else if (piece == Piece.Wide) {
                wideTiles.add(placement);
            }
        }
    }

    public TilePosition getTilePosition() { return tile; }
    public Position getCenter() { return center; }
    public Set<TilePosition> getSmallTiles() { return smallTiles; }
    public Set<TilePosition> getMediumTiles() { return mediumTiles; }
    public Set<TilePosition> getLargeTiles() { return largeTiles; }
    public Set<TilePosition> getWideTiles() { return wideTiles; }

    public Set<TilePosition> getPlacements(UnitType type) {
        if (type.tileWidth() == 4) {
            if (type.tileHeight() == 2) return wideTiles;
            return largeTiles;
        }
        if (type.tileWidth() == 3) return mediumTiles;
        return smallTiles;
    }

    public boolean isProxy() { return type == BlockType.Proxy; }
    public boolean isDefensive() { return type == BlockType.Defensive; }
    public int width() { return w; }
    public int height() { return h; }

    public void insertSmall(TilePosition here) { smallTiles.add(here); }
    public void insertMedium(TilePosition here) { mediumTiles.add(here); }
    public void insertLarge(TilePosition here) { largeTiles.add(here); }
    public void insertWide(TilePosition here) { wideTiles.add(here); }

    public static class Blocks {
        private static List<Block> allBlocks = new ArrayList<>();
        private static BlockType[][] blockGrid = new BlockType[256][256];

        public static List<Block> getBlocks() { return allBlocks; }

        public static Block getClosestBlock(TilePosition here) {
            Block best = null;
            double distBest = Double.MAX_VALUE;
            for (Block b : allBlocks) {
                TilePosition tile = new TilePosition(b.getTilePosition().getX() + b.width() / 2, b.getTilePosition().getY() + b.height() / 2);
                double dist = here.getDistance(tile);
                if (dist < distBest) {
                    distBest = dist;
                    best = b;
                }
            }
            return best;
        }

        public static void findBlocks() {
            allBlocks.clear();
            for (int x = 0; x < 256; x++) {
                Arrays.fill(blockGrid[x], BlockType.None);
            }
            initialize();
        }

        private static void initialize() {
            for (Station station : Station.Stations.getStations()) {
                TilePosition loc = station.getBase().getLocation();
                addToBlockGrid(loc, new TilePosition(loc.getX() + 4, loc.getY() + 3), BlockType.Start);
                for (TilePosition def : station.getDefenses()) {
                    addToBlockGrid(def, new TilePosition(def.getX() + 2, def.getY() + 2), BlockType.Defensive);
                }
            }

            Station main = Station.Stations.getStartingMain();
            if (main == null || main.getBase().getArea() == null) return;

            Area mainArea = main.getBase().getArea();
            TilePosition start = main.getBase().getLocation();
            BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();

            // Collect all buildable anchor tiles inside our main base Area, sorted away from choke and near CC
            List<TilePosition> candidates = new ArrayList<>();
            int minX = Math.max(1, start.getX() - 24);
            int maxX = Math.min(bwMap.mapWidth() - 4, start.getX() + 24);
            int minY = Math.max(1, start.getY() - 24);
            int maxY = Math.min(bwMap.mapHeight() - 3, start.getY() + 24);

            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    TilePosition t = new TilePosition(x, y);
                    Area a = BWEB.mapBWEM.getMap().getArea(t);
                    if (a == null || !a.equals(mainArea)) continue;
                    if (!bwMap.isBuildable(t, false)) continue;
                    candidates.add(t);
                }
            }

            Position mainCenter = main.getBase().getCenter();
            Position chokePos = main.getChoke() != null ? main.getChoke().getCenter().toPosition() : null;
            candidates.sort(Comparator.comparingDouble(t -> {
                Position p = t.toPosition();
                double dCC = p.getDistance(mainCenter);
                double chokePenalty = (chokePos != null && p.getDistance(chokePos) < 220) ? 400.0 : 0.0;
                return dCC + chokePenalty;
            }));

            // Pass 1: Place 6x5 Terran Production Blocks (Large 4x3 + 2x2 Addon space + two Medium 3x2)
            for (TilePosition t : candidates) {
                if (allBlocks.size() >= 6) break;
                if (canPlaceBlock(t, 6, 5, mainArea)) {
                    Block b = new Block();
                    b.tile = t;
                    b.w = 6;
                    b.h = 5;
                    b.type = BlockType.Production;
                    b.center = new Position(t.getX() * 32 + 96, t.getY() * 32 + 80);
                    b.insertLarge(t);
                    b.insertMedium(new TilePosition(t.getX(), t.getY() + 3));
                    b.insertMedium(new TilePosition(t.getX() + 3, t.getY() + 3));
                    commitBlock(b);
                }
            }

            // Pass 2: Place 6x3 Terran Production Rows (Large 4x3 + 2x2 Addon space)
            for (TilePosition t : candidates) {
                if (allBlocks.size() >= 10) break;
                if (canPlaceBlock(t, 6, 3, mainArea)) {
                    Block b = new Block();
                    b.tile = t;
                    b.w = 6;
                    b.h = 3;
                    b.type = BlockType.Production;
                    b.center = new Position(t.getX() * 32 + 96, t.getY() * 32 + 48);
                    b.insertLarge(t);
                    commitBlock(b);
                }
            }

            // Pass 3: Place 6x2 Supply/Tech Blocks (two Medium 3x2)
            for (TilePosition t : candidates) {
                if (allBlocks.size() >= 14) break;
                if (canPlaceBlock(t, 6, 2, mainArea)) {
                    Block b = new Block();
                    b.tile = t;
                    b.w = 6;
                    b.h = 2;
                    b.type = BlockType.Supply;
                    b.center = new Position(t.getX() * 32 + 96, t.getY() * 32 + 32);
                    b.insertMedium(t);
                    b.insertMedium(new TilePosition(t.getX() + 3, t.getY()));
                    commitBlock(b);
                }
            }
        }

        private static boolean canPlaceBlock(TilePosition origin, int width, int height, Area requiredArea) {
            BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();
            // Ensure 1-tile walkable margin around block so units never get trapped
            if (origin.getX() < 1 || origin.getY() < 1
                    || origin.getX() + width >= bwMap.mapWidth() - 1
                    || origin.getY() + height >= bwMap.mapHeight() - 1) {
                return false;
            }

            for (int x = origin.getX(); x < origin.getX() + width; x++) {
                for (int y = origin.getY(); y < origin.getY() + height; y++) {
                    TilePosition tile = new TilePosition(x, y);
                    if (!bwMap.isValidPosition(tile) || !bwMap.isBuildable(tile, false)) return false;
                    if (BWEB.isUsed(tile, 1, 1) != null || BWEB.isReserved(tile, 1, 1)) return false;
                    if (blockGrid[x][y] != BlockType.None) return false;
                    Area a = BWEB.mapBWEM.getMap().getArea(tile);
                    if (a == null || !a.equals(requiredArea)) return false;
                }
            }

            // Verify border tiles are walkable (walkway clearance)
            for (int x = origin.getX() - 1; x <= origin.getX() + width; x++) {
                if (!BWEB.isWalkableTerrain(new TilePosition(x, origin.getY() - 1))
                        || !BWEB.isWalkableTerrain(new TilePosition(x, origin.getY() + height))) {
                    return false;
                }
            }
            for (int y = origin.getY(); y < origin.getY() + height; y++) {
                if (!BWEB.isWalkableTerrain(new TilePosition(origin.getX() - 1, y))
                        || !BWEB.isWalkableTerrain(new TilePosition(origin.getX() + width, y))) {
                    return false;
                }
            }
            return true;
        }

        private static void commitBlock(Block b) {
            allBlocks.add(b);
            TilePosition t = b.tile;
            addToBlockGrid(t, new TilePosition(t.getX() + b.w, t.getY() + b.h), b.type);
            // Reserve block + 1-tile walkway perimeter so subsequent blocks leave walkable corridors
            BWEB.addReserve(new TilePosition(t.getX() - 1, t.getY() - 1), b.w + 2, b.h + 2);
        }

        private static void addToBlockGrid(TilePosition start, TilePosition end, BlockType type) {
            for (int x = start.getX(); x < end.getX(); x++) {
                for (int y = start.getY(); y < end.getY(); y++) {
                    if (x >= 0 && x < 256 && y >= 0 && y < 256) {
                        blockGrid[x][y] = type;
                    }
                }
            }
        }
    }
}
