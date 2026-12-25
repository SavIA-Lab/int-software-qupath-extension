package qupath.ext.savia

import javafx.collections.FXCollections
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import qupath.lib.images.servers.ImageServers
import qupath.lib.objects.PathObjects
import qupath.lib.objects.classes.PathClass
import qupath.lib.projects.Projects
import qupath.lib.projects.ProjectIO
import qupath.lib.regions.ImagePlane
import qupath.lib.roi.ROIs
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class ClassImporterTest {
    @TempDir File directory
    private static final List<String> DEFAULTS = ['Tumor', 'Stroma', 'Immune cells', 'Necrosis', 'Other', 'Region*', 'Ignore*', 'Positive', 'Negative']

    private createProject(String name) {
        def folder = new File(directory, name); folder.mkdir()
        Projects.createProject(folder, BufferedImage)
    }
    private static List<PathClass> withNone(List<String> names) { [PathClass.NULL_CLASS] + names.collect { PathClass.fromString(it) } }
    private static reload(project) { ProjectIO.loadProject(project.getURI(), BufferedImage) }
    private static annotation(String name) {
        PathObjects.createAnnotationObject(ROIs.createRectangleROI(5, 5, 10, 10, ImagePlane.getDefaultPlane()), name ? PathClass.fromString(name) : null)
    }

    @Test void onlyNoneAndTheClassesOfTheMapRemainInOrderAfterReopening() {
        ClassCatalog.ALL.each { map ->
            def project = createProject(map.id)
            def available = FXCollections.observableArrayList(withNone(DEFAULTS + ['My class']))
            project.setPathClasses(available)
            def removed = ClassImporter.setClasses(project, available, map)
            assertEquals((DEFAULTS + ['My class']).findAll { !map.classNames.contains(it) }, removed)
            assertEquals(withNone(map.classNames), new ArrayList(available))
            // QuPath does not store None; it adds it when the project is opened.
            assertEquals(map.classNames, reload(project).getPathClasses()*.toString())
            assertEquals([], ClassImporter.setClasses(project, available, map))
            assertEquals(withNone(map.classNames), new ArrayList(available))
        }
    }

    @Test void replacesTheClassesOfAnotherMap() {
        def project = createProject('maps')
        def available = FXCollections.observableArrayList(withNone([]))
        (ClassCatalog.ALL + ClassCatalog.ALL.reverse()).each { map ->
            ClassImporter.setClasses(project, available, map)
            assertEquals(withNone(map.classNames), new ArrayList(available))
            assertEquals(map.classNames, reload(project).getPathClasses()*.toString())
        }
    }

    @Test void replacesAListOfTheSameSizeOrInAnotherOrder() {
        def map = ClassCatalog.SCREENING
        [same: ['A', 'B', 'C'], order: map.classNames.reverse()].each { name, before ->
            def project = createProject(name)
            def available = FXCollections.observableArrayList(withNone(before))
            project.setPathClasses(available)
            ClassImporter.setClasses(project, available, map)
            assertEquals(map.classNames, project.getPathClasses().drop(1)*.toString())
            assertEquals(map.classNames, reload(project).getPathClasses()*.toString())
        }
    }

    @Test void usesTheColorsOfTheMapAndSavesThem() {
        def project = createProject('colors')
        PathClass.fromString('HSIL').setColor(0x123456)
        ClassCatalog.ALL.each { map ->
            ClassImporter.setClasses(project, FXCollections.observableArrayList(), map)
            def expected = map.classNames.collect { ClassImporter.colorOf(it) }
            assertEquals(expected.size(), expected.toUnique().size())
            def text = new File(directory, 'colors/classifiers/classes.json').text
            def saved = com.google.gson.JsonParser.parseString(text).asJsonObject.getAsJsonArray('pathClasses').toList()*.asJsonObject
            assertEquals(map.classNames, saved.collect { it.get('name').asString })
            assertEquals(expected, saved.collect { it.get('color').asInt & 0xffffff })
        }
    }

    @Test void withoutAMapOrProjectNothingChanges() {
        def project = createProject('own')
        def before = withNone(['Tumor', 'My class'])
        def available = FXCollections.observableArrayList(before)
        project.setPathClasses(available); project.syncChanges()
        // A null map means that the project classes are selected.
        assertThrows(IllegalArgumentException) { ClassImporter.setClasses(project, available, null) }
        assertThrows(IllegalArgumentException) { ClassImporter.setClasses(null, available, ClassCatalog.SCREENING) }
        assertEquals(before, new ArrayList(available))
        assertEquals(['Tumor', 'My class'], reload(project).getPathClasses()*.toString())
    }

    @Test void reportsAnnotationsOutsideTheMapInAllImagesWithoutChangingThem() {
        def project = createProject('annotations')
        def png = new File(directory, 'image.png')
        javax.imageio.ImageIO.write(new BufferedImage(50, 50, BufferedImage.TYPE_INT_RGB), 'png', png)
        def entries = (0..2).collect { project.addImage(ImageServers.buildServer(png.path).builder) }
        def names = [['HSIL', 'HSIL', 'My class', 'Positive', null], ['HSIL', 'Negative']]
        names.eachWithIndex { classes, index ->
            def data = entries[index].readImageData()
            data.hierarchy.addObjects(classes.collect { annotation(it) })
            entries[index].saveImageData(data)
        }
        project.syncChanges()
        def files = { entries.take(2).collect { new File(it.entryPath.toFile(), 'data.qpdata').bytes.encodeHex().toString() } }
        def before = files()
        // The unsaved annotations of an open image replace the saved ones.
        def open = [(entries[1].getID()): [annotation('LSIL')]]
        def map = ClassCatalog.SCREENING
        ClassImporter.setClasses(project, FXCollections.observableArrayList(), map)
        def lines = ClassImporter.reportOutside(project, open, map)
        assertEquals(['  • HSIL: 2 annotation(s) in 1 image(s), exported as Positive with this map',
                      '  • LSIL: 1 annotation(s) in 1 image(s), exported as Positive with this map',
                      '  • My class: 1 annotation(s) in 1 image(s), not exported with this map'], lines.drop(1))
        assertEquals('  • HSIL: 3 annotation(s) in 2 image(s), exported as Positive with this map',
                ClassImporter.reportOutside(project, [:], map)[1])
        assertEquals([annotation('LSIL').pathClass], open.values()[0]*.pathClass)
        assertEquals(before, files())
        assertEquals(names[0].findAll().sort(), entries[0].readHierarchy().annotationObjects*.pathClass.findAll()*.toString().sort())
        assertEquals([], ClassImporter.reportOutside(project, [(entries[0].getID()): [], (entries[1].getID()): []], map))
        // An image that cannot be read is reported and does not hide the others.
        new File(entries[0].entryPath.toFile(), 'data.qpdata').bytes = [1, 2, 3] as byte[]
        lines = ClassImporter.reportOutside(project, [:], map)
        assertTrue(lines.any { it.contains('HSIL: 1 annotation(s)') } && lines.last().contains('1 image(s) could not be read'), lines.toString())
    }
}
