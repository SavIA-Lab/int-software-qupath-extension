package qupath.ext.savia

import javafx.collections.FXCollections
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import qupath.lib.objects.classes.PathClass
import qupath.lib.projects.Projects
import qupath.lib.projects.ProjectIO
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class ClassImporterTest {
    @TempDir File directory
    @Test void mergesWithoutDuplicatesOrChangingExistingColors() {
        def existing = PathClass.fromString('BS_UNC'); existing.setColor(0x123456)
        def unrelated = PathClass.fromString('Other project class')
        def merged = ClassImporter.merge([existing, unrelated])
        assertEquals(35, merged.size())
        assertSame(existing, merged.find { it.toString() == 'BS_UNC' })
        assertEquals(0x123456, existing.getColor())
        assertTrue(merged.contains(unrelated))
        assertEquals(merged, ClassImporter.merge(merged))
        assertEquals((0..33).toList(), ClassCatalog.YOLO_IDS.values().toList())
    }
    @Test void persistsClassesAndRepeatImportAddsNothing() {
        def project = Projects.createProject(directory, BufferedImage)
        def available = FXCollections.observableArrayList([PathClass.fromString('Other project class')])
        def result = ClassImporter.importInto(project, available)
        assertEquals(34, result.added)
        assertEquals(0, result.existing)
        def loaded = ProjectIO.loadProject(project.getURI(), BufferedImage)
        assertEquals(available*.toString(), loaded.getPathClasses()*.toString())
        result = ClassImporter.importInto(project, available)
        assertEquals(0, result.added)
        assertEquals(34, result.existing)
        assertEquals(35, available.size())
        assertThrows(IllegalArgumentException) { ClassImporter.importInto(null, available) }
    }

    @Test void sharedCatalogMatchesEveryOriginalYoloId() {
        def original = getClass().getResource('/reference/original.groovy').text
        def start = original.indexOf('def classMap = [')
        def end = original.indexOf('def baseDirFile =', start)
        def map = new GroovyShell().evaluate(original.substring(start, end) + '\nreturn classMap')
        assertEquals(map, ClassCatalog.YOLO_IDS)
        assertThrows(UnsupportedOperationException) { ClassCatalog.YOLO_IDS.put('new',34) }
    }
}
