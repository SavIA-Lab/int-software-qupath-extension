package qupath.ext.savia
import java.nio.file.Files
import java.math.RoundingMode
class ExportConfig {
    File outputDirectory
    int patchSize = 640
    boolean validationEnabled = true
    // Null selects the fixed Papanicolaou catalog.
    List<String> projectClassNames
    int getGroupingDistance() {
        (patchSize * 62L + 99L).intdiv(100L) as int
    }

    static int recommendedPatchSize(int encoderSize, BigDecimal imageMagnification, BigDecimal encoderMagnification) {
        if (encoderSize <= 0 || imageMagnification.signum() <= 0 || encoderMagnification.signum() <= 0)
            throw new IllegalArgumentException('Introduce valores mayores que cero.')
        def size = (imageMagnification * encoderSize).divide(encoderMagnification, 0, RoundingMode.HALF_UP)
        if (size < 1 || size >= Integer.MAX_VALUE)
            throw new IllegalArgumentException('El tamaño recomendado está fuera del rango válido.')
        return size.intValueExact()
    }

    void validate() {
        if (patchSize <= 0 || patchSize == Integer.MAX_VALUE) throw new IllegalArgumentException('Tamaño de parche inválido')
        if (!outputDirectory || !outputDirectory.isDirectory() || !Files.isWritable(outputDirectory.toPath()))
            throw new IllegalArgumentException('Seleccione una carpeta de salida existente con permisos de escritura')
    }
}
