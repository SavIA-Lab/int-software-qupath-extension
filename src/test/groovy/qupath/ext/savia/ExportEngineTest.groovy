package qupath.ext.savia

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import qupath.lib.objects.PathObjects
import qupath.lib.objects.classes.PathClass
import qupath.lib.roi.ROIs
import qupath.lib.regions.ImagePlane
import java.awt.Color
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class ExportEngineTest {
    @TempDir File directory
    def annotation(double x, double y = 100, double width = 20, String name = 'NILM') {
        PathObjects.createAnnotationObject(ROIs.createRectangleROI(x, y, width, 20, ImagePlane.getDefaultPlane()), PathClass.fromString(name))
    }
    @Test void groupingIsSeedBasedAndClassSpecific() {
        def a = annotation(100); def b = annotation(150); def c = annotation(200)
        def other = annotation(100, 100, 20, 'HSIL')
        def byName = { it.pathClass.toString() }
        assertEquals([[a,b],[c],[other]], ExportEngine.groupAnnotations([a,b,c,other], 50, byName))
        assertEquals([[b,a,c],[other]], ExportEngine.groupAnnotations([b,a,c,other], 50, byName))
    }
    @Test void calculatesGroupingDistanceAndRecommendedPatchSize() {
        assertEquals(397, new ExportConfig(patchSize: 640).groupingDistance)
        assertEquals(278, new ExportConfig(patchSize: 448).groupingDistance)
        assertEquals(31, new ExportConfig(patchSize: 50).groupingDistance)
        assertEquals(448, ExportConfig.recommendedPatchSize(224, 40.0G, 20.0G))
        assertEquals(299, ExportConfig.recommendedPatchSize(224, 40.0G, 30.0G))
        assertThrows(IllegalArgumentException) { ExportConfig.recommendedPatchSize(224, 40.0G, 0.0G) }
    }

    @Test void randomMarginAdaptsToPatchSize() {
        [64, 128, 640, 1024].each { size ->
            def random = new Random(42)
            1000.times {
                int offset = ExportEngine.randomOffset(random, size, 20)
                assertTrue(offset >= 0 && offset <= size - 20)
            }
            assertEquals(0, ExportEngine.randomOffset(random, size, size))
        }
    }
    def context(List requests, String imageName = 'sample.svs', int width = 20000, int height = 20000) {
        def server = new Expando()
        server.getMetadata = { -> new Expando(getName: { -> imageName }) }
        server.getPath = { -> 'synthetic' }
        server.getWidth = { -> width }
        server.getHeight = { -> height }
        server.readRegion = { request ->
            // Same check as QuPath 0.7.1.
            if (request.x < 0 || request.y < 0 || request.x + request.width > width || request.y + request.height > height)
                throw new IOException('Out-of-bounds region request')
            requests.add(request)
            new BufferedImage(request.width, request.height, BufferedImage.TYPE_INT_RGB)
        }
        new Expando(getServer: { -> server })
    }
    @Test void exportsYoloAndSkipsProcessedIdsThenRebuildsForNewSize() {
        def requests = []
        def image = context(requests)
        def a = annotation(300); def b = annotation(330)
        def config = new ExportConfig(outputDirectory: directory, patchSize: 128, previewsEnabled: false, classMap: ClassCatalog.BETHESDA_6)
        def engine = new ExportEngine()
        def result = engine.run(image, [a,b], config, {}, {false}, new Random(7))
        assertEquals(1, result.grouped)
        assertEquals(1, requests.size())
        def request = requests[0]
        assertEquals(128, request.width)
        def labels = new File(directory, 'NILM/sample/labels').listFiles().first().readLines()
        assertEquals(2, labels.size())
        [a,b].eachWithIndex { object, index ->
            def values = labels[index].split(' ')
            assertEquals('0', values[0])
            assertEquals((object.ROI.boundsX - request.x + 10)/128, values[1].toDouble(), 1e-12)
            assertEquals((object.ROI.boundsY - request.y + 10)/128, values[2].toDouble(), 1e-12)
            assertEquals(20/128d, values[3].toDouble(), 1e-12)
        }
        assertTrue(new File(directory, 'NILM/sample/images').listFiles().first().length() > 0)
        engine.run(image, [a,b], config, {}, {false}, new Random(7))
        assertEquals(1, requests.size())
        config.patchSize = 256
        engine.run(image, [a,b], config, {}, {false}, new Random(7))
        assertEquals(2, requests.size())
        assertEquals(256, requests.last().width)
    }
    @Test void oversizedGroupsFallBackAndOversizedAnnotationsAreSkipped() {
        def requests = []
        def config = new ExportConfig(outputDirectory: directory, patchSize: 64, previewsEnabled: false, classMap: ClassCatalog.BETHESDA_6)
        def result = new ExportEngine().run(context(requests), [annotation(200, 100, 40), annotation(230, 100, 40), annotation(600, 100, 100)], config, {}, {false}, new Random(7))
        assertEquals(2, result.individual)
        assertEquals(0, result.grouped)
        assertEquals(2, requests.size())
    }
    @Test void invalidConfigurationAndCancellationStopBeforeImageExport() {
        def config = new ExportConfig(outputDirectory: directory, patchSize: 0, previewsEnabled: false, classMap: ClassCatalog.BETHESDA_6)
        assertThrows(IllegalArgumentException) { config.validate() }
        config.patchSize = 64
        def requests = []
        assertThrows(java.util.concurrent.CancellationException) {
            new ExportEngine().run(context(requests), [annotation(200)], config, {}, {true})
        }
        assertTrue(requests.isEmpty())
    }

    @Test void projectClassesKeepTheirIdsAcrossImagesAndAppendNewClasses() {
        def requests = []
        def messages = []
        def config = new ExportConfig(outputDirectory: directory, patchSize: 128,
                projectClassNames: ['Tumor', 'Estroma'])
        def unclassified = PathObjects.createAnnotationObject(
                ROIs.createRectangleROI(300, 100, 20, 20, ImagePlane.getDefaultPlane()))
        def engine = new ExportEngine()
        engine.run(context(requests), [annotation(300, 100, 20, 'Tumor'), unclassified],
                config, { messages.add(it.toString()) })
        assertTrue(messages.any { it.contains('1 annotation(s) without a class') })
        assertTrue(new File(directory, 'Tumor--1/sample/previews').listFiles().first().length() > 0)
        assertTrue(new File(directory, 'Tumor--1/sample/labels').listFiles().first().text.startsWith('1 '))

        config.projectClassNames = ['Tumor']
        engine.run(context(requests, 'second.svs'), [annotation(300, 100, 20, 'Tumor'),
                annotation(500, 100, 20, 'Adenóma: Grado II')], config, {})
        assertTrue(new File(directory, 'Tumor--1/second/labels').listFiles().first().text.startsWith('1 '))
        assertTrue(new File(directory, 'Adenóma- Grado II--2/second/labels').listFiles().first().text.startsWith('2 '))
        def names = new Properties()
        new File(directory, DatasetClasses.CLASSES_FILENAME).withReader('UTF-8') { names.load(it) }
        assertEquals(['0': 'Estroma', '1': 'Tumor', '2': 'Adenóma: Grado II'], names)
        assertEquals(3, requests.size())
        assertThrows(IllegalArgumentException) {
            engine.run(context(requests), [annotation(300)], new ExportConfig(outputDirectory: directory, classMap: ClassCatalog.BETHESDA_6), {})
        }
    }

    @Test void theFirstLineOfTheLogTellsTheExportMode() {
        (ClassCatalog.ALL + [null]).each { map ->
            def folder = new File(directory, map?.id ?: 'project'); folder.mkdir(); def messages = []
            // The annotation without a class adds other lines to the log.
            def cells = [annotation(300, 100, 20, 'HSIL'), PathObjects.createAnnotationObject(ROIs.createRectangleROI(500, 100, 20, 20, ImagePlane.getDefaultPlane()))]
            new ExportEngine().run(context([]), cells, new ExportConfig(outputDirectory: folder, patchSize: 128, classMap: map), { messages << it.toString() })
            if (map) assertTrue(messages[0].contains("Classes to export: ${map.displayName}.") && !messages[0].contains('not applied'), messages[0])
            else assertTrue(messages[0].endsWith('Project classes. Severity is not applied: each patch goes to the folder of the class that started it.'), messages[0])
        }
    }

    @Test void projectFolderNamesHandleSeparators() {
        assertEquals('Tumor-Estroma--1', DatasetClasses.folderName('Tumor/Estroma', 1))
        assertEquals('Tumor-Estroma--2', DatasetClasses.folderName('Tumor:Estroma', 2))
        assertEquals('class--3', DatasetClasses.folderName('../', 3))
    }

    /** Labels of the only patch exported to a class folder, as class IDs and boxes in slide pixels. */
    List<List> exportedBoxes(String folder, request, int patchSize) {
        def files = new File(directory, "${folder}/sample/labels").listFiles()
        assertEquals(1, files.length)
        readBoxes(files[0], request, patchSize)
    }
    List<List> readBoxes(File file, request, int patchSize) {
        file.readLines().collect { line ->
            def values = line.split(' ')
            def (cx, cy, w, h) = values.drop(1).collect { it.toDouble() * patchSize }
            [values[0].toInteger(), request.x + cx - w / 2, request.y + cy - h / 2, w, h]
        }
    }
    void assertBox(List expected, List actual) {
        assertEquals(expected[0], actual[0])
        (1..4).each { assertEquals(expected[it] as double, actual[it] as double, 1e-6) }
    }

    @Test void groupsByOutputClassAndReportsOmittedAnnotations() {
        def requests = []; def messages = []
        def annotations = [annotation(300, 100, 20, 'NILM'), annotation(330, 100, 20, 'Candida'), annotation(360, 100, 20, 'Atrophy'),
                           annotation(2000, 100, 20, 'AIS'), annotation(2100, 100, 20, 'AIS'), annotation(2200, 100, 20, 'Endometrial'),
                           annotation(345, 100, 10, 'Unknown-class')]
        def config = new ExportConfig(outputDirectory: directory, patchSize: 128, previewsEnabled: false, classMap: ClassCatalog.BETHESDA_6)
        def result = new ExportEngine().run(context(requests), annotations, config, { messages << it.toString() }, {false}, new Random(7))
        assertEquals(1, result.grouped)
        assertEquals(1, requests.size())
        assertEquals([AIS: 2, Endometrial: 1, 'Unknown-class': 1], result.omitted)
        assertTrue(messages.any { it.contains('Omitted 4 annotation(s)') })
        assertTrue(messages.any { it.contains('AIS: 2') })
        assertTrue(messages.any { it.contains('Unknown-class: 1') })
        assertEquals(1, result.patchesWithOmitted)
        assertEquals([0, 0, 0], exportedBoxes('NILM', requests[0], 128)*.first())
        assertEquals(['NILM', '_records'], directory.listFiles().findAll { it.isDirectory() }*.name.sort())
        assertEquals(['sample_config.properties', 'sample_processed_annotations.txt', 'slides.csv'], new File(directory, '_records').list().toList().sort())
    }

    def shape(double x, double y, double w, double h, String name) {
        PathObjects.createAnnotationObject(ROIs.createRectangleROI(x, y, w, h, ImagePlane.getDefaultPlane()), PathClass.fromString(name))
    }
    ExportConfig bethesda6(Map options = [:]) {
        new ExportConfig([outputDirectory: directory, patchSize: 64, previewsEnabled: false, classMap: ClassCatalog.BETHESDA_6] + options)
    }
    List<Map<String, String>> patchRows() { DatasetRecords.patches(directory).rows.toList() }
    /** Files of one kind, relative to the dataset, with / separators. */
    List<String> files(String kind) {
        def found = []
        directory.eachFileRecurse { if (it.isFile() && it.parentFile.name == kind) found << directory.toPath().relativize(it.toPath()).join('/') }
        found.sort()
    }
    /** Every image has one row, one label and, if enabled, one preview image, all in the folder of its most severe class. */
    void assertConsistentDataset(ClassMap map, boolean previews) {
        def rows = patchRows()
        assertEquals(files('images'), rows*.image.sort())
        assertEquals(files('labels'), rows*.label.sort())
        assertEquals(previews ? files('images') : [], files('previews')*.replace('/previews/', '/images/'))
        rows.each { row ->
            def names = new File(directory, row.label).readLines().collect { map.classNames[it.split(' ')[0].toInteger()] }
            assertEquals(row.class, row.image.split('/')[0])
            assertEquals(names.collect { ClassCatalog.SEVERITY[it] }.max(), ClassCatalog.SEVERITY[row.class], row.toString())
            assertEquals(names.countBy { it }, row.classes.split(';').collectEntries { def (name, count) = it.split(':'); [name, count.toInteger()] })
        }
    }

    @Test void labelsNeighborsAndClipsThoseThatCannotAvoidTheEdge() {
        // The main annotation fills the patch, so its position is fixed at x 1000-1064, y 1000-1064.
        def requests = []; def messages = []
        def main = shape(1000, 1000, 64, 64, 'LSIL')
        def inside = shape(1010, 1010, 10, 10, 'NILM')
        def atEdge = shape(1054, 1020, 10, 10, 'ASC-US')   // complete, touching the edge
        def half = shape(1059, 1005, 10, 10, 'ASC-US')     // 50% visible: labeled by its visible part
        def cut = shape(1060, 1040, 10, 10, 'HSIL')        // 40% visible: not labeled, so it does not change the folder
        def region = shape(500, 500, 2000, 2000, 'NILM')   // the patch shows a small part: not labeled
        def touching = shape(1064, 1000, 10, 10, 'HSIL')   // no overlap: ignored
        def result = new ExportEngine().run(context(requests), [main, inside, atEdge, half, cut, region, touching], bethesda6(previewsEnabled: true), { messages << it.toString() }, {false}, new Random(7))
        def request = requests.find { it.x == 1000 && it.y == 1000 }
        def row = patchRows().find { it.x == '1000' && it.y == '1000' }
        assertEquals('LSIL/sample/images/sample_LSIL_x1000_y1000.jpg', row.image)
        assertEquals('LSIL:1;ASC-US:2;NILM:1', row.classes)
        def boxes = readBoxes(new File(directory, row.label), request, 64)
        assertEquals(4, boxes.size())
        assertBox([2, 1000, 1000, 64, 64], boxes[0])
        assertBox([0, 1010, 1010, 10, 10], boxes[1])
        assertBox([1, 1054, 1020, 10, 10], boxes[2])
        assertBox([1, 1059, 1005, 5, 10], boxes[3])
        assertEquals(1, result.oversized)
        assertTrue(result.unlabeledBoxes >= 2 && result.cutBoxes > result.unlabeledBoxes)
        assertTrue(messages.any { it.contains('sample_LSIL_x1000_y1000.jpg (4 boxes)') })
        assertEquals(0, result.patchesWithOmitted)
        // Labeling a neighbor does not mark it as processed: every annotation but the oversized one is in the record.
        assertEquals(6, new File(directory, '_records/sample_processed_annotations.txt').readLines().size())
        assertConsistentDataset(ClassCatalog.BETHESDA_6, true)
    }

    /** Boxes of the annotations that a patch shows, separated into complete and cut. */
    Map<Boolean, List> shownBoxes(List cells, Map row) {
        int x = row.x as int, y = row.y as int, size = row.patch_size as int
        cells*.getROI().findAll { it.boundsX < x + size && it.boundsX + it.boundsWidth > x && it.boundsY < y + size && it.boundsY + it.boundsHeight > y }
                .groupBy { it.boundsX >= x && it.boundsX + it.boundsWidth <= x + size && it.boundsY >= y && it.boundsY + it.boundsHeight <= y + size }
    }

    @Test void unavoidableCutsAreLabeledFromHalfOfTheBox() {
        // The LSIL patch can only be at x 20-84, where it shows 40%, 50% or 60% of the HSIL cell.
        // The HSIL patch always shows more than half of the LSIL cell.
        [[80, 1, 'LSIL', 'LSIL:1'], [79, 0, 'HSIL', 'HSIL:1;LSIL:1'], [78, 0, 'HSIL', 'HSIL:1;LSIL:1']].each { x, unlabeled, folder, classes ->
            def previous = directory; directory = new File(directory, "x${x}"); directory.mkdir()
            def messages = []
            def result = new ExportEngine().run(context([], 'sample.svs', 100, 64), [shape(20, 0, 64, 64, 'LSIL'), shape(x, 10, 10, 10, 'HSIL')],
                    bethesda6(previewsEnabled: true), { messages << it.toString() })
            assertEquals([2, 2, unlabeled], [result.grouped, result.cutBoxes, result.unlabeledBoxes])
            assertTrue(messages.any { it.contains("cuts 2 box(es), and no position avoided it: ${2 - unlabeled} labeled by their visible part, ${unlabeled} left unlabeled") })
            def row = patchRows().find { it.x == '20' }
            assertEquals([folder, folder, classes], [row.class, row.highest_squamous, row.classes])
            def boxes = readBoxes(new File(directory, row.label), [x: 20, y: 0], 64)
            assertEquals(2 - unlabeled, boxes.size())
            if (!unlabeled) assertBox([4, x, 10, 84 - x, 10], boxes[1])
            assertEquals('HSIL:1;LSIL:1', patchRows().find { it.x != '20' }.classes)
            assertConsistentDataset(ClassCatalog.BETHESDA_6, true)
            directory = previous
        }
    }

    List<String> recordedIds(File folder = directory) { new File(folder, '_records/sample_processed_annotations.txt').readLines() }

    @Test void aCompleteNeighborDoesNotOriginateAnotherPatchNowOrLater() {
        def cells = [shape(1000, 1000, 64, 64, 'LSIL'), shape(1010, 1010, 10, 10, 'HSIL'), shape(1040, 1040, 10, 10, 'NILM')]
        def requests = []; def messages = []; def engine = new ExportEngine()
        def result = engine.run(context(requests), cells, bethesda6(), { messages << it.toString() })
        assertEquals([1, 2, 1], [result.grouped, result.coveredByOthers, requests.size()])
        assertTrue(messages.any { it.contains('Annotations covered by the patch of another annotation: 2') })
        assertEquals(cells*.getID()*.toString(), recordedIds())
        result = engine.run(context(requests), cells, bethesda6(), {})
        assertEquals([0, 0, 1], [result.grouped, result.coveredByOthers, requests.size()])
        // A new annotation gets its patch, and the ones already covered are not counted or recorded again.
        result = engine.run(context(requests), cells + shape(1060, 1000, 30, 30, 'SCC'), bethesda6(), {})
        assertEquals([1, 0, 2], [result.grouped, result.coveredByOthers, requests.size()])
        assertEquals(4, recordedIds().size())
        // Changing the patch size starts again.
        result = engine.run(context(requests), cells, bethesda6(patchSize: 65), {})
        assertEquals([1, 2], [result.grouped, result.coveredByOthers])
    }

    @Test void aClippedNeighborStillOriginatesItsPatch() {
        // The first patch shows 60% of the HSIL cell, so it is labeled but not covered.
        def cells = [shape(1000, 1000, 64, 64, 'LSIL'), shape(1058, 1010, 10, 10, 'HSIL')]
        def result = new ExportEngine().run(context([]), cells, bethesda6(), {})
        assertEquals([2, 0], [result.grouped, result.coveredByOthers])
        assertEquals('HSIL:1;LSIL:1', patchRows().find { it.x == '1000' }.classes)
        assertTrue(shownFraction(cells[1], patchRows().find { it.x != '1000' }) == 1)
    }

    @Test void theRestOfAPartlyCoveredGroupHasItsOwnPatch() {
        // Both HSIL cells form a group. The LSIL patch covers the first one and cuts the second.
        def cells = [shape(1000, 1000, 64, 64, 'LSIL'), shape(1010, 1010, 10, 10, 'HSIL'), shape(1040, 1010, 30, 10, 'HSIL')]
        def random = new Random(1)
        def withFirst = [] as Set
        30.times { run ->
            def folder = new File(directory, "run${run}"); folder.mkdir()
            def result = new ExportEngine().run(context([]), cells, bethesda6(outputDirectory: folder), {}, {false}, random)
            assertEquals([2, 1], [result.grouped, result.coveredByOthers])
            def row = DatasetRecords.patches(folder).rows.find { it.x != '1000' || it.y != '1000' }
            assertTrue(shownFraction(cells[2], row) == 1)
            boolean first = shownFraction(cells[1], row) == 1
            assertEquals(first ? 2 : 1, new File(folder, row.label).readLines().count { it.startsWith('4 ') })
            withFirst << first
        }
        // The position does not depend on the covered cell, but it is labeled when it is visible.
        assertEquals([true, false] as Set, withFirst)
    }

    @Test void aPatchThatFailsDoesNotCoverItsNeighbors() {
        def cells = [shape(1000, 1000, 64, 64, 'LSIL'), shape(1010, 1010, 10, 10, 'HSIL')]
        def image = context([]); def working = image.getServer().readRegion; boolean failed = false
        image.getServer().readRegion = { request -> if (!failed) { failed = true; throw new IOException('disk error') }; working(request) }
        // The HSIL cell still originates a patch. The only position that cuts nothing covers the LSIL cell.
        def result = new ExportEngine().run(image, cells, bethesda6(), {})
        assertEquals([1, 1], [result.grouped, result.coveredByOthers])
        assertEquals([cells[1], cells[0]]*.getID()*.toString(), recordedIds())
    }

    @Test void everyAnnotationIsCompleteInAPatchOrExplained() {
        def random = new Random(11); def names = ClassCatalog.BETHESDA_6.classNames + ['AGC-NOS']
        int coveredByOthers = 0, pending = 0, oversized = 0
        8.times { run ->
            def folder = new File(directory, "run${run}"); folder.mkdir()
            def cells = (1..60).collect { shape(random.nextInt(9000) / 10d, random.nextInt(9000) / 10d, 5 + random.nextInt(650) / 10d, 5 + random.nextInt(400) / 10d, names[random.nextInt(7)]) }
            def result = new ExportEngine().run(context([], 'sample.svs', 1000, 1000), cells, bethesda6(outputDirectory: folder), {}, {false}, random)
            def rows = DatasetRecords.patches(folder).rows
            def exportable = cells.findAll { it.pathClass.toString() != 'AGC-NOS' }
            def complete = exportable.findAll { cell -> rows.any { shownFraction(cell, it) == 1 } }
            assertEquals(complete*.getID()*.toString() as Set, recordedIds(folder) as Set)
            assertEquals(complete.size(), recordedIds(folder).size())
            assertEquals(exportable.size(), complete.size() + result.oversized + result.pendingAbnormal)
            coveredByOthers += result.coveredByOthers; pending += result.pendingAbnormal; oversized += result.oversized
        }
        assertTrue([coveredByOthers, pending, oversized].every { it > 0 }, [coveredByOthers, pending, oversized].toString())
    }

    @Test void movesThePatchToAvoidCuttingAnnotations() {
        // With fractional coordinates, as drawn by hand. There is room between the cells for every patch.
        def cells = [shape(1000.3, 1000.6, 20.5, 20.2, 'HSIL'), shape(1045.7, 1010.1, 20.4, 20.9, 'LSIL'), shape(960.2, 990.8, 20.1, 20.6, 'NILM'),
                     shape(1003.4, 1050.5, 20.7, 20.3, 'ASC-US')]
        int repositioned = 0
        def random = new Random(1)
        30.times { seed ->
            def folder = new File(directory, "run${seed}"); folder.mkdir()
            def result = new ExportEngine().run(context([]), cells, bethesda6(outputDirectory: folder), {}, {false}, random)
            assertEquals([4, 0], [result.grouped + result.coveredByOthers, result.cutBoxes])
            repositioned += result.repositioned
            DatasetRecords.patches(folder).rows.each { row ->
                def shown = shownBoxes(cells, row)
                assertNull(shown[false], row.toString())
                assertEquals(shown[true].size(), new File(folder, row.label).readLines().size())
            }
        }
        assertTrue(repositioned > 0)
    }

    /** Fraction of a cell that a patch of 64 px shows. */
    double shownFraction(cell, Map row) {
        def box = ExportEngine.boundsOf(cell)
        def visible = PatchLabels.visiblePart(box, new java.awt.geom.Rectangle2D.Double(row.x as int, row.y as int, 64, 64))
        visible == null ? 0 : visible.width * visible.height / (box.width * box.height)
    }

    @Test void findsTheFewPositionsThatDoNotShowAnOmittedAbnormalCell() {
        // The AGC overlaps the HSIL cell, so every patch of the HSIL shows part of it. Less than half is visible only from x 956 to 960,
        // where the LSIL cell is cut. Every position that does not cut the LSIL shows at least half of the AGC.
        def cells = [shape(1000, 1000, 20, 20, 'HSIL'), shape(940, 980, 30, 60, 'LSIL'), shape(1015, 1000, 20, 20, 'AGC-NOS')]
        // One generator for all runs: the first values of consecutive seeds are almost the same.
        def random = new Random(1)
        100.times { run ->
            def folder = new File(directory, "run${run}"); folder.mkdir()
            def result = new ExportEngine().run(context([]), cells, bethesda6(outputDirectory: folder), {}, {false}, random)
            def rows = DatasetRecords.patches(folder).rows
            rows.each { row -> assertTrue(shownFraction(cells[2], row) < 0.5, "run ${run}: ${row}") }
            def hsil = rows.findAll { it.classes.contains('HSIL') }
            assertEquals([1, 0, 0], [hsil.size(), result.skippedAbnormal, result.pendingAbnormal])
            assertTrue((hsil[0].x as int) in 956..960)
        }
    }

    @Test void skipsThePatchOnlyWhenEveryPositionShowsAnOmittedAbnormalCell() {
        // The AGC is between two HSIL cells of a group, so no patch with both can hide it. The LSIL cell can always avoid it.
        def cells = [shape(1000, 1000, 10, 10, 'HSIL'), shape(1030, 1000, 10, 10, 'HSIL'), shape(1015, 1000, 10, 10, 'AGC-NOS'), shape(1015, 1030, 10, 10, 'LSIL')]
        def random = new Random(1)
        50.times { run ->
            def folder = new File(directory, "run${run}"); folder.mkdir(); def messages = []
            def result = new ExportEngine().run(context([]), cells, bethesda6(outputDirectory: folder), { messages << it.toString() }, {false}, random)
            def rows = DatasetRecords.patches(folder).rows
            assertEquals([1, 1, 2], [rows.size(), result.skippedAbnormal, result.pendingAbnormal])
            assertTrue(shownFraction(cells[2], rows[0]) < 0.5 && shownFraction(cells[3], rows[0]) == 1)
            assertTrue(messages.any { it.contains('Skipped 1 patch(es)') && it.contains('2 annotation(s) stay pending') })
        }
    }

    @Test void movingThePatchNeverShowsAnOmittedAbnormalCell() {
        // The patch can avoid cutting the LSIL cell by moving left, where it would show the AGC, or by moving up.
        def cells = [shape(1000, 1000, 20, 20, 'HSIL'), shape(1040, 1000, 40, 20, 'LSIL'), shape(960, 1000, 20, 20, 'AGC-NOS')]
        def random = new Random(1)
        40.times { seed ->
            def folder = new File(directory, "run${seed}"); folder.mkdir()
            new ExportEngine().run(context([]), cells, bethesda6(outputDirectory: folder), {}, {false}, random)
            DatasetRecords.patches(folder).rows.each { row ->
                def agc = PatchLabels.visiblePart(ExportEngine.boundsOf(cells[2]), new java.awt.geom.Rectangle2D.Double(row.x as int, row.y as int, 64, 64))
                assertTrue(agc == null || agc.width * agc.height < 200, row.toString())
            }
        }
    }

    @Test void newPatchesLabelNeighborsProcessedInEarlierRuns() {
        def requests = []
        def first = annotation(1000, 1000, 20, 'LSIL')
        def engine = new ExportEngine()
        engine.run(context(requests), [first], bethesda6(), {}, {false}, new Random(7))
        engine.run(context(requests), [first, shape(990, 990, 64, 64, 'HSIL')], bethesda6(), {}, {false}, new Random(7))
        assertEquals(2, requests.size())
        assertEquals([4, 2], exportedBoxes('HSIL', requests[1], 64)*.first())
    }

    @Test void everyPatchGoesToTheFolderOfItsMostSevereLabel() {
        // Five cells 100 px apart, each originating its own patch, in several random layouts.
        def cells = ['NILM', 'LSIL', 'LSIL', 'ASC-US', 'HSIL'].withIndex().collect { name, i -> shape(3000 + 30 * i, 3000, 20, 20, name) }
        int complete = 0
        5.times { seed ->
            def folder = new File(directory, "run${seed}"); folder.mkdir()
            def previous = directory; directory = folder
            new ExportEngine().run(context([]), cells, bethesda6(patchSize: 256, previewsEnabled: true), {}, {false}, new Random(seed))
            assertConsistentDataset(ClassCatalog.BETHESDA_6, true)
            def withAllCells = patchRows().findAll { it.classes == 'HSIL:1;LSIL:2;ASC-US:1;NILM:1' }
            assertTrue(withAllCells.every { it.class == 'HSIL' && it.highest_squamous == 'HSIL' && !it.highest_glandular })
            complete += withAllCells.size()
            directory = previous
        }
        assertTrue(complete > 0)
    }

    @Test void comparesBothLinesAndBreaksTiesWithTheOriginatingClass() {
        def export = { String main, String inside, ClassMap map = ClassCatalog.BETHESDA_GLANDULAR ->
            def folder = new File(directory, "${map.id}-${main}-${inside}"); folder.mkdir()
            new ExportEngine().run(context([]), [shape(1000, 1000, 64, 64, main), shape(1020, 1020, 10, 10, inside)],
                    bethesda6(outputDirectory: folder, classMap: map), {}, {false}, new Random(7))
            DatasetRecords.patches(folder).rows.find { it.x == '1000' && it.y == '1000' }
        }
        [['LSIL', 'AIS', 'AIS'], ['AIS', 'LSIL', 'AIS'], ['SCC', 'AGC-NOS', 'SCC'], ['AGC-NOS', 'SCC', 'SCC'],
         ['HSIL', 'AIS', 'HSIL'], ['AIS', 'HSIL', 'AIS']].each { main, inside, expected ->
            def row = export(main, inside)
            assertEquals(expected, row.class)
            assertEquals([main, inside].find { it in ClassCatalog.SQUAMOUS_LESIONS }, row.highest_squamous)
            assertEquals([main, inside].find { it in ClassCatalog.GLANDULAR_LESIONS }, row.highest_glandular)
        }
        assertEquals('Positive', export('ADC', 'NILM', ClassCatalog.SCREENING).class)
        assertEquals('ADC-NOS', export('ADC', 'NILM', ClassCatalog.BETHESDA_EXTENDED).class)
    }

    @Test void namesPatchesWithAndWithoutIdentity() {
        ['one.svs': 'one', 'two.ndpi': 'two', 'three.ome.tif': 'three'].each { wsi, id ->
            new ExportEngine().run(context([], wsi), [shape(1000, 1000, 64, 64, 'HSIL')], bethesda6(), {})
            assertTrue(new File(directory, "HSIL/${id}/images/${id}_HSIL_x1000_y1000.jpg").isFile())
        }
        def identity = new SlideIdentity(site: 'A', patient: '02', slide: '2', scanner: 'GT450')
        new ExportEngine().run(context([], 'original name.svs'), [shape(1000, 1000, 64, 64, 'HSIL')], bethesda6(identity: identity), {})
        def row = patchRows().find { it.slide_id == 'A02-2-GT450' }
        assertEquals([image: 'HSIL/A02-2-GT450/images/A02-2-GT450_HSIL_x1000_y1000.jpg', label: 'HSIL/A02-2-GT450/labels/A02-2-GT450_HSIL_x1000_y1000.txt',
                      class: 'HSIL', highest_squamous: 'HSIL', highest_glandular: '', classes: 'HSIL:1', site: 'A', patient: '02', slide: '2',
                      scanner: 'GT450', slide_id: 'A02-2-GT450', x: '1000', y: '1000', patch_size: '64', magnification: ''], row)
        assertFalse(new File(directory, 'patches.csv').text.contains('original name'))
        assertTrue(new File(directory, '_records/slides.csv').text.contains('A02-2-GT450,original name.svs,A,02,2,GT450'))
        assertTrue(new File(directory, '_records/A02-2-GT450_processed_annotations.txt').isFile())
        // Project classes: the folder of the originating class, also in the name.
        def folder = new File(directory, 'project'); folder.mkdir()
        new ExportEngine().run(context([]), [shape(1000, 1000, 64, 64, 'Grade_2 tumor'), shape(1010, 1010, 9, 9, 'HSIL')],
                new ExportConfig(outputDirectory: folder, patchSize: 64, previewsEnabled: false), {})
        row = DatasetRecords.patches(folder).rows.find { it.x == '1000' }
        assertEquals('Grade_2 tumor--0/sample/images/sample_Grade-2-tumor--0_x1000_y1000.jpg', row.image)
        assertEquals(['Grade_2 tumor', '', 'Grade_2 tumor:1;HSIL:1'], [row.class, row.highest_squamous, row.classes])
    }

    @Test void stopsOnConflictingIdentitiesBeforeWritingPatches() {
        def codes = { String site, String patient, String slide = '' -> new SlideIdentity(site: site, patient: patient, slide: slide) }
        def export = { String wsi, SlideIdentity identity, List requests = [] ->
            new ExportEngine().run(context(requests, wsi), [annotation(300)], bethesda6(identity: identity), {})
        }
        export('first.svs', codes('A', '02'))
        def before = files('images')
        def stops = { String wsi, SlideIdentity identity, String text ->
            def requests = []
            def error = assertThrows(IllegalArgumentException) { export(wsi, identity, requests) }
            assertTrue(error.message.contains(text), error.message)
            assertTrue(requests.isEmpty())
            assertEquals(before, files('images'))
        }
        stops('second.svs', codes('A', '02'), 'different Slide number')
        stops('second.svs', codes('a', '02'), 'different Slide number')
        stops('first.svs', codes('A', '02', '2'), 'already exported to this dataset as A02')
        stops('first.svs', new SlideIdentity(), 'already exported to this dataset as A02')
        stops('second.svs', codes('A', '2'), 'already has this patient as 02')
        stops('A02.svs', new SlideIdentity(), 'Enter Site, Patient and Slide')
        export('second.svs', codes('A', '02', '2'))
        export('third.svs', codes('B', '2'))
        assertEquals(['A02', 'A02-2', 'B2'], DatasetRecords.slides(directory).rows*.slide_id)
        assertEquals(3, files('images').size())
    }

    @Test void keepsOneRowPerImageAfterRepeatingRebuildingAndCancelling() {
        def cells = (0..5).collect { shape(1000 + 1000 * it, 1000, 20, 20, it % 2 ? 'HSIL' : 'NILM') }
        def engine = new ExportEngine()
        def run = { ExportConfig config, int patchesBeforeCancel = 99 ->
            int saved = 0
            engine.run(context([]), cells, config, { if (it.contains('patch saved')) saved++ }, { saved >= patchesBeforeCancel }, new Random(7))
        }
        assertThrows(java.util.concurrent.CancellationException) { run(bethesda6(previewsEnabled: true), 2) }
        assertEquals(2, patchRows().size())
        assertConsistentDataset(ClassCatalog.BETHESDA_6, true)
        run(bethesda6(previewsEnabled: true))
        assertEquals(6, patchRows().size())
        run(bethesda6(previewsEnabled: true))
        assertEquals(6, patchRows().size())
        // A cancelled rebuild continues with the pending annotations instead of treating all as processed.
        assertThrows(java.util.concurrent.CancellationException) { run(bethesda6(patchSize: 128, previewsEnabled: true), 2) }
        run(bethesda6(patchSize: 128, previewsEnabled: true))
        assertEquals([6, 6], ['64', '128'].collect { size -> patchRows().count { it.patch_size == size } })
        assertConsistentDataset(ClassCatalog.BETHESDA_6, true)
    }

    @Test void aPatchSavedAgainReplacesItsRowEvenIfItsClassChanged() {
        def main = shape(1000, 1000, 64, 64, 'NILM')
        def engine = new ExportEngine()
        def run = { List annotations, int size = 64 -> engine.run(context([]), annotations, bethesda6(patchSize: size, previewsEnabled: true), {}, {false}, new Random(7)) }
        run([main])
        assertEquals(['NILM'], patchRows()*.class)
        // The second annotation originates a patch at the same position, now with a lesion.
        run([main, shape(1000, 1000, 64, 64, 'HSIL')])
        assertEquals(['HSIL/sample/images/sample_HSIL_x1000_y1000.jpg'], files('images'))
        assertConsistentDataset(ClassCatalog.BETHESDA_6, true)
    }

    @Test void skipsPatchesThatShowAnOmittedAbnormalCellAndRetriesThem() {
        def main = shape(1000, 1000, 64, 64, 'HSIL'); def agc = shape(1010, 1010, 10, 10, 'AGC-NOS')
        def other = shape(3000, 3000, 64, 64, 'LSIL'); def endometrial = shape(3010, 3010, 10, 10, 'Endometrial')
        def messages = []; def engine = new ExportEngine()
        def result = engine.run(context([]), [main, agc, other, endometrial], bethesda6(), { messages << it.toString() })
        assertEquals([1, 1, 1], [result.skippedAbnormal, result.grouped, result.patchesWithOmitted])
        assertEquals(['LSIL'], patchRows()*.class)
        assertTrue(messages.any { it.contains('Skipped 1 patch(es)') })
        assertEquals([other.getID().toString()], new File(directory, '_records/sample_processed_annotations.txt').readLines())
        // A cell cut below the threshold does not count as visible.
        result = engine.run(context([]), [main, shape(1060, 1010, 10, 10, 'AGC-NOS'), other, endometrial], bethesda6(), {})
        assertEquals([0, 1], [result.skippedAbnormal, result.grouped])
        assertEquals(['LSIL', 'HSIL'], patchRows()*.class)
    }

    @Test void exportsCellsAtTheCornersAndEdgesInsideTheSlide() {
        int width = 3000, height = 2200
        // Four corners, four edges, a pair in a corner and two cells that cross the edge of the slide.
        def cells = [shape(0, 0, 30, 30, 'NILM'), shape(width - 30, 0, 30, 30, 'HSIL'), shape(0, height - 30, 30, 30, 'LSIL'),
                     shape(width - 30.5, height - 30.5, 30.5, 30.5, 'SCC'), shape(1500, 0, 30, 30, 'NILM'), shape(1500, height - 30, 30, 30, 'NILM'),
                     shape(0, 1100, 30, 30, 'NILM'), shape(width - 30, 1100, 30, 30, 'NILM'), shape(40, 0, 30, 30, 'NILM'),
                     shape(-10, 700, 30, 30, 'ASC-US'), shape(width - 10, 1600, 30, 30, 'ASC-H')]
        // The largest patch is as high as the slide. It is slow to write, so it uses fewer seeds.
        [256: 20, 640: 20, 2200: 2].each { size, seeds ->
            seeds.times { seed ->
                def folder = new File(directory, "${size}-${seed}"); folder.mkdir()
                def requests = []; def messages = []
                def result = new ExportEngine().run(context(requests, 'sample.svs', width, height), cells,
                        bethesda6(outputDirectory: folder, patchSize: size), { messages << it.toString() }, {false}, new Random(seed))
                assertFalse(messages.any { it.contains('❌') })
                def rows = DatasetRecords.patches(folder).rows
                assertEquals(result.individual + result.grouped, requests.size())
                assertEquals(cells*.getID()*.toString() as Set, new File(folder, '_records/sample_processed_annotations.txt').readLines() as Set)
                requests.each { assertTrue(it.x >= 0 && it.y >= 0 && it.x + size <= width && it.y + size <= height) }
                assertEquals(requests.collect { [it.x, it.y] } as Set, rows.collect { [it.x as int, it.y as int] } as Set)
                rows.each { row ->
                    new File(folder, row.label).readLines().each { line ->
                        def (cx, cy, w, h) = line.split(' ').drop(1)*.toDouble()
                        [cx - w / 2, cx + w / 2, cy - h / 2, cy + h / 2].each { assertTrue(it >= -1e-9 && it <= 1 + 1e-9, "${row.image}: ${line}") }
                        assertTrue(w > 0 && h > 0)
                    }
                }
            }
        }
    }

    @Test void clipsAnnotationsToTheSlideAndOmitsThoseOutside() {
        def requests = []; def messages = []
        // The patch covers the whole slide, so positions are fixed.
        def result = new ExportEngine().run(context(requests, 'sample.svs', 100, 100),
                [shape(-10, 20, 30, 20, 'HSIL'), shape(500, 500, 20, 20, 'LSIL')], bethesda6(patchSize: 100), { messages << it.toString() })
        assertEquals([1, 1], [result.grouped, result.outside])
        assertTrue(messages.any { it.contains('Omitted 1 annotation(s) outside the slide') })
        assertBox([4, 0, 20, 20, 20], exportedBoxes('HSIL', requests[0], 100)[0])
        assertEquals(0, result.cutBoxes)
        assertThrows(IllegalArgumentException) {
            new ExportEngine().run(context([], 'sample.svs', 100, 100), [shape(500, 500, 20, 20, 'LSIL')], bethesda6(), {})
        }
    }

    @Test void stopsWhenTheSlideIsSmallerThanThePatch() {
        [[63, 1000], [1000, 63]].each { width, height ->
            def requests = []
            def error = assertThrows(IllegalArgumentException) {
                new ExportEngine().run(context(requests, 'sample.svs', width, height), [shape(10, 10, 20, 20, 'HSIL')], bethesda6(), {})
            }
            assertTrue(error.message.contains('Choose a smaller patch size'))
            assertTrue(requests.isEmpty())
            assertEquals(0, directory.list().length)
        }
    }

    @Test void anExportWithoutPatchesDoesNotReserveTheIdentity() {
        def cells = [shape(1000, 1000, 64, 64, 'HSIL'), shape(1010, 1010, 10, 10, 'AIS')]
        new ExportEngine().run(context([]), cells, bethesda6(), {})
        assertFalse(new File(directory, '_records/slides.csv').exists())
        assertFalse(new File(directory, 'patches.csv').exists())
        new ExportEngine().run(context([]), cells.take(1), bethesda6(identity: new SlideIdentity(site: 'A', patient: '1')), {})
        assertEquals(['A1'], patchRows()*.slide_id)
    }

    @Test void aFailedImageLeavesNoFilesAndStaysPending() {
        def image = context([]); def working = image.getServer().readRegion
        image.getServer().readRegion = { request -> throw new IOException('disk error') }
        def cell = shape(1000, 1000, 64, 64, 'HSIL'); def messages = []
        assertEquals(0, new ExportEngine().run(image, [cell], bethesda6(), { messages << it.toString() }).grouped)
        assertTrue(messages.any { it.contains('disk error') })
        assertEquals([[], []], [files('images'), files('labels')])
        image.getServer().readRegion = working
        assertEquals(1, new ExportEngine().run(image, [cell], bethesda6(), {}).grouped)
        assertEquals(['sample_config.properties', 'sample_processed_annotations.txt', 'slides.csv'], new File(directory, '_records').list().toList().sort())
    }

    @Test void writesClassFilesForEveryMap() {
        ClassCatalog.ALL.each { map ->
            def folder = new File(directory, map.id); folder.mkdir()
            new File(folder, '.DS_Store').text = 'system file'
            def config = new ExportConfig(outputDirectory: folder, patchSize: 128, previewsEnabled: false, classMap: map)
            2.times { new ExportEngine().run(context([]), [annotation(300, 100, 20, 'HSIL')], config, {}) }
            def lines = new File(folder, 'classes.properties').readLines().findAll { !it.startsWith('#') }
            assertEquals(map.ids.collect { name, id -> "${id}=${name}".toString() }, lines)
            def names = new File(folder, 'data.yaml').readLines().dropWhile { it != 'names:' }.drop(1)
            assertEquals(map.ids.collect { name, id -> "  ${id}: \"${name}\"".toString() }, names)
            def marker = new Properties()
            new File(folder, 'savia-map.properties').withReader { marker.load(it) }
            assertEquals(['map.id': map.id, 'map.version': '1'], marker)
        }
    }

    @Test void keepsEditedYamlWhenProjectClassesGrow() {
        def yaml = new File(directory, 'data.yaml'); def messages = []
        def export = { List<String> names -> DatasetClasses.prepare(
                new ExportConfig(outputDirectory: directory, projectClassNames: names), names, { messages << it }) }
        assertEquals([A: 0], export(['A']))
        assertEquals([A: 0, 'B "x"': 1], export(['B "x"']))
        assertTrue(yaml.text.endsWith('  0: "A"\n  1: "B \\"x\\""\n'))
        yaml.text = 'train: images/train\n' + yaml.text
        def edited = yaml.text
        assertEquals([A: 0, 'B "x"': 1, C: 2], export(['C']))
        assertEquals(edited, yaml.text)
        assertEquals(1, messages.size())
    }

    @Test void stopsWhenTheFolderBelongsToAnotherMapOrDevelopmentVersion() {
        def run = { File folder, ClassMap map ->
            def requests = []
            def files = { folder.list().toList().sort() }
            def before = files()
            def error = assertThrows(IllegalArgumentException) {
                new ExportEngine().run(context(requests), [annotation(300, 100, 20, 'HSIL')],
                        new ExportConfig(outputDirectory: folder, classMap: map, projectClassNames: ['HSIL']), {})
            }
            assertTrue(requests.isEmpty())
            assertEquals(before, files())
            error.message
        }
        // v0.4.0 and earlier: preset mode left only _registros, project mode also left classes.properties.
        def preset = new File(directory, 'preset'); new File(preset, '_registros').mkdirs()
        def project = new File(directory, 'project'); new File(project, '_registros').mkdirs()
        new File(project, 'classes.properties').text = '0=HSIL\n'
        [preset, project].each { folder ->
            (ClassCatalog.ALL + [null]).each { assertTrue(run(folder, it).contains('development version')) }
        }
        def current = new File(directory, 'current'); current.mkdir()
        new ExportEngine().run(context([]), [annotation(300, 100, 20, 'HSIL')],
                new ExportConfig(outputDirectory: current, classMap: ClassCatalog.BETHESDA_6), {})
        [ClassCatalog.SCREENING, ClassCatalog.BETHESDA_GLANDULAR, ClassCatalog.BETHESDA_EXTENDED, null].each {
            assertTrue(run(current, it).contains('another class map'))
        }
        def marker = new File(current, 'savia-map.properties'); def text = marker.text
        marker.text = text.replace('map.version=1', 'map.version=2')
        assertTrue(run(current, ClassCatalog.BETHESDA_6).contains('another class map'))
        marker.text = text
        new File(current, 'classes.properties').text = '0=HSIL\n'
        assertTrue(run(current, ClassCatalog.BETHESDA_6).contains('does not match'))
    }

    @Test void doesNotClaimTheFolderWhenNoAnnotationBelongsToTheMap() {
        def messages = []
        assertThrows(IllegalArgumentException) {
            new ExportEngine().run(context([]), [annotation(300, 100, 20, 'AIS')],
                    new ExportConfig(outputDirectory: directory, classMap: ClassCatalog.BETHESDA_6), { messages << it.toString() })
        }
        assertTrue(messages.any { it.contains('AIS: 1') })
        assertEquals(0, directory.list().length)
    }

    @Test void matchesOriginalScriptWithControlledRandomness() {
        def referenceDir = new File(directory, 'reference'); referenceDir.mkdir()
        def extensionDir = new File(directory, 'extension'); extensionDir.mkdir()
        // Away from the edges, because the original script does not keep its patches inside the slide.
        def annotations = [annotation(3000, 3000), annotation(3030, 3000), annotation(3300, 3000, 20, 'HSIL')]
        def requestsOriginal = []; def requestsExtension = []
        def script = getClass().getResource('/reference/original.groovy').text
        // Only the test's in-memory copy is adapted: file and record names, paths, seed and external side effects.
        // The annotations are far enough apart that no patch shows a neighbor, which the original does not label.
        script = script.replace('"${imageName}_x${fx}_y${fy}.jpg"', '"${imageName}_${clase}_x${fx}_y${fy}.jpg"')
        script = script.replace('_registros', '_records').replace('_anotaciones_procesadas', '_processed_annotations')
        script = script.replaceAll('(?m)^def baseDatasetDir = .*$', 'def baseDatasetDir = testOutput')
        script = script.replace('int patchSize = 640', 'int patchSize = 128')
        script = script.replace('int agrupacionMaxDist = 400', 'int agrupacionMaxDist = 80')
        script = script.replace('Random rand = new Random()', 'Random rand = new Random(7)')
        script = script.replaceAll('(?m)^\\s*"(?:chgrp|chmod) .*?execute\\(\\)\\.waitFor\\(\\)\\s*$', '')
        script = script.replaceAll('(?s)def val = \\[pythonExecutable.*?if \\(error\\) println\\("🚨 STDERROR:.*?\\)', '')
        def binding = new Binding([
            testOutput: referenceDir.path,
            getCurrentImageData: { -> context(requestsOriginal) },
            getAnnotationObjects: { -> annotations },
            buildFilePath: { Object... parts -> ExportEngine.buildFilePath(*parts) },
            mkdirs: { path -> ExportEngine.mkdirs(path) },
            out: new PrintWriter(new StringWriter())
        ])
        new GroovyShell(getClass().classLoader, binding).evaluate(script)
        new ExportEngine().run(context(requestsExtension), annotations,
            new ExportConfig(outputDirectory: extensionDir, patchSize: 128, previewsEnabled: false, classMap: ClassCatalog.BETHESDA_6),
            {}, {false}, new Random(7))
        assertEquals(requestsOriginal.collect { [it.x,it.y,it.width,it.height] }, requestsExtension.collect { [it.x,it.y,it.width,it.height] })
        def expected = [:]; def actual = [:]
        referenceDir.eachFileRecurse { if (it.isFile() && !it.name.endsWith('.properties')) expected[referenceDir.toPath().relativize(it.toPath()).toString()] = it.bytes.toList() }
        extensionDir.eachFileRecurse { if (it.isFile() && !it.name.endsWith('.properties') && !(it.name in ['data.yaml', 'patches.csv', 'slides.csv'])) actual[extensionDir.toPath().relativize(it.toPath()).toString()] = it.bytes.toList() }
        assertEquals(expected, actual)
    }

    /** Colors around the left side of the only box in the only preview of a folder. Its position is rounded to a pixel. */
    List<Color> previewColors(File folder) {
        def found = []; folder.eachFileRecurse { if (it.isFile() && it.parentFile.name == 'previews') found << it }
        assertEquals(1, found.size())
        def request = DatasetRecords.patches(folder).rows[0]
        def image = javax.imageio.ImageIO.read(found[0])
        (-2..1).collect { 1000 + it - (request.x as int) }.findAll { it >= 0 }.collect { new Color(image.getRGB(it, 1050 - (request.y as int))) }
    }
    @Test void previewsUseTheColorOfTheQuPathClassList() {
        PathClass.fromString('Preview class').setColor(0x3060c0)
        def cases = [
            // The list decides, also for project classes. Without it, the color of the annotations, and then the map.
            [null, 'Preview class', ['Preview class': 0x20a020], 0x20a020],
            [null, 'Preview class', ['Preview class': 0], 0],  // black, on an image that is not
            [null, 'Preview class', [:], 0x3060c0],
            [ClassCatalog.SCREENING, 'SCC', [Positive: 0xc02020, SCC: 0x2020c0], 0xc02020],
            [ClassCatalog.SCREENING, 'SCC', [:], ClassImporter.colorOf('Positive')]]
        cases.eachWithIndex { values, index ->
            def (map, name, colors, expected) = values
            def folder = new File(directory, "case${index}"); folder.mkdir()
            def image = context([])
            image.getServer().readRegion = { request ->
                def region = new BufferedImage(request.width, request.height, BufferedImage.TYPE_INT_RGB)
                region.createGraphics().with { color = Color.LIGHT_GRAY; fillRect(0, 0, region.width, region.height); dispose() }
                region
            }
            new ExportEngine().run(image, [shape(1000, 1000, 100, 100, name)],
                    new ExportConfig(outputDirectory: folder, patchSize: 400, classMap: map, classColors: colors), {})
            assertTrue(previewColors(folder).any { PreviewRendererTest.distance(it, new Color(expected)) < 20 }, "case ${index}: ${previewColors(folder)}")
        }
    }

    @Test void generatesPreviewImagesWithoutPythonForGroupedAndFallbackPatches() {
        def requests = []
        def config = new ExportConfig(outputDirectory: directory, patchSize: 128, classMap: ClassCatalog.BETHESDA_6)
        config.validate()
        def annotations = [annotation(300), annotation(330), annotation(500, 100, 20, 'HSIL')]
        new ExportEngine().run(context(requests), annotations, config, {}, {false}, new Random(7))
        def previewImages = []
        directory.eachFileRecurse { if (it.isFile() && it.parentFile.name == 'previews') previewImages.add(it) }
        assertEquals(2, previewImages.size())
        previewImages.each { assertNotNull(javax.imageio.ImageIO.read(it)) }
        def second = new File(directory, 'fallback'); second.mkdir()
        config.outputDirectory = second; config.patchSize = 64
        new ExportEngine().run(context([]), [annotation(300, 100, 40), annotation(330, 100, 40)], config, {}, {false}, new Random(7))
        assertEquals(2, new File(second, 'NILM/sample/previews').listFiles().length)
    }
}
