package qupath.ext.savia
import java.nio.file.Files
import java.math.RoundingMode
class ExportConfig {
    File outputDirectory
    int patchSize = 640
    boolean previewsEnabled = true
    /** SavIA map to export with. Null uses the classes of the QuPath project. */
    ClassMap classMap
    List<String> projectClassNames = []
    /** RGB color of each class in the QuPath class list, used in the previews. */
    Map<String, Integer> classColors = [:]
    /** Study codes of the slide. Empty by default: the name of the image is used instead. */
    SlideIdentity identity = new SlideIdentity()
    int getGroupingDistance() {
        (patchSize * 62L + 99L).intdiv(100L) as int
    }

    static int recommendedPatchSize(int encoderSize, BigDecimal imageMagnification, BigDecimal encoderMagnification) {
        if (encoderSize <= 0 || imageMagnification.signum() <= 0 || encoderMagnification.signum() <= 0)
            throw new IllegalArgumentException('Enter values greater than zero.')
        def size = (imageMagnification * encoderSize).divide(encoderMagnification, 0, RoundingMode.HALF_UP)
        if (size < 1 || size >= Integer.MAX_VALUE)
            throw new IllegalArgumentException('The recommended size is out of range.')
        return size.intValueExact()
    }

    void validate() {
        if (patchSize <= 0 || patchSize == Integer.MAX_VALUE) throw new IllegalArgumentException('Invalid patch size.')
        identity.validate()
        if (!outputDirectory || !outputDirectory.isDirectory() || !Files.isWritable(outputDirectory.toPath()))
            throw new IllegalArgumentException('Select an existing output folder with write permission.')
    }
}
