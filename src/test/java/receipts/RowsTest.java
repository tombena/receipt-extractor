package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.bmc.aidocument.model.BoundingPolygon;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.NormalizedVertex;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import receipts.ItemFinder.Row;

/** Rows built from OCI line positions, for a page photographed at each of the four rotations. */
class RowsTest {

    /** Label column at x 0.1-0.5, price column at 0.7-0.9, rows 0.05 apart, on an upright page. */
    private static final String[][] PAGE = {
        {"Pork Belly Bowl", "18.75"},
        {"Lemonade", "3.40"},
        {"Coupon", "(1.00)"},
        {"Subtotal", "21.15"},
    };

    @ParameterizedTest
    @ValueSource(ints = {0, 90, 180, 270})
    void pairsEachLabelWithThePriceBesideIt(int degrees) {
        List<Line> lines = new ArrayList<>();
        for (int r = 0; r < PAGE.length; r++) {
            double top = 0.2 + r * 0.05;
            lines.add(line(PAGE[r][0], 0.1, top, 0.5, top + 0.03, degrees));
            lines.add(line(PAGE[r][1], 0.7, top, 0.9, top + 0.03, degrees));
        }
        if (degrees != 0) {
            Collections.reverse(lines); // OCI lists a rotated page in another order
        }
        List<Row> rows = Rows.fromGeometry(lines).orElseThrow();
        assertEquals(4, rows.size(), rows.toString());
        assertEquals(new Row("Pork Belly Bowl", new BigDecimal("18.75"), 0), rows.get(0));
        assertEquals(new Row("Lemonade", new BigDecimal("3.40"), 1), rows.get(1));
        assertEquals(new Row("Coupon", new BigDecimal("-1.00"), 2), rows.get(2));
        assertEquals(new Row("Subtotal", new BigDecimal("21.15"), 3), rows.get(3));
    }

    @org.junit.jupiter.api.Test
    void linesWithoutPositionsFallBackToText() {
        assertTrue(Rows.fromGeometry(List.of(Line.builder().text("Tea 3.40").build())).isEmpty());
        List<Row> rows = Rows.fromText(List.of("Tea", "3.40", "Subtotal: 3.40"));
        assertEquals(List.of(new Row("Tea", new BigDecimal("3.40"), 0), new Row("Subtotal", new BigDecimal("3.40"), 1)), rows);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 90, 180, 270})
    void priceColumnHalfARowAboveItsLabelsIsStillPaired(int degrees) {
        // A tilted photo: each price sits 0.02 above its label, more than half a line height.
        List<Line> lines = new ArrayList<>();
        lines.add(line("Ordered:", 0.1, 0.15, 0.3, 0.18, degrees));
        for (int r = 0; r < PAGE.length; r++) {
            double top = 0.2 + r * 0.05;
            lines.add(line(PAGE[r][0], 0.1, top, 0.5, top + 0.03, degrees));
            lines.add(line(PAGE[r][1], 0.7, top - 0.02, 0.9, top + 0.01, degrees));
        }
        List<Row> rows = Rows.fromGeometry(lines).orElseThrow();
        assertEquals(5, rows.size(), rows.toString());
        assertEquals(new Row("Ordered", null, 0), rows.get(0));
        assertEquals(new Row("Pork Belly Bowl", new BigDecimal("18.75"), 1), rows.get(1));
        assertEquals(new Row("Subtotal", new BigDecimal("21.15"), 4), rows.get(4));
    }

    @org.junit.jupiter.api.Test
    void amountReadUpsideDownIsTurnedBack() {
        assertEquals("$4.65", Rows.unflip("S9'h$"));
        assertEquals("$3.70", Rows.unflip("0L'E$"));
        assertEquals("ollǝH", Rows.unflip("ollǝH"), "text that is not an amount is kept");
        // A price whose box runs right to left, as OCI gives a word it read upside down.
        Line flipped = Line.builder().text("S9'h$").boundingPolygon(BoundingPolygon.builder().normalizedVertices(List.of(
                NormalizedVertex.builder().x(0.9).y(0.23).build(), NormalizedVertex.builder().x(0.7).y(0.23).build(),
                NormalizedVertex.builder().x(0.7).y(0.2).build(), NormalizedVertex.builder().x(0.9).y(0.2).build())).build())
                .build();
        List<Row> rows = Rows.fromGeometry(List.of(line("Lemonade", 0.1, 0.2, 0.5, 0.23, 0), flipped,
                line("Iced Tea", 0.1, 0.25, 0.5, 0.28, 0), line("2.10", 0.7, 0.25, 0.9, 0.28, 0))).orElseThrow();
        assertEquals(new Row("Lemonade", new BigDecimal("4.65"), 0), rows.get(0));
    }

    @org.junit.jupiter.api.Test
    void textSplitIntoTwoOverlappingLinesIsJoined() {
        List<Line> lines = List.of(line("Check #12", 0.1, 0.3, 0.3, 0.32, 0),
                line("4/2", 0.60, 0.3, 0.67, 0.32, 0), line("2/27", 0.65, 0.3, 0.73, 0.32, 0),
                line("9:15 AM", 0.75, 0.3, 0.9, 0.32, 0));
        assertEquals(List.of("4/2/27"), Rows.overlapJoins(lines));
        assertEquals(List.of(), Rows.overlapJoins(List.of(line("4/2", 0.60, 0.3, 0.67, 0.32, 0),
                line("2/27", 0.70, 0.3, 0.78, 0.32, 0))), "boxes that do not overlap are not joined");
    }

    /**
     * A line on an upright page from (x1, y1) to (x2, y2), photographed rotated clockwise by {@code degrees}.
     * Vertices start at the text's top-left and follow the reading direction, as OCI returns them.
     */
    private static Line line(String text, double x1, double y1, double x2, double y2, int degrees) {
        double[][] corners = {{x1, y1}, {x2, y1}, {x2, y2}, {x1, y2}};
        List<NormalizedVertex> v = new ArrayList<>();
        for (double[] c : corners) {
            double[] p = rotate(c[0], c[1], degrees);
            v.add(NormalizedVertex.builder().x(p[0]).y(p[1]).build());
        }
        return Line.builder().text(text).boundingPolygon(BoundingPolygon.builder().normalizedVertices(v).build()).build();
    }

    private static double[] rotate(double x, double y, int degrees) {
        return switch (degrees) {
            case 90 -> new double[] {1 - y, x};
            case 180 -> new double[] {1 - x, 1 - y};
            case 270 -> new double[] {y, 1 - x};
            default -> new double[] {x, y};
        };
    }
}
