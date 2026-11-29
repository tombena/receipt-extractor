package receipts;

import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.NormalizedVertex;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import receipts.ItemFinder.Row;

/**
 * Turns OCR lines into printed rows, so a label is paired with the price printed beside it.
 *
 * <p>OCI returns a receipt's label column and price column as separate lines, and not always in
 * reading order: on an upside-down photo it lists them bottom-up with the price before its label.
 * So rows come from the lines' positions on the page. Each line's polygon starts at the text's
 * top-left corner and goes along the reading direction. The average of those directions gives the
 * page's text direction, which works for upright, upside-down and sideways photos. Lines whose
 * centers are within half a line height across that direction form one row. Rows are ordered top to
 * bottom, and the lines in a row left to right, both in the text's own frame.
 */
final class Rows {

    private Rows() {
    }

    /** Rows from positions, or empty when any line has no usable polygon. */
    static Optional<List<Row>> fromGeometry(List<Line> lines) {
        if (lines == null || lines.isEmpty()) {
            return Optional.empty();
        }
        List<Placed> placed = new ArrayList<>();
        double dirX = 0;
        double dirY = 0;
        for (Line line : lines) {
            List<NormalizedVertex> v = line.getBoundingPolygon() == null ? null
                    : line.getBoundingPolygon().getNormalizedVertices();
            if (v == null || v.size() < 4 || line.getText() == null) {
                return Optional.empty();
            }
            dirX += v.get(1).getX() - v.get(0).getX();
            dirY += v.get(1).getY() - v.get(0).getY();
        }
        double len = Math.hypot(dirX, dirY);
        if (len == 0) {
            return Optional.empty();
        }
        dirX /= len;
        dirY /= len;
        // Down in the text's frame is the reading direction turned 90 degrees clockwise (image y grows down).
        double downX = -dirY;
        double downY = dirX;
        for (Line line : lines) {
            List<NormalizedVertex> v = line.getBoundingPolygon().getNormalizedVertices();
            double cx = 0;
            double cy = 0;
            for (NormalizedVertex p : v) {
                cx += p.getX();
                cy += p.getY();
            }
            cx /= v.size();
            cy /= v.size();
            double height = Math.abs((v.get(3).getX() - v.get(0).getX()) * downX
                    + (v.get(3).getY() - v.get(0).getY()) * downY);
            placed.add(new Placed(line.getText(), cx * dirX + cy * dirY, cx * downX + cy * downY, height));
        }
        placed.sort(Comparator.comparingDouble(Placed::down));

        List<List<Placed>> groups = new ArrayList<>();
        for (Placed p : placed) {
            List<Placed> last = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (last != null) {
                Placed first = last.get(0);
                double tolerance = 0.5 * Math.max(first.height(), p.height());
                if (Math.abs(p.down() - first.down()) <= tolerance) {
                    last.add(p);
                    continue;
                }
            }
            List<Placed> group = new ArrayList<>();
            group.add(p);
            groups.add(group);
        }

        List<Row> rows = new ArrayList<>();
        for (List<Placed> group : groups) {
            group.sort(Comparator.comparingDouble(Placed::along));
            StringBuilder text = new StringBuilder();
            for (Placed p : group) {
                text.append(text.length() == 0 ? "" : "  ").append(p.text());
            }
            rows.add(row(text.toString(), rows.size()));
        }
        return Optional.of(rows);
    }

    /**
     * Rows from text alone, in the order given: one row per line, except that a line holding only an
     * amount joins the line above when that line has no amount (labels and prices read as two lines).
     */
    static List<Row> fromText(List<String> lines) {
        List<Row> rows = new ArrayList<>();
        if (lines == null) {
            return rows;
        }
        for (String line : lines) {
            Row last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (Amounts.isOnlyAmount(line) && last != null && last.amount() == null && !last.label().isBlank()) {
                rows.set(rows.size() - 1, new Row(last.label(), Amounts.last(line).orElseThrow(), last.index()));
            } else {
                rows.add(row(line, rows.size()));
            }
        }
        return rows;
    }

    private static Row row(String text, int index) {
        Optional<java.math.BigDecimal> amount = Amounts.last(text);
        String label = amount.isPresent() ? Amounts.labelBeforeLast(text) : text.strip();
        label = label.replaceAll("[:$\\s]+$", "").strip();
        return new Row(label, amount.orElse(null), index);
    }

    private record Placed(String text, double along, double down, double height) {
    }
}
