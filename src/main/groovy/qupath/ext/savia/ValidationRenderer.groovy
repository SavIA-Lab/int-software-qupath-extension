package qupath.ext.savia

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import javax.imageio.ImageIO

/** Visual review of the saved YOLO labels, without a Python runtime. */
class ValidationRenderer {
    static List<Integer> pixelBounds(double cx, double cy, double width, double height, int imageWidth, int imageHeight) {
        // Match Python int(): truncate toward zero before clipping to image coordinates.
        [Math.max(0, (int)((cx - width / 2) * imageWidth)),
         Math.max(0, (int)((cy - height / 2) * imageHeight)),
         Math.min(imageWidth - 1, (int)((cx + width / 2) * imageWidth)),
         Math.min(imageHeight - 1, (int)((cy + height / 2) * imageHeight))]
    }
    static int render(File source, File labels, File destination, Closure log = {}, Closure cancelled = {false}) {
        ExportEngine.checkCancelled(cancelled)
        if (source.canonicalFile == destination.canonicalFile)
            throw new IllegalArgumentException('La validación no puede sobrescribir el parche original')
        if (!labels.isFile()) throw new IOException('No existe la etiqueta YOLO: ' + labels)
        def image = ImageIO.read(source)
        if (image == null) throw new IOException('No se pudo leer la imagen: ' + source)
        def graphics = image.createGraphics()
        int count = 0
        try {
            graphics.color = Color.GREEN
            graphics.stroke = new BasicStroke(2f)
            graphics.font = new Font(Font.SANS_SERIF, Font.PLAIN, 12)
            labels.readLines('UTF-8').eachWithIndex { line, index ->
                ExportEngine.checkCancelled(cancelled)
                def tokens = line.trim().split(/\s+/)
                try {
                    if (tokens.length != 5) throw new IllegalArgumentException('se esperan 5 valores')
                    int classId = Integer.parseInt(tokens[0])
                    def coordinates = tokens.drop(1).collect { Double.parseDouble(it) }
                    if (classId < 0 || coordinates.any { !Double.isFinite(it) } || coordinates[2] <= 0 || coordinates[3] <= 0)
                        throw new IllegalArgumentException('coordenadas o clase inválidas')
                    def bounds = pixelBounds(coordinates[0], coordinates[1], coordinates[2], coordinates[3], image.width, image.height)
                    int x1 = bounds[0]; int y1 = bounds[1]; int x2 = bounds[2]; int y2 = bounds[3]
                    if (x2 < x1 || y2 < y1) throw new IllegalArgumentException('caja fuera de la imagen')
                    graphics.drawRect(x1, y1, x2 - x1, y2 - y1)
                    graphics.drawString(classId.toString(), x1, y1 - 5)
                    count++
                } catch (IllegalArgumentException error) {
                    log.call("⚠️ ${labels.name}, línea ${index + 1}: ${error.message}; se omite")
                }
            }
        } finally { graphics.dispose() }
        ExportEngine.checkCancelled(cancelled)
        java.nio.file.Files.createDirectories(destination.parentFile.toPath())
        if (!ImageIO.write(image, 'JPEG', destination)) throw new IOException('No hay codificador JPEG disponible')
        count
    }
}
