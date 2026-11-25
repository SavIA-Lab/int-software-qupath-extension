package qupath.ext.savia

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class DatasetClasses {
    static final String MAP_FILENAME = 'classes.properties'

    static String folderName(File root, String name, int id) {
        String legacy = "class-${id}"
        if (new File(root, legacy).isDirectory())
            return legacy

        // Keep Unicode letters and numbers, and replace path separators and punctuation.
        String readable = name.replaceAll(/[^\p{L}\p{M}\p{N} _-]+/, '-').trim()
        readable = readable.take(48).replaceAll(/^[ _-]+|[ _-]+$/, '')
        return "${readable ?: 'clase'}--${id}"
    }

    static Map<String, Integer> resolve(ExportConfig config, Collection<String> annotationClasses) {
        def root = config.outputDirectory.toPath()
        def file = root.resolve(MAP_FILENAME)
        if (config.projectClassNames == null) {
            if (Files.exists(file))
                throw new IllegalArgumentException('Esta carpeta usa clases del proyecto. Seleccione ese modo u otra carpeta.')
            return ClassCatalog.YOLO_IDS
        }

        if (!annotationClasses)
            throw new IllegalArgumentException('Asigne una clase a las anotaciones antes de exportar.')

        def entries = new Properties()
        if (Files.exists(file)) {
            Files.newBufferedReader(file, StandardCharsets.UTF_8).withCloseable { entries.load(it) }
        } else {
            boolean hasFiles = Files.list(root).withCloseable { it.findAny().isPresent() }
            if (hasFiles)
                throw new IllegalArgumentException('La carpeta contiene archivos sin un mapa de clases. Seleccione una carpeta vacía.')
        }

        // One property per numeric ID keeps names with spaces and hierarchy separators intact.
        Map<String, Integer> ids = [:]
        for (int id = 0; id < entries.size(); id++) {
            String name = entries.getProperty(id.toString())
            if (!name?.trim() || ids.containsKey(name))
                throw new IllegalArgumentException('El mapa de clases contiene nombres duplicados o IDs inválidos.')
            ids[name] = id
        }

        def missing = new TreeSet<String>(config.projectClassNames + annotationClasses)
        missing.removeAll(ids.keySet())
        if (missing) {
            missing.each { name ->
                int id = ids.size()
                ids[name] = id
                entries.setProperty(id.toString(), name)
            }
            def temp = Files.createTempFile(root, '.savia-classes-', '.tmp')
            try {
                Files.newBufferedWriter(temp, StandardCharsets.UTF_8).withCloseable {
                    entries.store(it, 'SavIA: ID YOLO = clase QuPath')
                }
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        return ids
    }
}
