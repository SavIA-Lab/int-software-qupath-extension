package qupath.ext.savia

import org.junit.jupiter.api.Test
import java.awt.geom.Rectangle2D
import static org.junit.jupiter.api.Assertions.*

class PatchPositionTest {
    private static final int PATCH = 16, WIDTH = 50, HEIGHT = 40

    private static Rectangle2D box(double x, double y, double w, double h) { new Rectangle2D.Double(x, y, w, h) }
    private static boolean touches(Rectangle2D box, int x, int y) {
        box.minX < x + PATCH && box.maxX > x && box.minY < y + PATCH && box.maxY > y
    }
    private static boolean contains(Rectangle2D box, int x, int y) {
        box.minX >= x && box.maxX <= x + PATCH && box.minY >= y && box.maxY <= y + PATCH
    }

    @Test void matchesAnExhaustiveSearch() {
        def random = new Random(5)
        def randomBox = { double limit ->
            double w = 1 + random.nextInt((int) limit * 2) / 2d, h = 1 + random.nextInt((int) limit * 2) / 2d
            box(random.nextInt((int) (WIDTH - w) * 2) / 2d, random.nextInt((int) (HEIGHT - h) * 2) / 2d, w, h)
        }
        int withoutCuts = 0, withCuts = 0, alwaysShown = 0
        300.times {
            def content = ExportEngine.wholePixels([randomBox(8)])
            def others = (0..<random.nextInt(9)).collect { randomBox(20) }
            def hidden = (0..<random.nextInt(4)).collect { randomBox(8) }
            [others, others.collect { box(it.x + 0.37, it.y + 0.21, it.width, it.height) }].each { nearby ->
                def cost = { int x, int y ->
                    int cuts = nearby.count { touches(it, x, y) && !contains(it, x, y) }, touched = hidden.count { touches(it, x, y) }
                    int shown = hidden.count { PatchLabels.showsAny([it], box(x, y, PATCH, PATCH)) }
                    shown * 10000 + cuts * 100 + touched
                }
                def valid = [0..(WIDTH - PATCH), 0..(HEIGHT - PATCH)].combinations().findAll { x, y -> contains(content, x, y) }
                int best = valid.collect { x, y -> cost(x, y) }.min()
                def (x, y) = PatchPosition.find(content, nearby, hidden, PATCH, WIDTH, HEIGHT, random)
                assertTrue([x, y] in valid)
                assertEquals(best, cost(x, y))
                best >= 10000 ? alwaysShown++ : best >= 100 ? withCuts++ : withoutCuts++
            }
        }
        assertTrue([withoutCuts, withCuts, alwaysShown].every { it > 30 }, [withoutCuts, withCuts, alwaysShown].toString())
    }

    @Test void choosesAmongAllTheBestPositionsWithTheSameProbability() {
        // The box on the right leaves x 5 to 9, or x 18 to 20 where it is complete. All rows from y 4 to 10 are valid.
        def content = box(20, 10, 1, 10)
        def counts = [:].withDefault { 0 }
        def random = new Random(1)
        5600.times { counts[PatchPosition.find(content, [box(25, 0, 9, 40)], [], PATCH, WIDTH, HEIGHT, random)]++ }
        assertEquals([(5..9), (4..10)].combinations() as Set, counts.keySet())
        assertTrue(counts.values().every { it > 100 && it < 230 }, counts.toString())
    }
}
