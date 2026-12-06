package ecgberht.Clustering;


import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.unit.Building;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/*
Thanks to @Yegers for improving performance
*/
public class MeanShift {

    public long time = 0;
    private double radius;
    private List<UnitPos> points = new ArrayList<>();

    public MeanShift(Collection<UnitInfo> units, double radius) {
        this.radius = Math.pow(radius, 2);
        for (UnitInfo u : units) {
            if (u == null || u.lastPosition == null) continue;
            if (u.unit instanceof Building && !Util.isStaticDefense(u) && !u.visible) continue;
            Position p = u.lastPosition;
            this.points.add(new UnitPos(u, p.getX(), p.getY()));
        }
    }

    public List<Cluster> run(int iterations) {
        try {
            time = System.currentTimeMillis();
            int n = points.size();
            if (n == 0) {
                time = System.currentTimeMillis() - time;
                return new ArrayList<>();
            }
            double bandwidth = Math.sqrt(radius) / 2.0;
            if (bandwidth < 10) bandwidth = 10;
            double invTwoBwSq = -0.5 / (bandwidth * bandwidth);
            double[] curX = new double[n];
            double[] curY = new double[n];
            double[] nextX = new double[n];
            double[] nextY = new double[n];
            for (int i = 0; i < n; i++) {
                curX[i] = points.get(i).x;
                curY[i] = points.get(i).y;
            }
            for (int iter = 0; iter < iterations; iter++) {
                for (int i = 0; i < n; i++) {
                    double ix = curX[i];
                    double iy = curY[i];
                    // Include self (dist = 0 -> weight = 1.0) so singleton/edge points stay well-conditioned
                    double numeratorX = ix;
                    double numeratorY = iy;
                    double denominator = 1.0;
                    for (int j = 0; j < n; j++) {
                        if (j == i) continue;
                        double dx = curX[j] - ix;
                        double dy = curY[j] - iy;
                        double distSq = dx * dx + dy * dy;
                        if (distSq <= radius) {
                            double weight = Math.exp(distSq * invTwoBwSq);
                            numeratorX += weight * curX[j];
                            numeratorY += weight * curY[j];
                            denominator += weight;
                        }
                    }
                    double nx = numeratorX / denominator;
                    double ny = numeratorY / denominator;
                    nextX[i] = (Double.isFinite(nx)) ? nx : ix;
                    nextY[i] = (Double.isFinite(ny)) ? ny : iy;
                }
                System.arraycopy(nextX, 0, curX, 0, n);
                System.arraycopy(nextY, 0, curY, 0, n);
            }
            for (int i = 0; i < n; i++) {
                points.get(i).x = curX[i];
                points.get(i).y = curY[i];
            }
            double mergeRadiusSq = Math.min(400.0 * 400.0, radius);
            List<Cluster> clusters = new ArrayList<>();
            for (UnitPos i : points) {
                int c = 0;
                for (Cluster cluster : clusters) {
                    if (euclideanDistanceSquared(i.x, i.y, cluster.modeX, cluster.modeY) <= mergeRadiusSq) break;
                    c++;
                }
                if (c == clusters.size()) {
                    Cluster cluster = new Cluster();
                    cluster.modeX = i.x;
                    cluster.modeY = i.y;
                    clusters.add(cluster);
                }
                clusters.get(c).units.add(i.unit);
            }
            clusters.forEach(Cluster::updateCentroid);
            time = System.currentTimeMillis() - time;
            clusters.forEach(Cluster::updateCMaxDistFromCenter);
            return clusters;
        } catch (Exception e) {
            System.err.println("MeanShift run exception");
            e.printStackTrace();
            return new ArrayList<>();
        }
    }

    private double euclideanDistanceSquared(double point1X, double point1Y, double point2X, double point2Y) {
        double dx = point1X - point2X;
        double dy = point1Y - point2Y;
        return dx * dx + dy * dy;
    }

    static class UnitPos {

        UnitInfo unit;
        double x;
        double y;

        UnitPos(UnitInfo unit, double x, double y) {
            this.unit = unit;
            this.x = x;
            this.y = y;
        }
    }
}





