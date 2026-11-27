package receipts.gen;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Greedy all-pairs selection: every value of every variable appears together with every
 * value of every other variable in at least one row, using far fewer rows than the full
 * product. Deterministic for a given seed.
 */
public final class Pairwise {

    private static final int CANDIDATES_PER_ROW = 60;

    private Pairwise() {
    }

    /** @param sizes number of values per variable; returns rows of value indexes */
    public static List<int[]> generate(int[] sizes, long seed) {
        int n = sizes.length;
        boolean[][][][] covered = new boolean[n][n][][];
        int uncovered = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                covered[i][j] = new boolean[sizes[i]][sizes[j]];
                uncovered += sizes[i] * sizes[j];
            }
        }
        Random rnd = new Random(seed);
        List<int[]> rows = new ArrayList<>();
        while (uncovered > 0) {
            int[] best = null;
            int bestGain = -1;
            for (int c = 0; c < CANDIDATES_PER_ROW; c++) {
                int[] row = candidate(sizes, covered, rnd);
                int gain = gain(row, covered);
                if (gain > bestGain) {
                    bestGain = gain;
                    best = row;
                }
            }
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    if (!covered[i][j][best[i]][best[j]]) {
                        covered[i][j][best[i]][best[j]] = true;
                        uncovered--;
                    }
                }
            }
            rows.add(best);
        }
        return rows;
    }

    /** Seeds the row with one uncovered pair, then fills the other variables greedily in random order. */
    private static int[] candidate(int[] sizes, boolean[][][][] covered, Random rnd) {
        int n = sizes.length;
        int[] row = new int[n];
        java.util.Arrays.fill(row, -1);
        // pick a random uncovered pair to anchor the row
        outer:
        for (int tries = 0; tries < 200; tries++) {
            int i = rnd.nextInt(n);
            int j = rnd.nextInt(n);
            if (i == j) {
                continue;
            }
            int a = Math.min(i, j);
            int b = Math.max(i, j);
            int va = rnd.nextInt(sizes[a]);
            int vb = rnd.nextInt(sizes[b]);
            if (!covered[a][b][va][vb]) {
                row[a] = va;
                row[b] = vb;
                break outer;
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            if (row[k] < 0) {
                order.add(k);
            }
        }
        java.util.Collections.shuffle(order, rnd);
        for (int k : order) {
            int bestV = rnd.nextInt(sizes[k]);
            int bestG = -1;
            int start = rnd.nextInt(sizes[k]);
            for (int d = 0; d < sizes[k]; d++) {
                int v = (start + d) % sizes[k];
                int g = 0;
                for (int o = 0; o < n; o++) {
                    if (o == k || row[o] < 0) {
                        continue;
                    }
                    int a = Math.min(o, k);
                    int b = Math.max(o, k);
                    int va = a == k ? v : row[a];
                    int vb = b == k ? v : row[b];
                    if (!covered[a][b][va][vb]) {
                        g++;
                    }
                }
                if (g > bestG) {
                    bestG = g;
                    bestV = v;
                }
            }
            row[k] = bestV;
        }
        return row;
    }

    private static int gain(int[] row, boolean[][][][] covered) {
        int g = 0;
        for (int i = 0; i < row.length; i++) {
            for (int j = i + 1; j < row.length; j++) {
                if (!covered[i][j][row[i]][row[j]]) {
                    g++;
                }
            }
        }
        return g;
    }
}
