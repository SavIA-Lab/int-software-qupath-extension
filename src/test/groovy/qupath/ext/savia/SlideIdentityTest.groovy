package qupath.ext.savia

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import qupath.lib.images.servers.ImageServers
import qupath.lib.projects.ProjectIO
import qupath.lib.projects.Projects
import java.awt.image.BufferedImage
import static org.junit.jupiter.api.Assertions.*

class SlideIdentityTest {
    @TempDir File directory

    @Test void buildsTheIdentityFromTheCodes() {
        assertEquals('A02', new SlideIdentity(site: 'A', patient: '02').idFor('x.svs'))
        assertEquals('A02-2', new SlideIdentity(site: 'A', patient: '02', slide: '2').idFor('x.svs'))
        assertEquals('A02-GT450', new SlideIdentity(site: 'A', patient: '02', scanner: 'GT450').idFor('x.svs'))
        assertEquals('A02-2-GT450', new SlideIdentity(site: 'A', patient: '02', slide: '2', scanner: 'GT450').idFor('x.svs'))
    }
    @Test void usesTheImageNameWithoutItsExtensionWhenThereAreNoCodes() {
        ['.svs', '.SVS', '.ndpi', '.mrxs', '.scn', '.bif', '.vsi', '.czi', '.tif', '.tiff', '.ome.tif', '.ome.tiff'].each {
            assertEquals('case 1.2', new SlideIdentity().idFor('case 1.2' + it), it)
        }
        assertEquals('case.12', new SlideIdentity().idFor('case.12'))
        assertEquals('a-b-c', new SlideIdentity().idFor('a/b:c.svs'))
    }
    @Test void validatesTheCodes() {
        new SlideIdentity().validate()
        new SlideIdentity(site: 'AB', patient: '02', slide: '10', scanner: '3DH').validate()
        [[site: 'A'], [patient: '02'], [slide: '2'], [scanner: 'GT450'], [site: 'A', slide: '2'], [site: 'A1', patient: '02'],
         [site: 'A', patient: '2a'], [site: 'A', patient: '02', slide: 'x'], [site: 'A', patient: '02', scanner: '450'],
         [site: 'A', patient: '02', scanner: 'GT 450'], [site: '../', patient: '02']].each { codes ->
            assertThrows(IllegalArgumentException, { new SlideIdentity(codes).validate() }, codes.toString())
        }
    }
    @Test void isKeptInTheMetadataOfTheProjectEntry() {
        def image = new File(directory, 'slide.png')
        javax.imageio.ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), 'png', image)
        def folder = new File(directory, 'project'); folder.mkdir()
        def project = Projects.createProject(folder, BufferedImage)
        def entry = project.addImage(ImageServers.buildServer(image.path).getBuilder())
        entry.getMetadata().put('Stain', 'Pap')
        def identity = new SlideIdentity(site: 'A', patient: '02', scanner: 'GT450')
        assertTrue(identity.saveTo(entry.getMetadata()))
        assertFalse(identity.saveTo(entry.getMetadata()))
        project.syncChanges()
        def metadata = ProjectIO.loadProject(project.getURI(), BufferedImage).imageList[0].getMetadata()
        assertEquals('A02-GT450', SlideIdentity.fromMetadata(metadata).idFor('x.svs'))
        assertTrue(new SlideIdentity().saveTo(metadata))
        assertEquals([Stain: 'Pap'], new HashMap(metadata))
        assertTrue(SlideIdentity.fromMetadata(null).isEmpty())
    }
}
