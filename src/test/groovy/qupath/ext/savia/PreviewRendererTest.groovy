package qupath.ext.savia

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import javax.imageio.ImageIO
import java.awt.Color
import java.awt.Rectangle
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class PreviewRendererTest {
    @TempDir File directory
    @Test void convertsYoloCoordinatesAndClipsBorders() {
        assertEquals([25, 30, 75, 70], PreviewRenderer.pixelBounds(0.5d, 0.5d, 0.5d, 0.4d, 100, 100))
        assertEquals([0, 0, 99, 79], PreviewRenderer.pixelBounds(0.5d, 0.5d, 1.2d, 1.2d, 100, 80))
        assertEquals([0, 0, 0, 0], PreviewRenderer.pixelBounds(0d, 0d, 0.01d, 0.01d, 10, 10))
    }
    static double distance(Color a, Color b) {
        Math.sqrt((a.red - b.red) ** 2 + (a.green - b.green) ** 2 + (a.blue - b.blue) ** 2)
    }
    static final Map CLASSES = [0: new PreviewClass('NILM', new Color(0x2e8b57)), 31: new PreviewClass('Glandular-post-hysterectomy', new Color(0xffee88))]
    /** Pixels whose color is close to the given one. */
    static List<List<Integer>> pixels(BufferedImage image, Color color, double tolerance = 30) {
        [0..<image.width, 0..<image.height].combinations().findAll { x, y -> distance(new Color(image.getRGB(x, y)), color) < tolerance }
    }
    @Test void drawsBoxesWithTheColorOfTheClassWithoutChangingOriginal() {
        def source = new File(directory, 'images/patch.jpg'); source.parentFile.mkdirs()
        ImageIO.write(new BufferedImage(400,400,BufferedImage.TYPE_INT_RGB), 'JPEG', source)
        byte[] before = source.bytes
        def labels = new File(directory, 'patch.txt')
        labels.text = '0 0.25 0.5 0.2 0.4\n31 0.75 0.5 0.2 0.4\n'
        def output = new File(directory, 'previews/patch.jpg')
        output.parentFile.mkdirs(); output.bytes = new byte[500000]
        assertEquals(2, PreviewRenderer.render(source, labels, output, CLASSES))
        assertArrayEquals(before, source.bytes)
        assertTrue(output.length() < 500000)
        def rendered = ImageIO.read(output)
        assertEquals([400, 400], [rendered.width, rendered.height])
        // Left side of each box, halfway down.
        [(60): 0, (260): 31].each { x, id ->
            def color = new Color(rendered.getRGB(x, 200)); def expected = CLASSES[id].color
            assertTrue(distance(color, expected) < 15, "class ${id}: ${color} instead of ${expected}")
        }
        assertTrue((rendered.getRGB(200, 380) & 0xffffff) < 0x101010)
    }
    @Test void keepsEveryNameInsideTheImage() {
        def random = new Random(3)
        500.times {
            int size = 40 + random.nextInt(300)
            def randomBox = { new Rectangle(random.nextInt(size), random.nextInt(size), random.nextInt(size), random.nextInt(size)).intersection(new Rectangle(size, size)) }
            def others = (0..3).collect { randomBox() }
            def tag = PreviewRenderer.placeTag(randomBox(), 1 + random.nextInt(size), 1 + random.nextInt(Math.min(size, 20)), size, size, others.take(2), others)
            assertTrue(new Rectangle(size, size).contains(tag), tag.toString())
        }
        // The longest name fits complete from 224 px. In smaller patches it is shortened, but its tag never leaves the image.
        [64, 224, 640].each { size ->
            def source = new File(directory, "${size}.jpg"); ImageIO.write(new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB), 'JPEG', source)
            def labels = new File(directory, "${size}.txt"); def output = new File(directory, "previews/${size}.jpg")
            [[0.1, 0.1], [0.9, 0.1], [0.1, 0.9], [0.9, 0.9]].each { x, y ->
                labels.text = "31 ${x} ${y} 0.2 0.2\n"
                assertEquals(1, PreviewRenderer.render(source, labels, output, CLASSES))
                def tag = pixels(ImageIO.read(output), CLASSES[31].color)
                int width = tag*.get(0).max() - tag*.get(0).min() + 1
                assertTrue(width <= size && width > size * 0.2 + 10, "${size}: ${width}")
            }
        }
    }
    @Test void separatesNamesOfNearbyBoxesAndUsesReadableText() {
        def boxes = [new Rectangle(100, 100, 40, 40), new Rectangle(105, 105, 40, 40), new Rectangle(100, 110, 40, 40)]
        def tags = []
        boxes.each { box -> tags << PreviewRenderer.placeTag(box, 80, 16, 400, 400, tags, boxes.findAll { !it.is(box) }) }
        [[0, 1], [0, 2], [1, 2]].each { a, b -> assertFalse(tags[a].intersects(tags[b]), tags.toString()) }
        assertEquals([Color.BLACK, Color.BLACK, Color.WHITE, Color.WHITE],
                [Color.WHITE, Color.YELLOW, Color.BLUE, new Color(0x800000)].collect { PreviewRenderer.textColor(it) })
    }
    @Test void reportsInvalidLabelsAndHandlesMissingInputs() {
        def source = new File(directory, 'patch.jpg')
        ImageIO.write(new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB), 'JPEG', source)
        def labels = new File(directory, 'patch.txt')
        labels.text = 'invalid\n0 NaN 0.5 0.2 0.2\n-1 0.5 0.5 0.2 0.2\n0 0.5 0.5 -0.2 0.2\n0 0.5 0.5 0.2 0.2\n7 0.5 0.5 0.2 0.2\n'
        def warnings = []
        def output = new File(directory, 'previews/patch.jpg')
        assertEquals(1, PreviewRenderer.render(source, labels, output, CLASSES, {warnings.add(it)}))
        assertEquals(5, warnings.size())
        assertThrows(IllegalArgumentException) { PreviewRenderer.render(source, labels, source, CLASSES) }
        assertThrows(IOException) { PreviewRenderer.render(source, new File(directory,'missing.txt'), output, CLASSES) }
        assertThrows(java.util.concurrent.CancellationException) { PreviewRenderer.render(source, labels, output, CLASSES, {}, {true}) }
    }
}
