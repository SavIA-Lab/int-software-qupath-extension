package qupath.ext.savia
import qupath.lib.regions.RegionRequest
import ij.IJ
import ij.ImagePlus
import java.awt.Color
import java.awt.geom.Rectangle2D
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException

/** Compiled adaptation of the original exporter. Patch order, position and numerical rules are preserved. */
class ExportEngine {
    /** Group annotations of the same output class around the first annotation of each group. */
    static List<List> groupAnnotations(Collection annotations, double maxDistance, Closure<String> classOf) {
        def groups = []
        def grouped = [] as Set
        for (first in annotations) {
            if (grouped.contains(first)) continue
            def group = [first]
            def firstRoi = first.getROI()
            def outputClass = classOf(first)
            for (other in annotations) {
                if (first == other || grouped.contains(other)) continue
                if (classOf(other) != outputClass) continue
                def otherRoi = other.getROI()
                def distance = Math.sqrt(Math.pow(firstRoi.getCentroidX() - otherRoi.getCentroidX(), 2) +
                        Math.pow(firstRoi.getCentroidY() - otherRoi.getCentroidY(), 2))
                if (distance <= maxDistance) group << other
            }
            groups << group
            grouped.addAll(group)
        }
        return groups
    }

    static Rectangle2D boundsOf(annotation) {
        def roi = annotation.getROI()
        new Rectangle2D.Double(roi.getBoundsX(), roi.getBoundsY(), roi.getBoundsWidth(), roi.getBoundsHeight())
    }

    /** Smallest area of whole pixels that contains all the boxes. A patch that contains it does not cut them. */
    static Rectangle2D wholePixels(List<Rectangle2D> boxes) {
        double minX = Math.floor(boxes*.minX.min()), minY = Math.floor(boxes*.minY.min())
        new Rectangle2D.Double(minX, minY, Math.ceil(boxes*.maxX.max()) - minX, Math.ceil(boxes*.maxY.max()) - minY)
    }

    static String labelLine(int classId, Rectangle2D box, int fx, int fy, int patchSize) {
        double xNorm = (box.x - fx + box.width/2) / patchSize
        double yNorm = (box.y - fy + box.height/2) / patchSize
        double wNorm = box.width / patchSize
        double hNorm = box.height / patchSize
        "${classId} ${xNorm} ${yNorm} ${wNorm} ${hNorm}"
    }

    static String buildFilePath(Object... parts) { new File(parts[0].toString(), parts.drop(1).join(File.separator)).path }
    static void mkdirs(String path) { Files.createDirectories(new File(path).toPath()) }
    static void checkCancelled(Closure cancelled) {
        if (cancelled.call() || Thread.currentThread().isInterrupted()) throw new CancellationException('Export cancelled')
    }
    static int randomOffset(Random random, int patchSize, int extent) {
        random.nextInt(Math.max(1, patchSize - extent + 1))
    }
    /** Write image and label to temporary files first, so a failure never leaves half a patch. */
    private static void writePatch(server, RegionRequest region, String labels, Path imageFile, Path labelFile, Path tempDir) {
        Path tempImage = Files.createTempFile(tempDir, '.patch-', '.jpg')
        Path tempLabel = Files.createTempFile(tempDir, '.patch-', '.txt')
        try {
            IJ.save(new ImagePlus("", server.readRegion(region)), tempImage.toString())
            // ImageJ reports write errors in its own log instead of throwing.
            if (Files.size(tempImage) == 0) throw new IOException('the JPEG could not be written')
            Files.writeString(tempLabel, labels)
            Files.createDirectories(imageFile.parent)
            Files.createDirectories(labelFile.parent)
            Files.move(tempLabel, labelFile, StandardCopyOption.REPLACE_EXISTING)
            Files.move(tempImage, imageFile, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tempImage)
            Files.deleteIfExists(tempLabel)
        }
    }

    static synchronized def run(imageData, List sourceAnnotations, ExportConfig config, Closure log, Closure cancelled = { false }, Random random = new Random()) {
        config.validate()
        log.call(config.classMap ? "📋 Classes to export: ${config.classMap.displayName}. Each patch goes to the folder of its most severe class." :
                '📋 Classes to export: Project classes. Severity is not applied: each patch goes to the folder of the class that started it.')
        def baseDatasetDir = config.outputDirectory.path
        int patchSize = config.patchSize
        int groupingMaxDistance = config.groupingDistance
        checkCancelled(cancelled)

        def server = imageData.getServer()
        int slideWidth = server.getWidth()
        int slideHeight = server.getHeight()
        if (slideWidth < patchSize || slideHeight < patchSize)
            throw new IllegalArgumentException("The slide (${slideWidth} × ${slideHeight} px) is smaller than the patch (${patchSize} px). Choose a smaller patch size.")
        def slideArea = new Rectangle2D.Double(0, 0, slideWidth, slideHeight)

        // Resolve each annotation to its output class once. Everything below uses the output class.
        Map<Object, String> outputClasses = new LinkedHashMap<>()
        // Only the part of each annotation inside the slide can be exported.
        Map<Object, Rectangle2D> boxes = new LinkedHashMap<>()
        int outside = 0
        List<Rectangle2D> omittedBoxes = []
        // Omitted annotations that Screening reports as Positive. A patch showing one would teach YOLO to ignore a lesion.
        List<Rectangle2D> abnormalBoxes = []
        Map<String, Integer> omitted = new TreeMap<>()
        int unclassified = 0
        sourceAnnotations.each { annotation ->
            String name = annotation.getPathClass()?.toString()?.trim()
            String output = config.classMap ? config.classMap.outputClass(name) : name
            def box = PatchLabels.clip(boundsOf(annotation), slideArea)
            if (output) {
                if (box == null) { outside++; return }
                outputClasses[annotation] = output
                boxes[annotation] = box
            } else {
                if (box != null) {
                    omittedBoxes << box
                    if (ClassCatalog.isAbnormal(name)) abnormalBoxes << box
                }
                if (name) omitted[name] = (omitted[name] ?: 0) + 1
                else unclassified++
            }
        }
        if (unclassified)
            log.call("🟡 Omitted ${unclassified} annotation(s) without a class.")
        if (omitted) {
            log.call("🟡 Omitted ${omitted.values().sum()} annotation(s) not included in ${config.classMap.displayName}:")
            omitted.each { name, count -> log.call("  • ${name}: ${count}") }
        }
        if (outside)
            log.call("🟡 Omitted ${outside} annotation(s) outside the slide.")
        if (!outputClasses && outside)
            throw new IllegalArgumentException('All annotations of the selected classes are outside the slide.')
        if (!outputClasses)
            throw new IllegalArgumentException(config.classMap ?
                    "No annotation belongs to ${config.classMap.displayName}. Check the annotation classes or select another map." :
                    'Assign a class to the annotations before exporting.')

        String wsiName = server.getMetadata().getName()
        def identity = config.identity
        String slideId = identity.idFor(wsiName)
        def slides = DatasetRecords.slides(config.outputDirectory)
        DatasetRecords.checkIdentity(slides, slideId, wsiName, identity)

        def classIds = DatasetClasses.prepare(config, outputClasses.values() as Set, log)
        log.call("📁 Dataset folder: ${baseDatasetDir}")
        log.call("🏷 Slide identity: ${slideId}")

        // Colors come from the class list. A class that is not in it uses the color of its annotations or of the SavIA maps.
        Map<String, Integer> annotationColors = sourceAnnotations*.getPathClass().findAll { it?.getColor() != null }
                .collectEntries { [it.toString().trim(), it.getColor()] }
        Map<Integer, PreviewClass> previewClasses = classIds.collectEntries { name, id ->
            // Not the ?: operator, because black is 0.
            Integer color = [config.classColors[name], annotationColors[name], ClassImporter.colorOf(name)].find { it != null }
            [id, new PreviewClass(name, new Color(color))]
        }

        def patches = DatasetRecords.patches(config.outputDirectory)
        patches.checkWritable()
        double magnification = server.getMetadata().magnification ?: Double.NaN
        String magnificationText = Double.isFinite(magnification) && magnification > 0 ?
                BigDecimal.valueOf(magnification).stripTrailingZeros().toPlainString() : ''

        // === Records and configuration for each slide ===
        def recordsDir = buildFilePath(baseDatasetDir, DatasetRecords.RECORDS_FOLDER)
        mkdirs(recordsDir)
        slides.checkWritable()

        // IDs of the annotations already processed
        def recordPath = buildFilePath(recordsDir, slideId + "_processed_annotations.txt")
        def recordFile = new File(recordPath)
        Set<String> processedIds = new HashSet<>()
        if (recordFile.exists()) {
            recordFile.eachLine { line ->
                def id = line?.trim()
                if (id) processedIds.add(id)
            }
            log.call("📒 Record loaded: ${recordPath} (entries: ${processedIds.size()})")
        } else {
            log.call("📒 New record: ${recordPath}")
        }

        // Compare with the previous configuration to detect changes in the main parameters
        def configPath = buildFilePath(recordsDir, slideId + "_config.properties")
        def configFile = new File(configPath)
        Properties previous = new Properties()
        if (configFile.exists()) {
            try {
                configFile.withInputStream { stream -> previous.load(stream) }
            } catch (e) {
                log.call("⚠️ Could not read the previous configuration (${configPath}). It will be treated as empty.")
            }
        }
        boolean forceRebuild = previous.getProperty('patchSize') != String.valueOf(patchSize) ||
                previous.getProperty('groupingMaxDistance') != String.valueOf(groupingMaxDistance)
        if (forceRebuild) log.call("♻️ New or changed settings: ALL annotations in ${slideId} will be processed.")

        // Written with the first patch, so an export that saves nothing does not reserve the identity or change the settings.
        boolean started = false
        def startRecords = {
            if (started) return
            slides.put([slide_id: slideId, wsi_name: wsiName, site: identity.site, patient: identity.patient,
                        slide: identity.slide, scanner: identity.scanner])
            // Forget earlier entries when rebuilding, so an interrupted rebuild resumes with the annotations still pending.
            if (forceRebuild) recordFile.text = ''
            Properties current = new Properties()
            current.setProperty('patchSize', String.valueOf(patchSize))
            current.setProperty('groupingMaxDistance', String.valueOf(groupingMaxDistance))
            configFile.withOutputStream { os -> current.store(os, 'SavIA export settings') }
            log.call("🗂 Configuration saved: ${configPath}")
            started = true
        }

        // === Skip annotations already processed, unless everything is rebuilt ===
        def annotations = outputClasses.keySet().findAll { forceRebuild || !processedIds.contains(it.getID().toString()) }.toList()
        int alreadyProcessed = outputClasses.size() - annotations.size()
        if (alreadyProcessed > 0)
            log.call("🟡 ${alreadyProcessed} annotation(s) in ${slideId} were already processed and will be skipped.")

        def groups = groupAnnotations(annotations, groupingMaxDistance, { outputClasses[it] })

        int individualCount = 0
        int groupedCount = 0
        int oversized = 0
        int cutBoxes = 0
        int unlabeledBoxes = 0
        int repositioned = 0
        int patchesWithOmitted = 0
        int skippedAbnormal = 0
        int coveredByOthers = 0
        // Annotations already complete and labeled in a saved patch, by this export or by an earlier one.
        Set<Object> covered = new HashSet<>(forceRebuild ? [] : outputClasses.keySet().findAll { processedIds.contains(it.getID().toString()) })
        Set<Object> stoppedByAbnormal = new LinkedHashSet<>()

        // Patches of this slide already in the dataset, by position and size.
        Map<String, List<Map<String, String>>> savedPatches = patches.rows.findAll { it.slide_id == slideId }
                .groupBy { [it.x, it.y, it.patch_size].join(',') }

        /*
         * Save one patch around its own annotations. The first one originated the patch.
         * Image, label and row are saved together: if any of them fails, the annotations stay pending.
         */
        def savePatch = { String kind, List own, Rectangle2D content ->
            // Random position that keeps the content whole and the patch inside the slide: QuPath 0.7.1 rejects regions that cross its edges.
            int fx = Math.max(0, Math.min((int) content.x - randomOffset(random, patchSize, (int) content.width), slideWidth - patchSize))
            int fy = Math.max(0, Math.min((int) content.y - randomOffset(random, patchSize, (int) content.height), slideHeight - patchSize))
            def patch = new Rectangle2D.Double(fx, fy, patchSize, patchSize)
            def neighbors = PatchLabels.neighbors(boxes, own, patch)
            if (neighbors.cut || PatchLabels.showsAny(abnormalBoxes, patch)) {
                // Move the patch to a position that shows no omitted abnormal cell and cuts no annotation or, if there is none, as few as possible.
                def others = boxes.findAll { annotation, box -> !own.contains(annotation) }.values()
                (fx, fy) = PatchPosition.find(content, others, abnormalBoxes, patchSize, slideWidth, slideHeight, random)
                patch = new Rectangle2D.Double(fx, fy, patchSize, patchSize)
                if (PatchLabels.showsAny(abnormalBoxes, patch)) {
                    skippedAbnormal++
                    stoppedByAbnormal.addAll(own)
                    return false
                }
                neighbors = PatchLabels.neighbors(boxes, own, patch)
                repositioned++
            }

            // Label the patch's own annotations, then every other exported annotation visible in it.
            List<PatchLabel> labels = []
            def text = new StringBuilder()
            own.each { annotation ->
                labels << new PatchLabel(outputClasses[annotation], boxes[annotation])
                text.append(labelLine(classIds[outputClasses[annotation]], boxes[annotation], fx, fy, patchSize)).append('\n')
            }
            neighbors.kept.each { annotation, box ->
                labels << new PatchLabel(outputClasses[annotation], boxes[annotation])
                text.append(labelLine(classIds[outputClasses[annotation]], box, fx, fy, patchSize)).append('\n')
            }

            // The most severe label decides the folder and the name. The severity of project classes is unknown.
            String originClass = outputClasses[own[0]]
            def origin = boxes[own[0]]
            boolean graded = config.classMap != null
            String patchClass = graded ? PatchLabels.mostSevere(labels, originClass, origin) : originClass
            String classFolder = graded ? patchClass : DatasetClasses.folderName(patchClass, classIds[patchClass])
            String nameClass = graded ? patchClass : classFolder.replaceAll(/[ _]/, '-')
            String name = "${slideId}_${nameClass}_x${fx}_y${fy}"
            String patchDir = "${classFolder}/${slideId}"
            Map<String, Integer> counts = labels.countBy { it.outputClass }.sort { a, b ->
                (graded ? ClassCatalog.SEVERITY[b.key] <=> ClassCatalog.SEVERITY[a.key] : 0) ?: classIds[a.key] <=> classIds[b.key]
            }
            def highest = { Set<String> line ->
                graded ? PatchLabels.mostSevere(labels.findAll { line.contains(it.outputClass) }, originClass, origin) : null
            }
            def row = [image: "${patchDir}/images/${name}.jpg", label: "${patchDir}/labels/${name}.txt", class: patchClass,
                       highest_squamous: highest(ClassCatalog.SQUAMOUS_LESIONS), highest_glandular: highest(ClassCatalog.GLANDULAR_LESIONS),
                       classes: counts.collect { outputClass, count -> "${outputClass}:${count}" }.join(';'),
                       site: identity.site, patient: identity.patient, slide: identity.slide, scanner: identity.scanner,
                       slide_id: slideId, x: fx, y: fy, patch_size: patchSize, magnification: magnificationText]

            Path root = config.outputDirectory.toPath()
            Path imageFile = root.resolve(row.image.toString())
            Path labelFile = root.resolve(row.label.toString())
            // The same patch may have been saved in another class folder by an earlier export. It is kept only once.
            String position = [fx, fy, patchSize].join(',')
            def replaced = savedPatches.getOrDefault(position, []).findAll { it.image != row.image.toString() }
            try {
                writePatch(server, RegionRequest.createInstance(server.getPath(), 1.0, fx, fy, patchSize, patchSize),
                        text.toString(), imageFile, labelFile, new File(recordsDir).toPath())
            } catch (IOException | RuntimeException e) {
                log.call("❌ Could not save ${kind} patch ${name}: ${e.message}. Its annotations stay pending unless another patch covers them.")
                return false
            }
            try {
                startRecords()
                patches.put(row, replaced*.image)
                savedPatches[position] = [[image: row.image.toString(), label: row.label.toString()]]
                // Complete neighbors are recorded too, so they do not originate another patch now or in a later export.
                (own + neighbors.complete).each {
                    if (!covered.add(it)) return
                    recordFile.append(it.getID().toString() + "\n")
                    if (!own.contains(it)) coveredByOthers++
                }
            } catch (IOException e) {
                // Without its row the patch would be invisible to later steps, so do not leave it behind.
                if (!savedPatches[position].any { it.image == row.image.toString() }) {
                    Files.deleteIfExists(imageFile)
                    Files.deleteIfExists(labelFile)
                }
                throw new IOException("Could not update the dataset records: ${e.message}. Close them in other programs and try again.", e)
            }
            replaced.each { old ->
                [old.image, old.label, old.image.replace('/images/', '/previews/')].each { Files.deleteIfExists(root.resolve(it)) }
            }
            log.call("🖼 ${kind.capitalize()} patch saved: ${row.image}")
            cutBoxes += neighbors.cut
            unlabeledBoxes += neighbors.unlabeled
            if (PatchLabels.showsAny(omittedBoxes, patch)) patchesWithOmitted++

            // Not cancellable: a patch already recorded would never get its preview image.
            if (config.previewsEnabled) {
                def preview = root.resolve("${patchDir}/previews/${name}.jpg").toFile()
                int count = PreviewRenderer.render(imageFile.toFile(), labelFile.toFile(), preview, previewClasses, log)
                log.call("🧪 Preview image saved: ${preview.name} (${count} boxes)")
            }
            return true
        }

        for (group in groups) {
            checkCancelled(cancelled)
            def pending = group.findAll { !covered.contains(it) }
            if (!pending) continue
            def content = wholePixels(pending.collect { boxes[it] })

            if (content.width > patchSize || content.height > patchSize) {
                for (annotation in pending) {
                    checkCancelled(cancelled)
                    if (covered.contains(annotation)) continue
                    def own = wholePixels([boxes[annotation]])
                    if (own.width > patchSize || own.height > patchSize) { oversized++; continue }
                    if (savePatch('individual', [annotation], own)) individualCount++
                }
                continue
            }

            if (savePatch('grouped', pending, content)) groupedCount++
        }

        log.call("🏁 Export completed.")
        log.call("🔢 Statistics:")
        log.call("  • Individual patches: ${individualCount}")
        log.call("  • Grouped patches: ${groupedCount}")
        log.call("  • Annotations covered by the patch of another annotation: ${coveredByOthers}")
        if (oversized)
            log.call("⚠️ Skipped ${oversized} annotation(s) larger than the patch.")
        if (cutBoxes)
            log.call("⚠️ The edge of the patch cuts ${cutBoxes} box(es), and no position avoided it: ${cutBoxes - unlabeledBoxes} labeled by their visible part, " +
                    "${unlabeledBoxes} left unlabeled because less than ${(int)(PatchLabels.MIN_VISIBLE_FRACTION * 100)}% was visible.")
        int pendingAbnormal = stoppedByAbnormal.count { !covered.contains(it) }
        if (skippedAbnormal)
            log.call("⚠️ Skipped ${skippedAbnormal} patch(es) because every position shows an abnormal cell not included in ${config.classMap.displayName}. ${pendingAbnormal} annotation(s) stay pending because of this.")
        if (patchesWithOmitted)
            log.call("⚠️ ${patchesWithOmitted} patch(es) show omitted annotations, which YOLO will treat as background.")

        return [individual: individualCount, grouped: groupedCount, omitted: omitted, unclassified: unclassified, outside: outside,
                oversized: oversized, coveredByOthers: coveredByOthers, cutBoxes: cutBoxes, unlabeledBoxes: unlabeledBoxes, repositioned: repositioned, patchesWithOmitted: patchesWithOmitted, skippedAbnormal: skippedAbnormal, pendingAbnormal: pendingAbnormal]
    }
}
