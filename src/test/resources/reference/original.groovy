// =============================================================
// 📦 Script exportV4_multietiqueta_VERBOSE_FINAL.groovy (corregido)
// 🧠 Agrupa anotaciones cercanas por clase y las exporta como parches multietiqueta YOLO
// 📊 Imprime seguimiento y salida de validación
// ✅ Añadidos mínimos: (a) registro de duplicados, (b) forceRebuild auto por patchSize/agrupacionMaxDist
// =============================================================
import qupath.lib.regions.RegionRequest
import ij.IJ
import ij.ImagePlus
import java.util.Random
import java.awt.geom.Rectangle2D

def baseDatasetDir = "dataset_provisional_multietiqueta"
def groupGID = "1003"
int patchSize = 640
int agrupacionMaxDist = 400
Random rand = new Random()

def pythonExecutable = "python3"
def validationScript = "verificar_labels.py"

def classMap = [
    "BS_UNC": 0, "PBS_UNC": 1, "INT_UNC": 2, "SUP_UNC": 3, "MET_UNC": 4,
    "LEUC_UNC": 5, "BS_AGP": 6, "PBS_AGP": 7, "INT_AGP": 8, "SUP_AGP": 9,
    "MET_AGP": 10, "LEUC_AGP": 11, "EC_GL": 12, "EM_GL": 13, "GLA_GL": 14,
    "MC": 15, "DC": 16, "CRCT": 17, "ASC-US_UNC": 18, "ASC-H_UNC": 19,
    "LSIL_UNC": 20, "HSIL_UNC": 21, "SCC-NQ_UNC": 22, "SCC-QRT_UNC": 23,
    "ACG_NOS": 24, "ADC": 25, "ASC-US_AGP": 26, "ASC-H_AGP": 27,
    "LSIL_AGP": 28, "HSIL_AGP": 29, "SCC-NQ_AGP": 30, "SCC-QRT_AGP": 31,
    "CND": 32, "TRI": 33
]

def baseDirFile = new File(baseDatasetDir)
if (!baseDirFile.exists()) {
    println("📁 Dataset base no existe. Creando estructura en: ${baseDatasetDir}")
    baseDirFile.mkdirs()
} else {
    println("📁 Dataset base encontrado en: ${baseDatasetDir}")
}

def agruparAnotaciones(anotaciones, distanciaMax) {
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

def imageData = getCurrentImageData()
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
    println("📒 Registro cargado: ${registroFilePath} — entradas: ${anotacionesProcesadas.size()}")
} else {
    println("📒 Registro nuevo: ${registroFilePath}")
}

// Config previa para detectar cambios de parámetros clave (sin groovy.json)
def configFilePath = buildFilePath(registrosDir, imageName + "_config.properties")
def configFile = new File(configFilePath)
Properties prevProps = new Properties()
if (configFile.exists()) {
    try {
        configFile.withInputStream { stream -> prevProps.load(stream) }
    } catch (e) {
        println("⚠️ No se pudo leer config previa (${configFilePath}). Se asumirá vacía.")
    }
}
Integer prevPatchSize = prevProps.getProperty('patchSize') ? Integer.valueOf(prevProps.getProperty('patchSize')) : null
Integer prevAgrupa    = prevProps.getProperty('agrupacionMaxDist') ? Integer.valueOf(prevProps.getProperty('agrupacionMaxDist')) : null

// forceRebuild automático si cambian patchSize o agrupacionMaxDist
boolean forceRebuild = false
if (prevPatchSize == null || prevPatchSize != patchSize) forceRebuild = true
if (prevAgrupa == null    || prevAgrupa    != agrupacionMaxDist) forceRebuild = true
if (forceRebuild) println("♻️ forceRebuild activo ⇒ se reprocesarán TODAS las anotaciones de ${imageName}.")

// Guardar config actual para la próxima corrida
try {
    Properties currProps = new Properties()
    currProps.setProperty('patchSize', String.valueOf(patchSize))
    currProps.setProperty('agrupacionMaxDist', String.valueOf(agrupacionMaxDist))
    configFile.withOutputStream { os -> currProps.store(os, 'QuPath export V4.1c params') }
    println("🗂 Config guardada en: ${configFilePath}")
} catch (e) {
    println("⚠️ No se pudo escribir la config en ${configFilePath}: ${e.message}")
}

// === Fuente de anotaciones con filtro de duplicados (salvo forceRebuild) ===
def annotationsAll = getAnnotationObjects().findAll { classMap.containsKey(it.getPathClass()?.toString()?.trim()) }
def annotations = forceRebuild ? annotationsAll : annotationsAll.findAll { !anotacionesProcesadas.contains(it.getID().toString()) }

int omitidas = annotationsAll.size() - annotations.size()
if (!forceRebuild && omitidas > 0)
    println("🟡 ${omitidas} anotación(es) ya procesada(s) en ${imageName}; se omiten en esta ejecución.")

def grupos = agruparAnotaciones(annotations, agrupacionMaxDist)

int contadorUnicos = 0
int contadorGrupales = 0

for (grupo in grupos) {
    def clase = grupo[0].getPathClass().toString().trim()
    def classId = classMap[clase]
    def classDir = buildFilePath(baseDatasetDir, clase)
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
            def roi = anot.getROI()
            int x = (int) roi.getBoundsX()
            int y = (int) roi.getBoundsY()
            int w = (int) roi.getBoundsWidth()
            int h = (int) roi.getBoundsHeight()
            if (w > patchSize || h > patchSize) continue
            int dx = rand.nextInt(Math.max(1, patchSize - w + 1))
            int dy = rand.nextInt(Math.max(1, patchSize - h + 1))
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
                "chgrp ${groupGID} ${fpath}".execute().waitFor()
                "chmod 770 ${fpath}".execute().waitFor()
                println("🖼 Parche único guardado: ${fname}")
            } catch (e) { println("❌ Error imagen única"); continue }
            try {
                double xNorm = (roi.getBoundsX() - fx + roi.getBoundsWidth()/2) / patchSize
                double yNorm = (roi.getBoundsY() - fy + roi.getBoundsHeight()/2) / patchSize
                double wNorm = roi.getBoundsWidth() / patchSize
                double hNorm = roi.getBoundsHeight() / patchSize
                new File(lpath).text = "${classId} ${xNorm} ${yNorm} ${wNorm} ${hNorm}\n"
                "chgrp ${groupGID} ${lpath}".execute().waitFor()
                "chmod 770 ${lpath}".execute().waitFor()
                println("📄 Etiqueta única YOLO guardada: ${lpath}")
            } catch (e) { println("❌ Error etiqueta única") }

            def val = [pythonExecutable, validationScript, "--images_dir", outputImagesDir, "--labels_dir", outputLabelsDir, "--output_dir", validationDir].execute()
            def output = new StringBuffer()
            def error = new StringBuffer()
            val.consumeProcessOutput(output, error)
            val.waitFor()
            println("🧪 Validación única STDOUT:\n${output}")
            if (error) println("🚨 STDERROR:\n${error}")
            contadorUnicos++

            // === Registrar esta anotación como procesada ===
            try { registroFile.append(anot.getID().toString() + "\n") }
            catch (e) { println("⚠️ No se pudo actualizar registro para anotación " + anot.getID()) }
        }
        continue
    }

    int shiftX = rand.nextInt(Math.max(1, patchSize - (int)unionRect.width + 1))
    int shiftY = rand.nextInt(Math.max(1, patchSize - (int)unionRect.height + 1))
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
        "chgrp ${groupGID} ${fpath}".execute().waitFor()
        "chmod 770 ${fpath}".execute().waitFor()
        println("🖼 Parche grupal guardado: ${fname}")
    } catch (e) { println("❌ Error imagen multietiqueta"); continue }

    try {
        def file = new File(lpath)
        file.withWriter { writer ->
            for (anot in grupo) {
                def roi = anot.getROI()
                double xNorm = (roi.getBoundsX() - fx + roi.getBoundsWidth()/2) / patchSize
                double yNorm = (roi.getBoundsY() - fy + roi.getBoundsHeight()/2) / patchSize
                double wNorm = roi.getBoundsWidth() / patchSize
                double hNorm = roi.getBoundsHeight() / patchSize
                writer.writeLine("${classId} ${xNorm} ${yNorm} ${wNorm} ${hNorm}")
            }
        }
        "chgrp ${groupGID} ${lpath}".execute().waitFor()
        "chmod 770 ${lpath}".execute().waitFor()
        println("📄 Etiqueta grupal YOLO guardada: ${lpath}")
    } catch (e) { println("❌ Error etiqueta multietiqueta") }

    def val = [pythonExecutable, validationScript, "--images_dir", outputImagesDir, "--labels_dir", outputLabelsDir, "--output_dir", validationDir].execute()
    def output = new StringBuffer()
    def error = new StringBuffer()
    val.consumeProcessOutput(output, error)
    val.waitFor()
    println("🧪 Validación grupal STDOUT:\n${output}")
    if (error) println("🚨 STDERROR:\n${error}")
    contadorGrupales++

    // === Registrar TODAS las anotaciones del grupo como procesadas ===
    try {
        for (anot in grupo) registroFile.append(anot.getID().toString() + "\n")
    } catch (e) {
        println("⚠️ No se pudo actualizar registro para el grupo.")
    }
}

println("🏁 Proceso completado con lógica multietiqueta y fallback.")
println("🔢 Estadísticas:")
println("  • Parches únicos   : ${contadorUnicos}")
println("  • Parches grupales : ${contadorGrupales}")
