package qupath.ext.savia

import java.awt.Color
import qupath.lib.objects.classes.PathClass

class ClassImporter {
    /** Preserve unrelated classes, existing instances and colors. Safe to repeat. */
    static List<PathClass> merge(Collection<PathClass> existing) {
        List<PathClass> result = new ArrayList<>(existing)
        Set<String> names = existing.findAll { it != null }.collect { it.toString() } as Set
        ClassCatalog.YOLO_IDS.each { name, id ->
            if (names.add(name)) {
                int rgb = Color.HSBtoRGB((float)(id * 0.61803398875 % 1.0), 0.65f, 0.9f) & 0xffffff
                result.add(PathClass.fromString(name, rgb))
            }
        }
        result
    }
    static Map importInto(project, List<PathClass> available) {
        if (project == null) throw new IllegalArgumentException('Abra un proyecto antes de importar las clases')
        def existing = new ArrayList<PathClass>(available)
        // Include project classes even if the visible list has not been synchronized yet.
        project.getPathClasses().each { pathClass ->
            if (!existing.contains(pathClass)) existing.add(pathClass)
        }
        def merged = merge(existing)
        int added = merged.size() - existing.size()
        int present = ClassCatalog.YOLO_IDS.size() - added
        project.setPathClasses(merged)
        project.syncChanges()
        if (available instanceof javafx.collections.ObservableList) {
            available.setAll(merged)
        } else {
            available.clear()
            available.addAll(merged)
        }
        [added: added, existing: present]
    }
}
