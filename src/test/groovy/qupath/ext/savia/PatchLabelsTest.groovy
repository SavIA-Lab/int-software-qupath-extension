package qupath.ext.savia

import org.junit.jupiter.api.Test
import java.awt.geom.Rectangle2D
import static org.junit.jupiter.api.Assertions.*

class PatchLabelsTest {
    static Rectangle2D box(double x) { new Rectangle2D.Double(x, 0, 10, 10) }
    /** Patch class for labels placed from left to right, originated by the one at the given index. */
    static String patchClass(List<String> names, int origin) {
        def labels = names.withIndex().collect { name, index -> new PatchLabel(name, box(index * 20)) }
        PatchLabels.mostSevere(labels, names[origin], labels[origin].box)
    }
    static void always(String expected, List<String> names) {
        names.permutations().each { order -> order.indices.each { assertEquals(expected, patchClass(order, it), "${order} from ${it}") } }
    }

    @Test void theMostSevereClassWinsWhateverCellOriginatedThePatch() {
        always('HSIL', ['NILM', 'LSIL', 'LSIL', 'ASC-US', 'HSIL'])
        always('AIS', ['LSIL', 'AIS'])
        always('SCC', ['SCC', 'AGC-NOS'])
        always('Endometrial', ['NILM', 'Endometrial', 'Candida'])
        always('ASC-US', ['Endometrial', 'ASC-US'])
        always('Other-malignancy', ['SCC', 'Other-malignancy', 'ADC-NOS'])
        always('Positive', ['Negative', 'Endometrial', 'Positive'])
        always('Endometrial', ['Negative', 'Endometrial'])
    }
    @Test void tiesGoToTheOriginatingClassOrToTheClosestBox() {
        [['HSIL', 'AIS'], ['SCC', 'ADC'], ['ASC-H', 'AGC-NOS'], ['ADC-endocervical', 'ADC-NOS'], ['NILM', 'Candida']].each { names ->
            [0, 1].each { assertEquals(names[it], patchClass(names, it)) }
        }
        assertEquals('AIS', patchClass(['HSIL', 'NILM', 'NILM', 'AIS'], 2))
        assertEquals('HSIL', patchClass(['HSIL', 'NILM', 'NILM', 'AIS'], 1))
        // Concentric boxes are equally close, so only the originating class can decide.
        def concentric = [new PatchLabel('AIS', new Rectangle2D.Double(4, 4, 2, 2)), new PatchLabel('HSIL', box(0))]
        assertEquals('HSIL', PatchLabels.mostSevere(concentric, 'HSIL', box(0)))
        assertEquals('AIS', PatchLabels.mostSevere(concentric, 'AIS', box(0)))
        assertNull(PatchLabels.mostSevere([], 'HSIL', box(0)))
    }
}
