package qupath.ext.savia

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Class files at the root of a dataset. They tie the output folder to one class map. */
class DatasetClasses {
    /** Only "id=name" entries, consecutive from 0. */
    static final String CLASSES_FILENAME = 'classes.properties'
    /** Which map the dataset uses, and its version. Datasets from development versions do not have this file. */
    static final String MAP_FILENAME = 'savia-map.properties'
    static final String YAML_FILENAME = 'data.yaml'
    static final String PROJECT_MAP_ID = 'project-classes'
    private static final Set<String> SYSTEM_FILES = ['.DS_Store', 'Thumbs.db', 'desktop.ini'] as Set

    static String folderName(String name, int id) {
        // Keep Unicode letters and numbers, and replace path separators and punctuation.
        String readable = name.replaceAll(/[^\p{L}\p{M}\p{N} _-]+/, '-').trim()
        readable = readable.take(48).replaceAll(/^[ _-]+|[ _-]+$/, '')
        return "${readable ?: 'class'}--${id}"
    }

    /** Check that the output folder belongs to the selected classes, prepare its class files and return the YOLO IDs. */
    static Map<String, Integer> prepare(ExportConfig config, Collection<String> annotationClasses, Closure log = {}) {
        Path root = config.outputDirectory.toPath()
        String mapId = config.classMap?.id ?: PROJECT_MAP_ID
        String mapVersion = (config.classMap?.version ?: 1).toString()

        boolean isNew = isEmpty(root)
        Map<String, Integer> saved = [:]
        if (!isNew) {
            checkOwner(root, mapId, mapVersion)
            saved = readClasses(root)
        }

        Map<String, Integer> ids = new LinkedHashMap<>(saved)
        if (config.classMap != null) {
            if (!isNew && saved != config.classMap.ids)
                throw new IllegalArgumentException("${CLASSES_FILENAME} does not match the ${config.classMap.displayName} map. Choose an empty folder.")
            ids = config.classMap.ids
        } else {
            def missing = new TreeSet<String>(config.projectClassNames + annotationClasses)
            missing.removeAll(ids.keySet())
            missing.each { ids[it] = ids.size() }
        }

        if (ids != saved) write(root, CLASSES_FILENAME, classesText(ids))
        def yaml = root.resolve(YAML_FILENAME)
        // Users add their own train and val paths to data.yaml, so an edited file is never replaced.
        if (!Files.exists(yaml) || (ids != saved && Files.readString(yaml) == yamlText(saved)))
            write(root, YAML_FILENAME, yamlText(ids))
        else if (ids != saved)
            log.call("⚠️ ${YAML_FILENAME} was edited, so it was not updated. Copy the new class names from ${CLASSES_FILENAME}.")
        // Written last: a folder without this file is never treated as a complete dataset.
        if (isNew) write(root, MAP_FILENAME, "# SavIA class map used by this dataset. Do not edit.\nmap.id=${mapId}\nmap.version=${mapVersion}\n")
        return ids
    }

    private static boolean isEmpty(Path root) {
        Files.list(root).withCloseable { files -> files.allMatch { SYSTEM_FILES.contains(it.fileName.toString()) } }
    }

    private static void checkOwner(Path root, String mapId, String mapVersion) {
        def file = root.resolve(MAP_FILENAME)
        if (!Files.exists(file))
            throw new IllegalArgumentException("This folder is not empty and has no ${MAP_FILENAME}. It may come from a SavIA development version, which is not compatible. Choose an empty folder.")
        def saved = readProperties(file)
        def savedId = saved.getProperty('map.id')
        def savedVersion = saved.getProperty('map.version')
        if (savedId != mapId || savedVersion != mapVersion)
            throw new IllegalArgumentException("This folder belongs to another class map (${savedId}, version ${savedVersion}). Select that map or choose an empty folder.")
    }

    private static Map<String, Integer> readClasses(Path root) {
        def file = root.resolve(CLASSES_FILENAME)
        if (!Files.exists(file))
            throw new IllegalArgumentException("${CLASSES_FILENAME} is missing from this dataset. Restore it or choose an empty folder.")
        def entries = readProperties(file)
        // One property per numeric ID keeps names with spaces and hierarchy separators intact.
        Map<String, Integer> ids = [:]
        for (int id = 0; id < entries.size(); id++) {
            String name = entries.getProperty(id.toString())
            if (!name?.trim() || ids.containsKey(name))
                throw new IllegalArgumentException("${CLASSES_FILENAME} contains duplicate names or invalid IDs.")
            ids[name] = id
        }
        return ids
    }

    private static Properties readProperties(Path file) {
        def entries = new Properties()
        Files.newBufferedReader(file, StandardCharsets.UTF_8).withCloseable { entries.load(it) }
        return entries
    }

    private static String classesText(Map<String, Integer> ids) {
        def text = new StringBuilder('# SavIA: YOLO class ID = class name\n')
        ids.each { name, id ->
            // Properties escapes special characters but does not keep the order, so store one entry at a time.
            def entry = new Properties()
            entry.setProperty(id.toString(), name)
            def writer = new StringWriter()
            entry.store(writer, null)
            text.append(writer.toString().readLines().last()).append('\n')
        }
        return text.toString()
    }

    private static String yamlText(Map<String, Integer> ids) {
        def text = new StringBuilder('''# SavIA class names. Add your own train and val entries before training.
# train and val must point to images/ folders, for example HSIL/A02/images, never to the dataset root.
# The previews/ folders are for visual review. They are not the val set.
names:
''')
        ids.each { name, id ->
            def escaped = name.replace('\\', '\\\\').replace('"', '\\"').replace('\n', '\\n').replace('\t', '\\t')
            text.append("  ${id}: \"${escaped}\"\n")
        }
        return text.toString()
    }

    private static void write(Path root, String filename, String text) {
        CsvTable.writeAtomically(root.resolve(filename), text)
    }
}
