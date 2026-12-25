package qupath.ext.savia

import groovy.transform.CompileStatic
import java.awt.geom.Rectangle2D

/** Finds which annotations are visible in a patch, using their bounding boxes. */
@CompileStatic
class PatchLabels {
    /** A box cut by the edge of the patch counts as shown, and is labeled, if at least this fraction of its area is visible. */
    static final double MIN_VISIBLE_FRACTION = 0.5d

    /** Part of the box inside the patch, or null if they do not overlap. */
    static Rectangle2D visiblePart(Rectangle2D box, Rectangle2D patch) {
        def visible = box.createIntersection(patch)
        return visible.width > 0 && visible.height > 0 ? visible : null
    }

    /**
     * The box limited to an area. A box already inside is returned unchanged, so its coordinates keep their exact values.
     * @return null if no part of the box is inside the area
     */
    static Rectangle2D clip(Rectangle2D box, Rectangle2D area) {
        double minX = Math.max(box.minX, area.minX), minY = Math.max(box.minY, area.minY)
        double maxX = Math.min(box.maxX, area.maxX), maxY = Math.min(box.maxY, area.maxY)
        if (minX == box.minX && minY == box.minY && maxX == box.maxX && maxY == box.maxY) return box
        return maxX > minX && maxY > minY ? new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY) : null
    }

    static boolean isMostlyVisible(Rectangle2D box, Rectangle2D visible) {
        return visible.width * visible.height >= MIN_VISIBLE_FRACTION * box.width * box.height
    }

    /** True if any of the boxes of omitted annotations is visible enough in the patch. */
    static boolean showsAny(Collection<Rectangle2D> boxes, Rectangle2D patch) {
        for (Rectangle2D box : boxes) {
            def visible = visiblePart(box, patch)
            if (visible != null && isMostlyVisible(box, visible)) return true
        }
        return false
    }

    /**
     * Boxes of the other exported annotations in the patch, clipped to its edges.
     * @return kept: annotation to clipped box; complete: annotations whose whole box is in the patch;
     * cut: number of boxes cut by the edge of the patch;
     * unlabeled: how many of those are cut too much to label
     */
    static Map<String, Object> neighbors(Map<Object, Rectangle2D> boxes, Collection<?> ownAnnotations, Rectangle2D patch) {
        Map<Object, Rectangle2D> kept = new LinkedHashMap<>()
        List<Object> complete = []
        int cut = 0, unlabeled = 0
        for (Map.Entry<Object, Rectangle2D> entry : boxes.entrySet()) {
            def box = entry.value
            if (visiblePart(box, patch) == null || ownAnnotations.contains(entry.key)) continue
            def visible = clip(box, patch)
            if (visible.is(box)) complete << entry.key
            else cut++
            if (isMostlyVisible(box, visible)) kept.put(entry.key, visible)
            else unlabeled++
        }
        return [kept: (Object) kept, complete: (Object) complete, cut: (Object) cut, unlabeled: (Object) unlabeled]
    }

    /**
     * Most severe class among the labels of a patch. If several classes tie, the class that originated the patch
     * wins when it is one of them; otherwise, the class whose box center is closest to the originating annotation.
     * @param labels class and full bounding box of each label written
     * @return the class, or null if there are no labels
     */
    static String mostSevere(List<PatchLabel> labels, String originClass, Rectangle2D origin) {
        if (labels.isEmpty()) return null
        int highest = labels.collect { PatchLabel label -> ClassCatalog.SEVERITY[label.outputClass] }.max()
        def tied = labels.findAll { PatchLabel label -> ClassCatalog.SEVERITY[label.outputClass] == highest }
        if (tied.any { PatchLabel label -> label.outputClass == originClass }) return originClass
        return tied.min { PatchLabel label ->
            Math.hypot(label.box.centerX - origin.centerX, label.box.centerY - origin.centerY)
        }.outputClass
    }
}

/** One label written for a patch: its output class and the full bounding box of the annotation. */
@CompileStatic
class PatchLabel {
    final String outputClass
    final Rectangle2D box
    PatchLabel(String outputClass, Rectangle2D box) { this.outputClass = outputClass; this.box = box }
}
