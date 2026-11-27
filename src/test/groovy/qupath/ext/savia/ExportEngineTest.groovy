package qupath.ext.savia

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import qupath.lib.objects.PathObjects
import qupath.lib.objects.classes.PathClass
import qupath.lib.roi.ROIs
import qupath.lib.regions.ImagePlane
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class ExportEngineTest {
    @TempDir File directory
    def annotation(double x, double y = 100, double width = 20, String name = 'BS_UNC') {
        PathObjects.createAnnotationObject(ROIs.createRectangleROI(x, y, width, 20, ImagePlane.getDefaultPlane()), PathClass.fromString(name))
    }
    @Test void groupingIsSeedBasedAndClassSpecific() {
        def a = annotation(100); def b = annotation(150); def c = annotation(200)
        def other = annotation(100, 100, 20, 'PBS_UNC')
        assertEquals([[a,b],[c],[other]], ExportEngine.agruparAnotaciones([a,b,c,other], 50))
        assertEquals([[b,a,c],[other]], ExportEngine.agruparAnotaciones([b,a,c,other], 50))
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
    def context(List requests, String imageName = 'sample.svs') {
        def server = new Expando()
        server.getMetadata = { -> new Expando(getName: { -> imageName }) }
        server.getPath = { -> 'synthetic' }
        server.readRegion = { request ->
            requests.add(request)
            new BufferedImage(request.width, request.height, BufferedImage.TYPE_INT_RGB)
        }
        new Expando(getServer: { -> server })
    }
    @Test void exportsYoloAndSkipsProcessedIdsThenRebuildsForNewSize() {
        def requests = []
        def image = context(requests)
        def a = annotation(300); def b = annotation(330)
        def config = new ExportConfig(outputDirectory: directory, patchSize: 128, validationEnabled: false)
        def engine = new ExportEngine()
        def result = engine.run(image, [a,b], config, {}, {false}, new Random(7))
        assertEquals(1, result.grouped)
        assertEquals(1, requests.size())
        def request = requests[0]
        assertEquals(128, request.width)
        def labels = new File(directory, 'BS_UNC/sample/labels').listFiles().first().readLines()
        assertEquals(2, labels.size())
        [a,b].eachWithIndex { object, index ->
            def values = labels[index].split(' ')
            assertEquals('0', values[0])
            assertEquals((object.ROI.boundsX - request.x + 10)/128, values[1].toDouble(), 1e-12)
            assertEquals((object.ROI.boundsY - request.y + 10)/128, values[2].toDouble(), 1e-12)
            assertEquals(20/128d, values[3].toDouble(), 1e-12)
        }
        assertTrue(new File(directory, 'BS_UNC/sample/images').listFiles().first().length() > 0)
        engine.run(image, [a,b], config, {}, {false}, new Random(7))
        assertEquals(1, requests.size())
        config.patchSize = 256
        engine.run(image, [a,b], config, {}, {false}, new Random(7))
        assertEquals(2, requests.size())
        assertEquals(256, requests.last().width)
    }
    @Test void oversizedGroupsFallBackAndOversizedAnnotationsAreSkipped() {
        def requests = []
        def config = new ExportConfig(outputDirectory: directory, patchSize: 64, validationEnabled: false)
        def result = new ExportEngine().run(context(requests), [annotation(200, 100, 40), annotation(230, 100, 40), annotation(600, 100, 100)], config, {}, {false}, new Random(7))
        assertEquals(2, result.individual)
        assertEquals(0, result.grouped)
        assertEquals(2, requests.size())
    }
    @Test void invalidConfigurationAndCancellationStopBeforeImageExport() {
        def config = new ExportConfig(outputDirectory: directory, patchSize: 0, validationEnabled: false)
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
        assertTrue(messages.any { it.contains('1 anotación(es) sin clase') })
        assertTrue(new File(directory, 'Tumor--1/sample/validation').listFiles().first().length() > 0)
        assertTrue(new File(directory, 'Tumor--1/sample/labels').listFiles().first().text.startsWith('1 '))

        config.projectClassNames = ['Tumor']
        engine.run(context(requests, 'second.svs'), [annotation(300, 100, 20, 'Tumor'),
                annotation(500, 100, 20, 'Adenóma: Grado II')], config, {})
        assertTrue(new File(directory, 'Tumor--1/second/labels').listFiles().first().text.startsWith('1 '))
        assertTrue(new File(directory, 'Adenóma- Grado II--2/second/labels').listFiles().first().text.startsWith('2 '))
        def names = new Properties()
        new File(directory, DatasetClasses.MAP_FILENAME).withReader('UTF-8') { names.load(it) }
        assertEquals(['0': 'Estroma', '1': 'Tumor', '2': 'Adenóma: Grado II'], names)
        assertEquals(3, requests.size())
        assertThrows(IllegalArgumentException) {
            engine.run(context(requests), [annotation(300)], new ExportConfig(outputDirectory: directory), {})
        }
    }

    @Test void projectFolderNamesHandleSeparatorsAndKeepExistingFolders() {
        assertEquals('Tumor-Estroma--1', DatasetClasses.folderName(directory, 'Tumor/Estroma', 1))
        assertEquals('Tumor-Estroma--2', DatasetClasses.folderName(directory, 'Tumor:Estroma', 2))
        assertEquals('clase--3', DatasetClasses.folderName(directory, '../', 3))
        new File(directory, 'class-1').mkdir()
        assertEquals('class-1', DatasetClasses.folderName(directory, 'Tumor/Estroma', 1))
    }

    @Test void rejectsProjectClassesWhenExistingDatasetHasNoClassMap() {
        def requests = []
        new File(directory, '_registros').mkdir()
        def config = new ExportConfig(outputDirectory: directory, projectClassNames: ['Tumor'])
        assertThrows(IllegalArgumentException) {
            new ExportEngine().run(context(requests), [annotation(300, 100, 20, 'Tumor')], config, {})
        }
        assertFalse(new File(directory, DatasetClasses.MAP_FILENAME).exists())
        assertTrue(requests.isEmpty())
    }

    @Test void matchesOriginalScriptWithControlledRandomness() {
        def referenceDir = new File(directory, 'reference'); referenceDir.mkdir()
        def extensionDir = new File(directory, 'extension'); extensionDir.mkdir()
        def annotations = [annotation(300), annotation(330), annotation(600, 100, 20, 'PBS_UNC')]
        def requestsOriginal = []; def requestsExtension = []
        def script = getClass().getResource('/reference/original.groovy').text
        // Only the test's in-memory copy is adapted: paths, seed and external side effects.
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
            new ExportConfig(outputDirectory: extensionDir, patchSize: 128, validationEnabled: false),
            {}, {false}, new Random(7))
        assertEquals(requestsOriginal.collect { [it.x,it.y,it.width,it.height] }, requestsExtension.collect { [it.x,it.y,it.width,it.height] })
        def expected = [:]; def actual = [:]
        referenceDir.eachFileRecurse { if (it.isFile() && !it.name.endsWith('.properties')) expected[referenceDir.toPath().relativize(it.toPath()).toString()] = it.bytes.toList() }
        extensionDir.eachFileRecurse { if (it.isFile() && !it.name.endsWith('.properties')) actual[extensionDir.toPath().relativize(it.toPath()).toString()] = it.bytes.toList() }
        assertEquals(expected, actual)
    }

    @Test void generatesValidationImagesWithoutPythonForGroupedAndFallbackPatches() {
        def requests = []
        def config = new ExportConfig(outputDirectory: directory, patchSize: 128)
        config.validate()
        def annotations = [annotation(300), annotation(330), annotation(500, 100, 20, 'PBS_UNC')]
        new ExportEngine().run(context(requests), annotations, config, {}, {false}, new Random(7))
        def validationImages = []
        directory.eachFileRecurse { if (it.isFile() && it.parentFile.name == 'validation') validationImages.add(it) }
        assertEquals(2, validationImages.size())
        validationImages.each { assertNotNull(javax.imageio.ImageIO.read(it)) }
        def second = new File(directory, 'fallback'); second.mkdir()
        config.outputDirectory = second; config.patchSize = 64
        new ExportEngine().run(context([]), [annotation(300, 100, 40), annotation(330, 100, 40)], config, {}, {false}, new Random(7))
        assertEquals(2, new File(second, 'BS_UNC/sample/validation').listFiles().length)
    }
}
