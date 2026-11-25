package qupath.ext.savia
import java.nio.file.Files
class ExportConfig {
    File outputDirectory
    int patchSize = 640
    int groupingDistance = 400
    boolean validationEnabled = true
    boolean posixPermissions = false
    String groupId = ''
    // Null selects the fixed Papanicolaou catalog.
    List<String> projectClassNames
    void validate() {
        if (patchSize <= 0 || patchSize == Integer.MAX_VALUE) throw new IllegalArgumentException('Tamaño de parche inválido')
        if (groupingDistance < 0) throw new IllegalArgumentException('La distancia no puede ser negativa')
        if (!outputDirectory || !outputDirectory.isDirectory() || !Files.isWritable(outputDirectory.toPath()))
            throw new IllegalArgumentException('Seleccione una carpeta de salida existente con permisos de escritura')
        if (posixPermissions && !Files.getFileStore(outputDirectory.toPath()).supportsFileAttributeView('posix'))
            throw new IllegalArgumentException('El directorio no admite permisos POSIX')
        if (groupId && !(groupId ==~ /[0-9]+/)) throw new IllegalArgumentException('El GID debe ser numérico')
    }
}
