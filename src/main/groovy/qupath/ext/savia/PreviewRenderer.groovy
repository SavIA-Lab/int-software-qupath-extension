package qupath.ext.savia

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam

/** Name and color of a class in the previews. */
class PreviewClass {
    final String name
    final Color color
    PreviewClass(String name, Color color) { this.name = name; this.color = color }
}

/** Visual review of the saved YOLO labels, without a Python runtime. */
class PreviewRenderer {
    private static final int PADDING = 3
    private static final int MIN_FONT_SIZE = 9

    static List<Integer> pixelBounds(double cx, double cy, double width, double height, int imageWidth, int imageHeight) {
        // Match Python int(): truncate toward zero before clipping to image coordinates.
        [Math.max(0, (int)((cx - width / 2) * imageWidth)),
         Math.max(0, (int)((cy - height / 2) * imageHeight)),
         Math.min(imageWidth - 1, (int)((cx + width / 2) * imageWidth)),
         Math.min(imageHeight - 1, (int)((cy + height / 2) * imageHeight))]
    }

    /** Black or white, whichever has more contrast with the background (WCAG relative luminance). */
    static Color textColor(Color background) {
        def (r, g, b) = background.getRGBColorComponents(null).collect { it <= 0.04045 ? it / 12.92 : Math.pow((it + 0.055) / 1.055, 2.4) }
        0.2126 * r + 0.7152 * g + 0.0722 * b > 0.179 ? Color.BLACK : Color.WHITE
    }

    /**
     * Place a tag next to its box, always inside the image.
     * @return the position, among those above, below and inside the box, that covers the least of the other tags and boxes
     */
    static Rectangle placeTag(Rectangle box, int width, int height, int imageWidth, int imageHeight, List<Rectangle> tags, List<Rectangle> boxes) {
        def area = { Rectangle a, Rectangle b -> def common = a.intersection(b); common.isEmpty() ? 0L : (long) common.width * common.height }
        def options = [box.y - height, box.y + box.height, box.y, box.y + box.height - height].collectMany { y ->
            [box.x, box.x + box.width - width].collect { x ->
                new Rectangle(Math.max(0, Math.min((int) x, imageWidth - width)), Math.max(0, Math.min((int) y, imageHeight - height)), width, height)
            }
        }
        // Covering another tag hides a name, so it weighs more than covering part of a cell.
        options.min { option -> 10 * (tags.sum { area(option, it) } ?: 0L) + (boxes.sum { area(option, it) } ?: 0L) }
    }

    /** @param classes name and color for each class ID */
    static int render(File source, File labels, File destination, Map<Integer, PreviewClass> classes, Closure log = {}, Closure cancelled = {false}) {
        ExportEngine.checkCancelled(cancelled)
        if (source.canonicalFile == destination.canonicalFile)
            throw new IllegalArgumentException('The preview image cannot overwrite the original patch')
        if (!labels.isFile()) throw new IOException('YOLO label file not found: ' + labels)
        def image = ImageIO.read(source)
        if (image == null) throw new IOException('Could not read the image: ' + source)
        List<Rectangle> boxes = []
        List<PreviewClass> boxClasses = []
        labels.readLines('UTF-8').eachWithIndex { line, index ->
            ExportEngine.checkCancelled(cancelled)
            def tokens = line.trim().split(/\s+/)
            try {
                if (tokens.length != 5) throw new IllegalArgumentException('expected 5 values')
                def previewClass = classes[Integer.parseInt(tokens[0])]
                def coordinates = tokens.drop(1).collect { Double.parseDouble(it) }
                if (previewClass == null || coordinates.any { !Double.isFinite(it) } || coordinates[2] <= 0 || coordinates[3] <= 0)
                    throw new IllegalArgumentException('invalid coordinates or class')
                def (x1, y1, x2, y2) = pixelBounds(coordinates[0], coordinates[1], coordinates[2], coordinates[3], image.width, image.height)
                if (x2 < x1 || y2 < y1) throw new IllegalArgumentException('box outside the image')
                boxes << new Rectangle(x1, y1, x2 - x1, y2 - y1)
                boxClasses << previewClass
            } catch (IllegalArgumentException error) {
                log.call("⚠️ ${labels.name}, line ${index + 1}: ${error.message}; skipped")
            }
        }
        def graphics = image.createGraphics()
        try {
            graphics.stroke = new BasicStroke(2f)
            boxes.eachWithIndex { box, i -> graphics.color = boxClasses[i].color; graphics.draw(box) }
            // Names go last, so no box crosses them.
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            List<Rectangle> tags = []
            boxes.eachWithIndex { box, i ->
                tags << drawTag(graphics, boxClasses[i], box, image.width, image.height, tags, boxes.findAll { !it.is(box) })
            }
        } finally { graphics.dispose() }
        ExportEngine.checkCancelled(cancelled)
        java.nio.file.Files.createDirectories(destination.parentFile.toPath())
        writeJpeg(image, destination)
        boxes.size()
    }

    /** Write the class name on a background of its color. Long names use a smaller font and, as a last resort, are shortened. */
    private static Rectangle drawTag(Graphics2D graphics, PreviewClass previewClass, Rectangle box, int imageWidth, int imageHeight,
                                     List<Rectangle> tags, List<Rectangle> otherBoxes) {
        String text = previewClass.name
        int fontSize = Math.max(12, Math.min(28, imageWidth.intdiv(45)))
        def fits = { graphics.fontMetrics.stringWidth(text) + 2 * PADDING <= imageWidth }
        graphics.font = new Font(Font.SANS_SERIF, Font.BOLD, fontSize)
        while (!fits() && fontSize > MIN_FONT_SIZE) graphics.font = new Font(Font.SANS_SERIF, Font.BOLD, --fontSize)
        for (int length = text.length() - 1; !fits() && length > 0; length--) text = previewClass.name.substring(0, length) + '…'
        def metrics = graphics.fontMetrics
        def tag = placeTag(box, Math.min(imageWidth, metrics.stringWidth(text) + 2 * PADDING), Math.min(imageHeight, metrics.ascent + metrics.descent),
                imageWidth, imageHeight, tags, otherBoxes)
        graphics.color = previewClass.color
        graphics.fill(tag)
        graphics.color = textColor(previewClass.color)
        graphics.drawString(text, (int) tag.x + PADDING, (int) tag.y + metrics.ascent)
        return tag
    }

    /** The default JPEG settings store color at half resolution, which changes the color of thin lines. */
    private static void writeJpeg(BufferedImage image, File destination) {
        def writers = ImageIO.getImageWritersByFormatName('jpeg')
        if (!writers.hasNext()) throw new IOException('No JPEG encoder available')
        def writer = writers.next()
        try {
            def options = writer.defaultWriteParam
            options.compressionMode = ImageWriteParam.MODE_EXPLICIT
            options.compressionQuality = 0.92f
            def metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), options)
            String format = metadata.nativeMetadataFormatName
            def root = metadata.getAsTree(format)
            def components = root.getElementsByTagName('componentSpec')
            for (int i = 0; i < components.length; i++) {
                components.item(i).setAttribute('HsamplingFactor', '1')
                components.item(i).setAttribute('VsamplingFactor', '1')
            }
            metadata.setFromTree(format, root)
            java.nio.file.Files.deleteIfExists(destination.toPath())
            ImageIO.createImageOutputStream(destination).withCloseable { stream ->
                writer.output = stream
                writer.write(null, new IIOImage(image, null, metadata), options)
            }
        } finally { writer.dispose() }
    }
}
