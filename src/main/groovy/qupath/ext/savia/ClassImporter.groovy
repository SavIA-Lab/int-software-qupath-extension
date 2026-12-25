package qupath.ext.savia

import java.awt.Color
import qupath.lib.objects.classes.PathClass

/** Sets the class list of a QuPath project to the classes of a map. Never changes annotations. */
class ClassImporter {
    /** One palette for all maps, so a class has the same color in every map. */
    private static final List<String> PALETTE =
            (ClassCatalog.BETHESDA_EXTENDED.classNames + ClassCatalog.ALL.collectMany { it.classNames }).unique()

    static int colorOf(String name) {
        Color.HSBtoRGB((float)(PALETTE.indexOf(name) * 0.61803398875 % 1.0), 0.65f, 0.9f) & 0xffffff
    }

    /**
     * Replace the class list with "None" and the classes of the map, in its order and with its colors.
     * @return names of the classes removed from the list
     */
    static List<String> setClasses(project, List<PathClass> available, ClassMap classMap) {
        if (classMap == null) throw new IllegalArgumentException('Select a SavIA class map.')
        if (project == null) throw new IllegalArgumentException('Open a project before setting its classes.')
        def previous = (available + project.getPathClasses()).findAll { it != null }.unique()
        def classes = [PathClass.NULL_CLASS] + classMap.classNames.collect { PathClass.fromString(it) }
        classMap.classNames.each { PathClass.fromString(it).setColor(colorOf(it)) }
        // QuPath ignores a list of the same size with other classes. Going through the combined list avoids that.
        project.setPathClasses((project.getPathClasses() + classes).unique())
        project.setPathClasses(classes)
        project.syncChanges()
        if (available instanceof javafx.collections.ObservableList) {
            available.setAll(classes)
        } else {
            available.clear()
            available.addAll(classes)
        }
        previous.findAll { !classes.contains(it) }*.toString()
    }

    /** Number of annotations of each class that is not in the map's own list. Unclassified annotations are ignored. */
    static Map<String, Integer> countOutside(Collection annotations, ClassMap classMap) {
        annotations.collect { it.pathClass }
                .findAll { it != null && it != PathClass.NULL_CLASS && !classMap.ids.containsKey(it.toString()) }
                .countBy { it.toString() }
    }

    /**
     * Look in every image of the project for annotations whose class is not in the map's own list.
     * Only reads the saved data; images that are open must be given in {@code open}, with their unsaved annotations.
     * @param open annotations of the open images, by project entry ID; any other key for an image outside the project
     * @return lines for the log
     */
    static List<String> reportOutside(project, Map<String, Collection> open, ClassMap classMap) {
        Map<String, Integer> annotations = new TreeMap<>()
        Map<String, Integer> images = [:]
        int unreadable = 0
        def count = { Collection found ->
            countOutside(found, classMap).each { name, number ->
                annotations[name] = (annotations[name] ?: 0) + number
                images[name] = (images[name] ?: 0) + 1
            }
        }
        open.values().each(count)
        project.getImageList().findAll { !open.containsKey(it.getID()) }.each { entry ->
            try {
                if (entry.hasImageData()) count(entry.readHierarchy().getAnnotationObjects())
            } catch (Exception error) {
                unreadable++
                org.slf4j.LoggerFactory.getLogger(ClassImporter).warn('Could not check the annotations of an image', error)
            }
        }
        List<String> lines = []
        if (annotations) {
            lines << '⚠️ Some annotations have classes that are not in this list. They were not changed:'
            annotations.each { name, number ->
                def output = classMap.outputClass(name)
                lines << "  • ${name}: ${number} annotation(s) in ${images[name]} image(s), " +
                        (output ? "exported as ${output} with this map" : 'not exported with this map')
            }
        }
        if (unreadable) lines << "⚠️ The annotations of ${unreadable} image(s) could not be read, so they were not checked."
        lines*.toString()
    }
}
