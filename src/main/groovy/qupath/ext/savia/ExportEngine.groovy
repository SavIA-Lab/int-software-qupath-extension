package qupath.ext.savia
import qupath.lib.regions.RegionRequest
import ij.IJ
import ij.ImagePlus
import java.awt.geom.Rectangle2D
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CancellationException

/** Compiled adaptation of the original exporter. Order and numerical rules are preserved. */
class ExportEngine {
static def agruparAnotaciones(anotaciones, distanciaMax) {
    def grupos = []
    def procesadas = [] as Set
    for (a1 in anotaciones) {
        if (procesadas.contains(a1)) continue
        def grupo = [a1]
        def roi1 = a1.getROI()
        def centro1 = [roi1.getCentroidX(), roi1.getCentroidY()]
        def clase = a1.getPathClass()?.toString()?.trim()
        for (a2 in anotaciones) {
            if (a1 == a2 || procesadas.contains(a2)) continue
            if (a2.getPathClass()?.toString()?.trim() != clase) continue
            def roi2 = a2.getROI()
            def centro2 = [roi2.getCentroidX(), roi2.getCentroidY()]
            def dist = Math.sqrt(Math.pow(centro1[0] - centro2[0], 2) + Math.pow(centro1[1] - centro2[1], 2))
            if (dist <= distanciaMax) grupo << a2
        }
        grupos << grupo
        procesadas += grupo
    }
    return grupos
}


    static String buildFilePath(Object... parts) { new File(parts[0].toString(), parts.drop(1).join(File.separator)).path }
    static void mkdirs(String path) { Files.createDirectories(new File(path).toPath()) }
    static void checkCancelled(Closure cancelled) {
        if (cancelled.call() || Thread.currentThread().isInterrupted()) throw new CancellationException('Exportación cancelada')
    }
    static int randomOffset(Random random, int patchSize, int extent) {
        random.nextInt(Math.max(1, patchSize - extent + 1))
    }
    static void applyPermissions(File file, ExportConfig config) {
        if (!config.posixPermissions) return
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString('rwxrwx---'))
        if (config.groupId) {
            def process = new ProcessBuilder('chgrp', config.groupId, file.path).redirectErrorStream(true).start()
            def message = process.inputStream.text
            if (process.waitFor() != 0) throw new IOException('chgrp: ' + message)
        }
    }
    static void validateOutput(ExportConfig config, String image, String labels, String output, Closure log, Closure cancelled) {
        if (!config.validationEnabled) return
        def destination = new File(output, new File(image).name)
        int boxes = ValidationRenderer.render(new File(image), new File(labels), destination, log, cancelled)
        applyPermissions(destination, config)
        log.call("🧪 Validación guardada: ${destination.name} (${boxes} cajas)")
    }
    static synchronized def run(imageData, List sourceAnnotations, ExportConfig config, Closure log, Closure cancelled = { false }, Random random = new Random()) {
        config.validate()
        def baseDatasetDir = config.outputDirectory.path
        int patchSize = config.patchSize
        int agrupacionMaxDist = config.groupingDistance
        Random rand = random
        checkCancelled(cancelled)
        def annotationClasses = sourceAnnotations.collect { it.pathClass?.toString()?.trim() }
        int unclassified = annotationClasses.count { !it }
        if (unclassified)
            log.call("Se omiten ${unclassified} anotación(es) sin clase.")
        def classMap = DatasetClasses.resolve(config, annotationClasses.findAll { it })
        if (config.projectClassNames == null) {
            int outsideCatalog = annotationClasses.count { it && !classMap.containsKey(it) }
            if (outsideCatalog)
                log.call("Se omiten ${outsideCatalog} anotación(es) fuera del catálogo de Papanicolaou.")
        }

        def baseDirFile = new File(baseDatasetDir)
        if (!baseDirFile.exists()) {
            log.call("📁 Dataset base no existe. Creando estructura en: ${baseDatasetDir}")
            baseDirFile.mkdirs()
        } else {
            log.call("📁 Dataset base encontrado en: ${baseDatasetDir}")
        }


        def server = imageData.getServer()
        def imageName = server.getMetadata().getName().replace(".svs", "")

        // === Registro & Config por WSI (duplicados + forceRebuild auto) ===
        def registrosDir = buildFilePath(baseDatasetDir, "_registros")
        mkdirs(registrosDir)

        // Archivo con IDs de anotaciones ya procesadas
        def registroFilePath = buildFilePath(registrosDir, imageName + "_anotaciones_procesadas.txt")
        def registroFile = new File(registroFilePath)
        Set<String> anotacionesProcesadas = new HashSet<>()
        if (registroFile.exists()) {
            registroFile.eachLine { line ->
                def id = line?.trim()
                if (id) anotacionesProcesadas.add(id)
            }
            log.call("📒 Registro cargado: ${registroFilePath} — entradas: ${anotacionesProcesadas.size()}")
        } else {
            log.call("📒 Registro nuevo: ${registroFilePath}")
        }

        // Config previa para detectar cambios de parámetros clave (sin groovy.json)
        def configFilePath = buildFilePath(registrosDir, imageName + "_config.properties")
        def configFile = new File(configFilePath)
        Properties prevProps = new Properties()
        if (configFile.exists()) {
            try {
                configFile.withInputStream { stream -> prevProps.load(stream) }
            } catch (e) {
                log.call("⚠️ No se pudo leer config previa (${configFilePath}). Se asumirá vacía.")
            }
        }
        Integer prevPatchSize = prevProps.getProperty('patchSize') ? Integer.valueOf(prevProps.getProperty('patchSize')) : null
        Integer prevAgrupa    = prevProps.getProperty('agrupacionMaxDist') ? Integer.valueOf(prevProps.getProperty('agrupacionMaxDist')) : null

        // forceRebuild automático si cambian patchSize o agrupacionMaxDist
        boolean forceRebuild = false
        if (prevPatchSize == null || prevPatchSize != patchSize) forceRebuild = true
        if (prevAgrupa == null    || prevAgrupa    != agrupacionMaxDist) forceRebuild = true
        if (forceRebuild) log.call("♻️ forceRebuild activo ⇒ se reprocesarán TODAS las anotaciones de ${imageName}.")

        // Guardar config actual para la próxima corrida
        try {
            Properties currProps = new Properties()
            currProps.setProperty('patchSize', String.valueOf(patchSize))
            currProps.setProperty('agrupacionMaxDist', String.valueOf(agrupacionMaxDist))
            configFile.withOutputStream { os -> currProps.store(os, 'QuPath export V4.1c params') }
            log.call("🗂 Config guardada en: ${configFilePath}")
        } catch (e) {
            log.call("⚠️ No se pudo escribir la config en ${configFilePath}: ${e.message}")
        }

        // === Fuente de anotaciones con filtro de duplicados (salvo forceRebuild) ===
        def annotationsAll = sourceAnnotations.findAll { classMap.containsKey(it.getPathClass()?.toString()?.trim()) }
        def annotations = forceRebuild ? annotationsAll : annotationsAll.findAll { !anotacionesProcesadas.contains(it.getID().toString()) }

        int omitidas = annotationsAll.size() - annotations.size()
        if (!forceRebuild && omitidas > 0)
            log.call("🟡 ${omitidas} anotación(es) ya procesada(s) en ${imageName}; se omiten en esta ejecución.")

        def grupos = agruparAnotaciones(annotations, agrupacionMaxDist)

        int contadorUnicos = 0
        int contadorGrupales = 0

        for (grupo in grupos) {
            checkCancelled(cancelled)
            def clase = grupo[0].getPathClass().toString().trim()
            def classId = classMap[clase]
            String classFolder = config.projectClassNames == null ? clase :
                    DatasetClasses.folderName(config.outputDirectory, clase, classId)
            def classDir = buildFilePath(baseDatasetDir, classFolder)
            def indivDir = buildFilePath(classDir, imageName)
            def outputImagesDir = buildFilePath(indivDir, "images")
            def outputLabelsDir = buildFilePath(indivDir, "labels")
            def validationDir   = buildFilePath(indivDir, "validation")
            mkdirs(outputImagesDir)
            mkdirs(outputLabelsDir)
            mkdirs(validationDir)

            def minX = grupo.collect { it.getROI().getBoundsX() }.min()
            def minY = grupo.collect { it.getROI().getBoundsY() }.min()
            def maxX = grupo.collect { it.getROI().getBoundsX() + it.getROI().getBoundsWidth() }.max()
            def maxY = grupo.collect { it.getROI().getBoundsY() + it.getROI().getBoundsHeight() }.max()
            def unionRect = new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY)

            if (unionRect.width > patchSize || unionRect.height > patchSize) {
                for (anot in grupo) {
                    checkCancelled(cancelled)
                    def roi = anot.getROI()
                    int x = (int) roi.getBoundsX()
                    int y = (int) roi.getBoundsY()
                    int w = (int) roi.getBoundsWidth()
                    int h = (int) roi.getBoundsHeight()
                    if (w > patchSize || h > patchSize) continue
                    int dx = randomOffset(rand, patchSize, w)
                    int dy = randomOffset(rand, patchSize, h)
                    int fx = Math.max(0, x - dx)
                    int fy = Math.max(0, y - dy)
                    def regionIndiv = RegionRequest.createInstance(server.getPath(), 1.0, fx, fy, patchSize, patchSize)
                    def fname = "${imageName}_x${fx}_y${fy}.jpg"
                    def fpath = buildFilePath(outputImagesDir, fname)
                    def lpath = buildFilePath(outputLabelsDir, fname.replace(".jpg", ".txt"))
                    try {
                        def img = server.readRegion(regionIndiv)
                        def imp = new ImagePlus("", img)
                        IJ.save(imp, fpath)
                        applyPermissions(new File(fpath), config)
                        log.call("🖼 Parche único guardado: ${fname}")
                    } catch (e) { log.call("❌ Error imagen única"); continue }
                    try {
                        double xNorm = (roi.getBoundsX() - fx + roi.getBoundsWidth()/2) / patchSize
                        double yNorm = (roi.getBoundsY() - fy + roi.getBoundsHeight()/2) / patchSize
                        double wNorm = roi.getBoundsWidth() / patchSize
                        double hNorm = roi.getBoundsHeight() / patchSize
                        new File(lpath).text = "${classId} ${xNorm} ${yNorm} ${wNorm} ${hNorm}\n"
                        applyPermissions(new File(lpath), config)
                        log.call("📄 Etiqueta única YOLO guardada: ${lpath}")
                    } catch (e) { log.call("❌ Error etiqueta única") }

                    validateOutput(config, fpath, lpath, validationDir, log, cancelled)
                    contadorUnicos++

                    // === Registrar esta anotación como procesada ===
                    try { registroFile.append(anot.getID().toString() + "\n") }
                    catch (e) { log.call("⚠️ No se pudo actualizar registro para anotación " + anot.getID()) }
                }
                continue
            }

            int shiftX = randomOffset(rand, patchSize, (int)unionRect.width)
            int shiftY = randomOffset(rand, patchSize, (int)unionRect.height)
            int fx = (int)unionRect.x - shiftX
            int fy = (int)unionRect.y - shiftY
            def region = RegionRequest.createInstance(server.getPath(), 1.0, fx, fy, patchSize, patchSize)
            def fname = "${imageName}_x${fx}_y${fy}.jpg"
            def fpath = buildFilePath(outputImagesDir, fname)
            def lpath = buildFilePath(outputLabelsDir, fname.replace(".jpg", ".txt"))
            try {
                def img = server.readRegion(region)
                def imp = new ImagePlus("", img)
                IJ.save(imp, fpath)
                applyPermissions(new File(fpath), config)
                log.call("🖼 Parche grupal guardado: ${fname}")
            } catch (e) { log.call("❌ Error imagen multietiqueta"); continue }

            try {
                def file = new File(lpath)
                file.withWriter { writer ->
                    for (anot in grupo) {
                    checkCancelled(cancelled)
                        def roi = anot.getROI()
                        double xNorm = (roi.getBoundsX() - fx + roi.getBoundsWidth()/2) / patchSize
                        double yNorm = (roi.getBoundsY() - fy + roi.getBoundsHeight()/2) / patchSize
                        double wNorm = roi.getBoundsWidth() / patchSize
                        double hNorm = roi.getBoundsHeight() / patchSize
                        writer.writeLine("${classId} ${xNorm} ${yNorm} ${wNorm} ${hNorm}")
                    }
                }
                applyPermissions(new File(lpath), config)
                log.call("📄 Etiqueta grupal YOLO guardada: ${lpath}")
            } catch (e) { log.call("❌ Error etiqueta multietiqueta") }

            validateOutput(config, fpath, lpath, validationDir, log, cancelled)
            contadorGrupales++

            // === Registrar TODAS las anotaciones del grupo como procesadas ===
            try {
                for (anot in grupo) registroFile.append(anot.getID().toString() + "\n")
            } catch (e) {
                log.call("⚠️ No se pudo actualizar registro para el grupo.")
            }
        }

        log.call("🏁 Proceso completado con lógica multietiqueta y fallback.")
        log.call("🔢 Estadísticas:")
        log.call("  • Parches únicos   : ${contadorUnicos}")
        log.call("  • Parches grupales : ${contadorGrupales}")

        return [individual: contadorUnicos, grouped: contadorGrupales]
    }
}
