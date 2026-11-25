package qupath.ext.savia

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import javax.imageio.ImageIO
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class ValidationRendererTest {
    @TempDir File directory
    @Test void convertsYoloCoordinatesAndClipsBorders() {
        assertEquals([25, 30, 75, 70], ValidationRenderer.pixelBounds(0.5d, 0.5d, 0.5d, 0.4d, 100, 100))
        assertEquals([0, 0, 99, 79], ValidationRenderer.pixelBounds(0.5d, 0.5d, 1.2d, 1.2d, 100, 80))
        assertEquals([0, 0, 0, 0], ValidationRenderer.pixelBounds(0d, 0d, 0.01d, 0.01d, 10, 10))
    }
    @Test void rendersMultipleBoxesWithoutChangingOriginal() {
        def source = new File(directory, 'images/patch.jpg'); source.parentFile.mkdirs()
        ImageIO.write(new BufferedImage(100,100,BufferedImage.TYPE_INT_RGB), 'JPEG', source)
        byte[] before = source.bytes
        def labels = new File(directory, 'patch.txt')
        labels.text = '0 0.25 0.5 0.2 0.4\n33 0.75 0.5 0.2 0.4\n'
        def output = new File(directory, 'validation/patch.jpg')
        assertEquals(2, ValidationRenderer.render(source, labels, output))
        assertArrayEquals(before, source.bytes)
        def rendered = ImageIO.read(output)
        assertEquals(100, rendered.width); assertEquals(100, rendered.height)
        [15,65].each { x ->
            def color = new java.awt.Color(rendered.getRGB(x,50))
            assertTrue(color.green > color.red + 40 && color.green > color.blue + 40)
        }
        assertTrue((rendered.getRGB(50,90) & 0xffffff) < 0x101010)
    }
    @Test void reportsInvalidLabelsAndHandlesMissingInputs() {
        def source = new File(directory, 'patch.jpg')
        ImageIO.write(new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB), 'JPEG', source)
        def labels = new File(directory, 'patch.txt')
        labels.text = 'invalid\n0 NaN 0.5 0.2 0.2\n-1 0.5 0.5 0.2 0.2\n0 0.5 0.5 -0.2 0.2\n0 0.5 0.5 0.2 0.2\n'
        def warnings = []
        def output = new File(directory, 'validation/patch.jpg')
        assertEquals(1, ValidationRenderer.render(source, labels, output, {warnings.add(it)}))
        assertEquals(4, warnings.size())
        assertThrows(IllegalArgumentException) { ValidationRenderer.render(source, labels, source) }
        assertThrows(IOException) { ValidationRenderer.render(source, new File(directory,'missing.txt'), output) }
        assertThrows(java.util.concurrent.CancellationException) { ValidationRenderer.render(source, labels, output, {}, {true}) }
    }
}
