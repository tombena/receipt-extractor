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
            boolean reversed = (v.get(1).getX() - v.get(0).getX()) * dirX + (v.get(1).getY() - v.get(0).getY()) * dirY < 0;
            String text = reversed ? unflip(line.getText()) : line.getText();
            placed.add(new Placed(text, cx * dirX + cy * dirY, cx * downX + cy * downY, height));
        }
        placed = alignPriceColumn(placed);
        placed.sort(Comparator.comparingDouble(Placed::down));

        double pitch = labelPitch(placed);
        List<List<Placed>> groups = new ArrayList<>();
        for (Placed p : placed) {
            List<Placed> last = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (last != null) {
                Placed first = last.get(0);
                double tolerance = 0.5 * Math.min(Math.max(first.height(), p.height()), pitch);
                if (Math.abs(p.down() - first.down()) <= tolerance) {
                    last.add(p);
                    continue;
                }
            }
            List<Placed> group = new ArrayList<>();
            group.add(p);
            groups.add(group);
        }

        groups = pairShiftedColumn(groups);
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
     * The usual distance between one text row and the next, from the lines that hold no amount. On a
     * skewed photo the line boxes are taller than this, so the row tolerance must not exceed it.
     */
    private static double labelPitch(List<Placed> sorted) {
        List<Double> gaps = new ArrayList<>();
        double previous = Double.NaN;
        for (Placed p : sorted) {
            if (p.text().isBlank() || Amounts.last(p.text()).isPresent()) {
                continue;
            }
            if (!Double.isNaN(previous) && p.down() - previous > 1e-3) {
                gaps.add(p.down() - previous);
            }
            previous = p.down();
        }
        if (gaps.size() < 3) {
            return Double.MAX_VALUE;
        }
        gaps.sort(null);
        return gaps.get(gaps.size() / 2);
    }

    /**
     * On a photo taken at an angle, the price column can sit a whole row above or below its labels,
     * so every price lands on the row of the wrong label. This finds the shift that lines the prices
     * up with labels and applies it to the price lines, but only when the prices are clearly off as
     * they are: the shift must line up more prices, and halve the total distance to the nearest label.
     */
    private static List<Placed> alignPriceColumn(List<Placed> placed) {
        List<Placed> prices = placed.stream().filter(p -> Amounts.isOnlyAmount(p.text())).toList();
        List<Placed> labels = placed.stream()
                .filter(p -> !p.text().isBlank() && Amounts.last(p.text()).isEmpty()).toList();
        if (prices.size() < 2 || labels.isEmpty()) {
            return placed;
        }
        double[] heights = placed.stream().mapToDouble(Placed::height).sorted().toArray();
        double lineHeight = heights[heights.length / 2];
        double bestShift = 0;
        double[] none = fit(prices, labels, 0, lineHeight);
        double[] best = none;
        for (Placed p : prices) {
            for (Placed l : labels) {
                double shift = l.down() - p.down();
                if (Math.abs(shift) > 2 * lineHeight) {
                    continue;
                }
                double[] f = fit(prices, labels, shift, lineHeight);
                boolean closer = f[1] < best[1] - 1e-9
                        || (Math.abs(f[1] - best[1]) <= 1e-9 && Math.abs(shift) < Math.abs(bestShift));
                if (f[0] > best[0] || (f[0] == best[0] && closer)) {
                    best = f;
                    bestShift = shift;
                }
            }
        }
        if (bestShift == 0 || best[0] <= none[0] || best[1] >= 0.5 * none[1]) {
            return placed;
        }
        List<Placed> out = new ArrayList<>();
        for (Placed p : placed) {
            out.add(prices.contains(p) ? new Placed(p.text(), p.along(), p.down() + bestShift, p.height()) : p);
        }
        return out;
    }

    /** {prices within a quarter line of a label, summed distance to the nearest label (capped at a line)}. */
    private static double[] fit(List<Placed> prices, List<Placed> labels, double shift, double lineHeight) {
        double aligned = 0;
        double distance = 0;
        for (Placed p : prices) {
            double nearest = lineHeight;
            for (Placed l : labels) {
                nearest = Math.min(nearest, Math.abs(p.down() + shift - l.down()));
            }
            if (nearest <= 0.25 * lineHeight) {
                aligned++;
            }
            distance += nearest;
        }
        return new double[] {aligned, distance};
    }

    /**
     * On a tilted or curled photo the price column can sit half a row above or below its labels, so
     * each label and each price lands in a row of its own: label, price, label, price. Within such a
     * run (two pairs or more, strictly alternating), each price joins the label on the side where the
     * gaps are smaller on average.
     */
    private static List<List<Placed>> pairShiftedColumn(List<List<Placed>> groups) {
        List<List<Placed>> out = new ArrayList<>();
        int i = 0;
        while (i < groups.size()) {
            int end = i;
            while (end + 1 < groups.size() && kind(groups.get(end)) != 0
                    && kind(groups.get(end + 1)) == -kind(groups.get(end))) {
                end++;
            }
            int length = end - i + 1;
            if (kind(groups.get(i)) == 0 || length < 4) {
                out.add(groups.get(i));
                i++;
                continue;
            }
            List<List<Placed>> run = groups.subList(i, end + 1);
            // Option A: a price joins the label below it. Option B: the label above it.
            double gapBelow = meanGap(run, 1);
            double gapAbove = meanGap(run, -1);
            int priceToLabel = gapBelow <= gapAbove ? 1 : -1;
            boolean[] done = new boolean[run.size()];
            List<List<Placed>> merged = new ArrayList<>();
            for (int k = 0; k < run.size(); k++) {
                if (done[k]) {
                    continue;
                }
                int partner = kind(run.get(k)) == 1 ? k + priceToLabel : k - priceToLabel;
                if (partner > k && partner < run.size() && !done[partner]) {
                    List<Placed> both = new ArrayList<>(run.get(k));
                    both.addAll(run.get(partner));
                    merged.add(both);
                    done[partner] = true;
                } else {
                    merged.add(run.get(k));
                }
                done[k] = true;
            }
            out.addAll(merged);
            i = end + 1;
        }
        return out;
    }

    /** 1 for a row holding only an amount, -1 for a row with text and no amount, 0 otherwise. */
    private static int kind(List<Placed> group) {
        String text = String.join("  ", group.stream().map(Placed::text).toList());
        if (Amounts.isOnlyAmount(text)) {
            return 1;
        }
        return text.isBlank() || Amounts.last(text).isPresent() ? 0 : -1;
    }

    /** Mean distance from each price row to its neighbour label row on one side (1 below, -1 above). */
    private static double meanGap(List<List<Placed>> run, int side) {
        double sum = 0;
        int n = 0;
        for (int k = 0; k < run.size(); k++) {
            int partner = k + side;
            if (kind(run.get(k)) == 1 && partner >= 0 && partner < run.size()) {
                sum += Math.abs(run.get(partner).get(0).down() - run.get(k).get(0).down());
                n++;
            }
        }
        return n == 0 ? Double.MAX_VALUE : sum / n;
    }

    /**
     * Text OCI read upside down, as on a curled corner: "S9'h$" is "$4.65" turned 180 degrees. Only an
     * amount is turned back, since digits are the only glyphs that can be read both ways; other text is
     * kept as it is.
     */
    static String unflip(String text) {
        StringBuilder out = new StringBuilder();
        for (int k = text.length() - 1; k >= 0; k--) {
            char c = text.charAt(k);
            int at = "0125689$'.,ELhSZ".indexOf(c);
            out.append(at < 0 ? c : "0125986$.''37452".charAt(at));
        }
        String turned = out.toString();
        return Amounts.isOnlyAmount(turned) ? turned : text;
    }

    /**
     * Text OCI split into two overlapping lines on one row, joined back. On a creased photo OCI can read
     * "4/2/27" as "4/2" and "2/27", the second box starting inside the first; the shared characters
     * ("2") are kept once, giving "4/2/27". Only lines whose boxes overlap along the row are joined.
     */
    static List<String> overlapJoins(List<Line> lines) {
        List<String> out = new ArrayList<>();
        if (lines == null || lines.size() < 2) {
            return out;
        }
        double dirX = 0;
        double dirY = 0;
        for (Line line : lines) {
            List<NormalizedVertex> v = vertices(line);
            if (v == null) {
                return out;
            }
            dirX += v.get(1).getX() - v.get(0).getX();
            dirY += v.get(1).getY() - v.get(0).getY();
        }
        double len = Math.hypot(dirX, dirY);
        if (len == 0) {
            return out;
        }
        dirX /= len;
        dirY /= len;
        double downX = -dirY;
        double downY = dirX;
        int n = lines.size();
        double[] start = new double[n];
        double[] end = new double[n];
        double[] mid = new double[n];
        double[] height = new double[n];
        for (int i = 0; i < n; i++) {
            List<NormalizedVertex> v = vertices(lines.get(i));
            start[i] = Double.MAX_VALUE;
            end[i] = -Double.MAX_VALUE;
            double lo = Double.MAX_VALUE;
            double hi = -Double.MAX_VALUE;
            for (NormalizedVertex p : v) {
                double along = p.getX() * dirX + p.getY() * dirY;
                double down = p.getX() * downX + p.getY() * downY;
                start[i] = Math.min(start[i], along);
                end[i] = Math.max(end[i], along);
                lo = Math.min(lo, down);
                hi = Math.max(hi, down);
            }
            mid[i] = (lo + hi) / 2;
            height[i] = hi - lo;
        }
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                boolean sameRow = Math.abs(mid[i] - mid[j]) <= 0.5 * Math.max(height[i], height[j]);
                boolean overlaps = start[i] < start[j] && start[j] < end[i] && end[i] < end[j];
                if (i == j || !sameRow || !overlaps) {
                    continue;
                }
                String left = lines.get(i).getText().strip();
                String right = lines.get(j).getText().strip();
                for (int k = Math.min(left.length(), right.length()) - 1; k >= 1; k--) {
                    if (left.endsWith(right.substring(0, k))) {
                        out.add(left + right.substring(k));
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static List<NormalizedVertex> vertices(Line line) {
        List<NormalizedVertex> v = line.getBoundingPolygon() == null ? null
                : line.getBoundingPolygon().getNormalizedVertices();
        return v == null || v.size() < 4 || line.getText() == null ? null : v;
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
