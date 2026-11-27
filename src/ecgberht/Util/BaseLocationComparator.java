package ecgberht.Util;

import bwem.Base;
import org.openbw.bwapi4j.Position;

import java.util.Comparator;

import static ecgberht.Ecgberht.getGs;

public class BaseLocationComparator implements Comparator<Base> {
    private Base base;

    public BaseLocationComparator(Base base) {
        this.base = base;
    }

    @Override
    public int compare(Base a, Base b) {
        try {
            if (a.equals(b)) return 0;
            if (base == null) throw new Exception("No Base");
            Position start = this.base.getLocation().toPosition();
            boolean aBlocked = getGs().blockedBLs.contains(a);
            boolean bBlocked = getGs().blockedBLs.contains(b);
            if (aBlocked != bBlocked) return aBlocked ? 1 : -1;
            boolean aIsland = a.getArea().getAccessibleNeighbors().isEmpty();
            boolean bIsland = b.getArea().getAccessibleNeighbors().isEmpty();
            if (aIsland != bIsland) return aIsland ? 1 : -1;
            boolean aIsBase = a.equals(base);
            boolean bIsBase = b.equals(base);
            if (aIsBase != bIsBase) return aIsBase ? -1 : 1;
            double distA = Util.getGroundDistance(a.getLocation().toPosition(), start);
            double distB = Util.getGroundDistance(b.getLocation().toPosition(), start);
            if (distA == Integer.MAX_VALUE && distB != Integer.MAX_VALUE) return 1;
            if (distB == Integer.MAX_VALUE && distA != Integer.MAX_VALUE) return -1;
            if (!getGs().getStrat().name.equals("FullBio") && !getGs().getStrat().name.equals("FullBioFE") &&
                    !getGs().getStrat().name.equals("BioGreedyFE")) {
                if ((a.getGeysers().isEmpty() && !a.getMinerals().isEmpty()) &&
                        (!b.getGeysers().isEmpty() && !b.getMinerals().isEmpty())) {
                    return 1;
                }
                if ((!a.getGeysers().isEmpty() && !a.getMinerals().isEmpty()) &&
                        (b.getGeysers().isEmpty() && !b.getMinerals().isEmpty())) {
                    return -1;
                }
            }
            if (Double.compare(distA, distB) < 0 && distA != Integer.MAX_VALUE) return -1;
            else if (Double.compare(distA, distB) > 0 && distB != Integer.MAX_VALUE) return 1;
            int cmpX = Integer.compare(a.getLocation().getX(), b.getLocation().getX());
            if (cmpX != 0) return cmpX;
            return Integer.compare(a.getLocation().getY(), b.getLocation().getY());
        } catch (Exception e) {
            System.err.println("Sorter");
            e.printStackTrace();
        }
        return 0;
    }
}





