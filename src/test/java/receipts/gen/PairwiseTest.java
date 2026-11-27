package receipts.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PairwiseTest {

    @Test
    void coversEveryPairOfValues() {
        int[] sizes = {9, 4, 4, 7, 4, 3, 8, 2, 2, 4, 2, 2};
        List<int[]> rows = Pairwise.generate(sizes, 42);
        for (int i = 0; i < sizes.length; i++) {
            for (int j = i + 1; j < sizes.length; j++) {
                for (int a = 0; a < sizes[i]; a++) {
                    for (int b = 0; b < sizes[j]; b++) {
                        final int fi = i, fj = j, fa = a, fb = b;
                        assertTrue(rows.stream().anyMatch(r -> r[fi] == fa && r[fj] == fb),
                                "pair " + i + "=" + a + ", " + j + "=" + b);
                    }
                }
            }
        }
        // far fewer than the full product (~1.3 million)
        assertTrue(rows.size() < 120, "rows: " + rows.size());
    }

    @Test
    void isDeterministicForASeed() {
        int[] sizes = {3, 4, 2, 5};
        List<int[]> a = Pairwise.generate(sizes, 7);
        List<int[]> b = Pairwise.generate(sizes, 7);
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(java.util.Arrays.toString(a.get(i)), java.util.Arrays.toString(b.get(i)));
        }
    }
}
