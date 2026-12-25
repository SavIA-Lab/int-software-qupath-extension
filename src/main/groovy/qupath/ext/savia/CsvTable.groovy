package qupath.ext.savia

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Small UTF-8 CSV file with fixed columns and one row per key. Values are quoted only when needed. */
class CsvTable {
    final Path file
    final List<String> columns
    private final Closure<String> keyOf
    private final Map<String, Map<String, String>> byKey = [:]

    /** Read the file if it exists. If a key is repeated, the last row is kept. */
    CsvTable(Path file, List<String> columns, Closure<String> keyOf) {
        this.file = file
        this.columns = columns
        this.keyOf = keyOf
        if (!Files.exists(file)) return
        def lines = parse(Files.readString(file).replaceFirst(/^\uFEFF/, ''))
        if (!lines || lines[0] != columns)
            throw new IllegalArgumentException("${file.fileName} does not have the expected columns. Restore it or choose an empty folder.")
        lines.drop(1).each { values ->
            if (values.size() != columns.size())
                throw new IllegalArgumentException("${file.fileName} has an incomplete row: ${values.join(',')}. Correct it before exporting.")
            def row = [columns, values].transpose().collectEntries()
            byKey[keyOf(row)] = row
        }
    }

    Collection<Map<String, String>> getRows() { Collections.unmodifiableCollection(byKey.values()) }

    /** Fail early if the file is locked, for example because it is open in a spreadsheet. */
    void checkWritable() {
        try {
            if (Files.exists(file)) Files.newOutputStream(file, StandardOpenOption.WRITE, StandardOpenOption.APPEND).close()
        } catch (IOException error) {
            throw new IOException("Could not write to ${file.fileName}. Close it in other programs and try again.", error)
        }
    }

    /** Add a row, or replace the one with the same key. Optionally remove other rows in the same step. */
    void put(Map<String, ?> values, Collection<String> removedKeys = []) {
        Map<String, String> row = columns.collectEntries { [it, values[it]?.toString() ?: ''] }
        String key = keyOf(row)
        if (Files.exists(file) && !byKey.containsKey(key) && !removedKeys.any { byKey.containsKey(it) }) {
            Files.writeString(file, line(columns.collect { row[it] }), StandardOpenOption.APPEND)
            byKey[key] = row
            return
        }
        def updated = new LinkedHashMap<>(byKey)
        removedKeys.each { updated.remove(it) }
        updated[key] = row
        writeAtomically(file, line(columns) + updated.values().collect { saved -> line(columns.collect { saved[it] }) }.join(''))
        byKey.clear()
        byKey.putAll(updated)
    }

    private static String line(List<String> values) {
        values.collect { it =~ /[",\r\n]/ ? '"' + it.replace('"', '""') + '"' : it }.join(',') + '\n'
    }

    static List<List<String>> parse(String text) {
        List<List<String>> lines = []
        List<String> values = []
        def value = new StringBuilder()
        boolean quoted = false
        for (int i = 0; i < text.length(); i++) {
            String c = text[i]
            if (quoted) {
                if (c != '"') value.append(c)
                else if (i + 1 < text.length() && text[i + 1] == '"') { value.append('"'); i++ }
                else quoted = false
            } else if (c == '"') quoted = true
            else if (c == ',') { values << value.toString(); value.setLength(0) }
            else if (c == '\n') {
                values << value.toString(); value.setLength(0)
                if (values != ['']) lines << values
                values = []
            } else if (c != '\r') value.append(c)
        }
        if (value.length() || values) { values << value.toString(); lines << values }
        return lines
    }

    static void writeAtomically(Path file, String text) {
        def temp = Files.createTempFile(file.parent, '.savia-', '.tmp')
        try {
            Files.write(temp, text.getBytes(StandardCharsets.UTF_8))
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
