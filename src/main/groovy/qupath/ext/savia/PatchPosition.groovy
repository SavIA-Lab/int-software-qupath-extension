package qupath.ext.savia

import groovy.transform.CompileStatic
import java.awt.geom.Rectangle2D

/** Finds where to place a patch so that it hides omitted abnormal cells and its edges cut as few annotations as possible. */
@CompileStatic
class PatchPosition {
    // Each cost weighs more than any possible number of boxes with the next one.
    private static final long SHOWN = 1L << 40
    private static final long CUT = 1L << 20
    private static final long TOUCHED = 1L

    /**
     * Check every position that keeps the content whole and the patch inside the slide. The best ones show the fewest boxes to hide,
     * then cut the fewest of the others, and then touch the fewest boxes to hide.
     * @param content area that must stay complete in the patch
     * @param others boxes that should be either complete in the patch or outside it
     * @param hidden boxes that the patch should not show, as defined by {@link PatchLabels#showsAny}
     * @return x and y of one of the best positions, all with the same probability
     */
    static List<Integer> find(Rectangle2D content, Collection<Rectangle2D> others, Collection<Rectangle2D> hidden,
                              int patchSize, int slideWidth, int slideHeight, Random random) {
        int minX = Math.max(0, ceil(content.maxX) - patchSize), maxX = Math.min(floor(content.minX), slideWidth - patchSize)
        int minY = Math.max(0, ceil(content.maxY) - patchSize), maxY = Math.min(floor(content.minY), slideHeight - patchSize)
        int columns = maxX - minX + 1, rows = maxY - minY + 1
        if (columns < 1 || rows < 1) throw new IllegalArgumentException('The content does not fit in the patch')

        // Each box adds a cost to a rectangle of positions. Rows are read in order, applying what starts or ends in each one.
        List<List<long[]>> changes = new ArrayList<>()
        for (int i = 0; i <= rows; i++) changes.add(null)
        def addCost = { int x1, int x2, int y1, int y2, long cost ->
            int left = Math.max(x1, minX) - minX, right = Math.min(x2, maxX) - minX
            int top = Math.max(y1, minY) - minY, bottom = Math.min(y2, maxY) - minY
            if (left > right || top > bottom) return
            addChange(changes, top, left, right, cost)
            addChange(changes, bottom + 1, left, right, -cost)
        }
        for (Rectangle2D box : others) {
            if (box.width <= 0 || box.height <= 0) continue
            // Positions where the box is visible, except those where it is complete.
            addCost.call(floor(box.minX) - patchSize + 1, ceil(box.maxX) - 1, floor(box.minY) - patchSize + 1, ceil(box.maxY) - 1, CUT)
            addCost.call(ceil(box.maxX) - patchSize, floor(box.minX), ceil(box.maxY) - patchSize, floor(box.minY), -CUT)
        }
        for (Rectangle2D box : hidden) {
            if (box.width <= 0 || box.height <= 0) continue
            addCost.call(floor(box.minX) - patchSize + 1, ceil(box.maxX) - 1, floor(box.minY) - patchSize + 1, ceil(box.maxY) - 1, TOUCHED)
            if (floor(box.minX) - patchSize + 1 > maxX || ceil(box.maxX) - 1 < minX) continue
            int last = Math.min(maxY, ceil(box.maxY) - 1)
            for (int y = Math.max(minY, floor(box.minY) - patchSize + 1); y <= last; y++) {
                // In each row, the positions that show the box are consecutive. This width gives them, except for rounding.
                double height = Math.min(box.maxY, (double) (y + patchSize)) - Math.max(box.minY, (double) y)
                double width = PatchLabels.MIN_VISIBLE_FRACTION * box.width * box.height / height
                int left = ceil(box.minX + width - patchSize) - 1, right = floor(box.maxX - width) + 1
                while (left <= right && !shows(box, left, y, patchSize)) left++
                while (left <= right && !shows(box, right, y, patchSize)) right--
                addCost.call(left, right, y, y, SHOWN)
            }
        }

        long[] differences = new long[columns + 1]
        long best = Long.MAX_VALUE, rowBest = 0
        int bestCount = 0, rowCount = columns, bestX = 0, bestY = 0
        for (int row = 0; row < rows; row++) {
            List<long[]> rowChanges = changes.get(row)
            if (rowChanges != null) {
                for (long[] change : rowChanges) {
                    differences[(int) change[0]] += change[2]
                    differences[(int) change[1] + 1] -= change[2]
                }
                rowBest = Long.MAX_VALUE
                long cost = 0
                for (int column = 0; column < columns; column++) {
                    cost += differences[column]
                    if (cost < rowBest) { rowBest = cost; rowCount = 0 }
                    if (cost == rowBest) rowCount++
                }
            }
            if (rowBest > best) continue
            if (rowBest < best) { best = rowBest; bestCount = 0 }
            bestCount += rowCount
            int choice = random.nextInt(bestCount)
            if (choice >= rowCount) continue
            long cost = 0
            for (int column = 0; column < columns; column++) {
                cost += differences[column]
                if (cost == rowBest && choice-- == 0) { bestX = minX + column; bestY = minY + row; break }
            }
        }
        return [bestX, bestY]
    }

    private static boolean shows(Rectangle2D box, int x, int y, int patchSize) {
        PatchLabels.showsAny([box], new Rectangle2D.Double(x, y, patchSize, patchSize))
    }

    private static void addChange(List<List<long[]>> changes, int row, int left, int right, long cost) {
        if (changes.get(row) == null) changes.set(row, new ArrayList<long[]>())
        changes.get(row).add([(long) left, (long) right, cost] as long[])
    }
    private static int floor(double value) { (int) Math.floor(value) }
    private static int ceil(double value) { (int) Math.ceil(value) }
}
