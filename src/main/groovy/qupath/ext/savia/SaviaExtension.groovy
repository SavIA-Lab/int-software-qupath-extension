package qupath.ext.savia
import javafx.application.Platform
import javafx.concurrent.Task
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.*
import javafx.util.Duration
import qupath.lib.common.Version
import qupath.lib.gui.QuPathGUI
import qupath.lib.gui.extensions.QuPathExtension
import qupath.lib.objects.classes.PathClass
import org.slf4j.LoggerFactory

class SaviaExtension implements QuPathExtension {
    private boolean installed
    private Stage stage
    private Closure loadIdentity
    private Closure selectClasses
    String getName() { 'SavIA Patch Export' }
    String getDescription() { 'Export image patches and bounding-box labels for object detection. Labels are written in YOLO format.' }
    Version getQuPathVersion() { Version.parse('0.7.0') }
    void installExtension(QuPathGUI qupath) {
        if (installed) return
        installed = true
        def item = new MenuItem('Export patches…')
        item.setOnAction { open(qupath) }
        qupath.getMenu('Extensions>SavIA', true).items.add(item)
    }
    /** Small "?" that explains an option when the mouse is over it. */
    private static Label help(String text) {
        def tooltip = new Tooltip(text)
        tooltip.wrapText = true
        tooltip.maxWidth = 320
        // Without this, the tooltip takes the small bold font of the icon.
        tooltip.style = '-fx-font-size: 12px; -fx-font-weight: normal;'
        tooltip.showDelay = Duration.millis(200)
        tooltip.showDuration = Duration.INDEFINITE
        def icon = new Label('?')
        icon.tooltip = tooltip
        icon.accessibleText = text
        icon.alignment = Pos.CENTER
        icon.setMinSize(16, 16); icon.setPrefSize(16, 16)
        icon.style = '-fx-font-size: 10px; -fx-font-weight: bold; -fx-border-color: -fx-text-background-color; -fx-border-radius: 8; -fx-opacity: 0.7;'
        return icon
    }
    /** An option followed by its "?" icon. */
    private static HBox withHelp(Node option, String text) {
        def row = new HBox(6, option, help(text))
        row.alignment = Pos.CENTER_LEFT
        return row
    }
    private void open(QuPathGUI qupath) {
        if (stage) {
            if (!stage.showing) { loadIdentity(qupath.imageData); selectClasses() }
            stage.show(); stage.toFront(); return
        }
        def dialog = new Stage(); dialog.initOwner(qupath.stage); dialog.title = name
        def output = new TextField(); output.editable = false
        def size = new ComboBox<Integer>()
        size.items.setAll([224, 256, 448, 512, 640, 1024])
        size.value = 640
        def custom = new CheckBox('Custom size')
        def manualSize = new TextField()
        manualSize.promptText = 'Pixels'
        size.disableProperty().bind(custom.selectedProperty())
        manualSize.disableProperty().bind(custom.selectedProperty().not())
        def previews = new CheckBox('Generate preview images'); previews.selected = true
        def grid = new GridPane(hgap: 10, vgap: 10)
        def controls = []
        def add = { int row, Node label, Control control ->
            grid.add(label, 0, row); grid.add(control, 1, row); controls.add(control)
            GridPane.setHgrow(control, Priority.ALWAYS)
        }
        add(0, new Label('Output folder'), output)
        def chooseOutput = new Button('Browse…')
        chooseOutput.setOnAction {
            def folder = new DirectoryChooser(title: 'Select dataset folder').showDialog(dialog)
            if (folder) output.text = folder.absolutePath
        }
        grid.add(chooseOutput, 2, 0); controls.add(chooseOutput)
        def imageMagnification = new TextField()
        imageMagnification.promptText = 'Magnification (×)'
        def encoderSize = new TextField()
        def encoderMagnification = new TextField()
        def recommendation = new Label()
        def useRecommendation = new Button('Use recommended size')
        useRecommendation.disable = true
        Integer recommendedSize = null
        def updateRecommendation = {
            recommendedSize = null
            recommendation.text = ''
            if ([imageMagnification, encoderSize, encoderMagnification].every { it.text.trim() }) {
                try {
                    recommendedSize = ExportConfig.recommendedPatchSize(
                            Integer.parseInt(encoderSize.text.trim()),
                            new BigDecimal(imageMagnification.text.trim().replace(',', '.')),
                            new BigDecimal(encoderMagnification.text.trim().replace(',', '.')))
                    recommendation.text = "${recommendedSize} px"
                } catch (NumberFormatException ignored) {
                    recommendation.text = 'Enter valid numbers and a whole-number encoder size.'
                } catch (IllegalArgumentException error) {
                    recommendation.text = error.message
                }
            }
            useRecommendation.disable = recommendedSize == null
        }
        [imageMagnification, encoderSize, encoderMagnification].each { field ->
            field.textProperty().addListener { _, oldValue, newValue -> updateRecommendation() }
        }
        def loadMagnification = { imageData ->
            double magnification = imageData?.server?.metadata?.magnification ?: Double.NaN
            imageMagnification.text = Double.isFinite(magnification) && magnification > 0 ?
                    BigDecimal.valueOf(magnification).stripTrailingZeros().toPlainString() : ''
        }
        loadMagnification(qupath.imageData)
        qupath.imageDataProperty().addListener { _, oldImage, newImage -> loadMagnification(newImage) }
        useRecommendation.setOnAction {
            if (size.items.contains(recommendedSize)) {
                size.value = recommendedSize
                custom.selected = false
            } else {
                manualSize.text = recommendedSize.toString()
                custom.selected = true
            }
        }
        def calculatorFields = new GridPane(hgap: 10, vgap: 8)
        calculatorFields.addRow(0, withHelp(new Label('Image magnification (×)'), 'Magnification at which the slide was scanned, for example 40.'), imageMagnification)
        calculatorFields.addRow(1, withHelp(new Label('Encoder input size (px)'), 'Image size your model expects, in pixels.'), encoderSize)
        calculatorFields.addRow(2, withHelp(new Label('Encoder magnification (×)'), 'Magnification your model works at.'), encoderMagnification)
        calculatorFields.addRow(3, recommendation, useRecommendation)
        def calculator = new TitledPane('Recommended size calculator (optional)', calculatorFields)
        calculator.graphic = help("Suggests a patch size that matches your model's input at its magnification.")
        calculator.contentDisplay = ContentDisplay.RIGHT
        calculator.expanded = false
        grid.add(calculator, 0, 1, 3, 1); controls.add(calculator)

        def sizeControls = new VBox(6, size, withHelp(custom, 'Type a size that is not in the list.'), manualSize)
        grid.add(withHelp(new Label('Patch size (px)'), 'Width and height of each patch, at full slide resolution.'), 0, 2)
        grid.add(sizeControls, 1, 2); controls.add(sizeControls)
        grid.add(withHelp(previews, 'Patch copies with the boxes drawn, to check annotations. Not used for training.'), 1, 3); controls.add(previews)
        def classSource = new ComboBox<String>()
        classSource.items.addAll(['Project classes'] + ClassCatalog.ALL*.displayName)
        def projectClassNames = { ->
            def projectClasses = qupath.project?.getPathClasses() ?: qupath.availablePathClasses
            projectClasses.findAll { it != null && it != PathClass.NULL_CLASS }.collect { it.toString().trim() }.findAll { it }
        }
        // Open with the map whose classes are those of the project, if there is one.
        selectClasses = { ->
            classSource.selectionModel.select(ClassCatalog.ALL.indexOf(ClassCatalog.matching(projectClassNames())) + 1)
        }
        selectClasses()
        add(4, withHelp(new Label('Classes to export'), 'Your own project classes, or a fixed SavIA map for cervical cytology.'), classSource)
        // Null when the project classes are selected.
        def selectedMap = { ->
            int index = classSource.selectionModel.selectedIndex
            index > 0 ? ClassCatalog.ALL[index - 1] : null
        }
        def importClasses = new Button('Set project classes')
        importClasses.disableProperty().bind(classSource.selectionModel.selectedIndexProperty().lessThan(1))
        // The container is disabled during export because the button's own state is bound.
        def importControls = new HBox(importClasses)
        grid.add(withHelp(importControls, 'Replaces the project class list with the selected map. Annotations are not changed.'), 1, 5); controls.add(importControls)
        Map<String, TextField> identityFields = [:]
        def identityRow = new HBox(8)
        identityRow.alignment = Pos.CENTER_LEFT
        [site: ['Site', 'A', 'Code for the hospital or lab. Letters only.'],
         patient: ['Patient', '02', 'Study number of the patient. Digits only.'],
         slide: ['Slide (optional)', '2', 'Use it when a patient has more than one slide. Digits only.'],
         scanner: ['Scanner (optional)', 'GT450', 'Scanner model or code. Letters and digits, at least one letter, no spaces or hyphens.']].each { key, texts ->
            def field = new TextField(); field.promptText = texts[1]; field.prefColumnCount = 6
            identityFields[key] = field
            // When space is short, the field shrinks instead of the label.
            def label = new Label(texts[0]); label.minWidth = Region.USE_PREF_SIZE
            identityRow.children.addAll(withHelp(label, texts[2]), field)
        }
        def identityPane = new TitledPane('Slide identity (optional)', new VBox(8, identityRow, new Label(SlideIdentity.PRIVACY_NOTE)))
        identityPane.graphic = help('Study codes used in file and folder names instead of the slide name, to tell sites and patients apart.')
        identityPane.contentDisplay = ContentDisplay.RIGHT
        grid.add(identityPane, 0, 6, 3, 1); controls.add(identityPane)
        // Always replace all fields, so the codes of one slide are never used for the next.
        loadIdentity = { imageData ->
            def entry = imageData == null ? null : qupath.project?.getEntry(imageData)
            def identity = SlideIdentity.fromMetadata(entry?.getMetadata())
            identityFields.each { key, field -> field.text = identity[key] }
        }
        loadIdentity(qupath.imageData)
        qupath.imageDataProperty().addListener { _, oldImage, newImage -> loadIdentity(newImage) }
        def margin = new Label('The maximum offset on each axis is the patch size minus the content size.')
        margin.wrapText = true
        def marginRow = withHelp(margin, 'Each annotation, or group of nearby ones, is placed at a random position, so it is not always centered.')
        def logs = new TextArea(); logs.editable = false; logs.prefRowCount = 12
        def progress = new ProgressIndicator(0); progress.prefWidth = 24; progress.prefHeight = 24
        def status = new Label('Ready. The current image will be processed.')
        def run = new Button('Export'); def cancel = new Button('Cancel'); cancel.disable = true
        importClasses.setOnAction {
            try {
                if (qupath.isReadOnly()) throw new IllegalArgumentException('The project is read-only.')
                def project = qupath.project
                def classMap = selectedMap()
                def removed = ClassImporter.setClasses(project, qupath.availablePathClasses, classMap)
                status.text = "Project classes set to ${classMap.displayName}."
                logs.appendText(status.text + '\n')
                if (removed) logs.appendText("Removed from the list: ${removed.join(', ')}\n")
                // Annotations of the open images are copied here because they may have unsaved changes.
                Map<String, Collection> open = [:]
                qupath.allViewers*.imageData.findAll { it != null }.unique().eachWithIndex { imageData, index ->
                    open[project.getEntry(imageData)?.getID() ?: "outside-${index}".toString()] = new ArrayList(imageData.hierarchy.annotationObjects)
                }
                importControls.disable = true; run.disable = true
                def thread = new Thread({
                    List<String> lines
                    try {
                        lines = ClassImporter.reportOutside(project, open, classMap)
                    } catch (Exception error) {
                        LoggerFactory.getLogger(SaviaExtension).error('Could not check the annotations', error)
                        lines = ['⚠️ The annotations could not be checked: ' + (error.message ?: error.toString())]
                    }
                    Platform.runLater {
                        lines.each { logs.appendText(it + '\n') }
                        importControls.disable = false; run.disable = false
                    }
                }, 'savia-check-classes')
                thread.daemon = true; thread.start()
            } catch (Exception error) {
                LoggerFactory.getLogger(SaviaExtension).error('Could not set the classes', error)
                new Alert(Alert.AlertType.ERROR, 'Could not set the classes: ' + (error.message ?: error.toString()), ButtonType.OK).showAndWait()
            }
        }
        // Cooperative cancellation finishes the current file before releasing the image server.
        def cancelRequested = new java.util.concurrent.atomic.AtomicBoolean(false)
        def busy = new java.util.concurrent.atomic.AtomicBoolean(false)
        cancel.setOnAction { cancelRequested.set(true); status.text = 'Cancelling…' }
        run.setOnAction {
            try {
                def imageData = qupath.imageData
                if (!imageData) throw new IllegalArgumentException('Open an image before exporting.')
                def config = new ExportConfig(outputDirectory: output.text ? new File(output.text) : null,
                    patchSize: custom.selected ? Integer.parseInt(manualSize.text.trim()) : size.value,
                    previewsEnabled: previews.selected, classMap: selectedMap(),
                    identity: new SlideIdentity(identityFields.collectEntries { key, field -> [key, field.text?.trim() ?: ''] }))
                if (config.classMap == null) config.projectClassNames = projectClassNames()
                config.classColors = qupath.availablePathClasses.findAll { it?.color != null }.collectEntries { [it.toString().trim(), it.color] }
                config.validate()
                def annotations = new ArrayList(imageData.hierarchy.annotationObjects)
                if (!annotations) throw new IllegalArgumentException('The image has no annotations.')
                logs.clear()
                String warning = null
                def entry = qupath.project?.getEntry(imageData)
                if (entry != null && !qupath.isReadOnly()) {
                    try {
                        if (config.identity.saveTo(entry.getMetadata())) qupath.project.syncChanges()
                    } catch (Exception error) {
                        LoggerFactory.getLogger(SaviaExtension).warn('Could not save the slide identity', error)
                        warning = '⚠️ The slide identity could not be saved in the project. It will be used for this export only.'
                    }
                }
                cancelRequested.set(false); busy.set(true)
                controls.each { it.disable = true }; run.disable = true; cancel.disable = false; progress.progress = -1
                status.text = 'Exporting. Keep the current image open.'
                Task task = new Task() {
                    protected Object call() {
                        new ExportEngine().run(imageData, annotations, config, { message ->
                            LoggerFactory.getLogger(SaviaExtension).info(message.toString())
                            // The first line of the log is always the export mode.
                            String text = warning ? "${message}\n${warning}" : message.toString()
                            warning = null
                            Platform.runLater { logs.appendText(text + '\n') }
                        }, { cancelRequested.get() })
                    }
                }
                def finish = {
                    busy.set(false); controls.each { it.disable = false }; run.disable = false; cancel.disable = true; progress.progress = 0
                }
                task.setOnSucceeded { finish(); status.text = "Completed: ${task.value.individual} individual, ${task.value.grouped} grouped." }
                task.setOnFailed {
                    finish()
                    status.text = task.exception instanceof java.util.concurrent.CancellationException ? 'Cancelled. Files already written were kept.' : 'Error: ' + task.exception.message
                    LoggerFactory.getLogger(SaviaExtension).error('Export stopped', task.exception)
                }
                def thread = new Thread(task, 'savia-patch-export'); thread.daemon = true; thread.start()
            } catch (Exception error) {
                new Alert(Alert.AlertType.ERROR, error.message ?: error.toString(), ButtonType.OK).showAndWait()
            }
        }
        dialog.setOnCloseRequest { event ->
            if (busy.get()) { event.consume(); status.text = 'Cancel the export before closing this window.' }
        }
        def box = new VBox(12, grid, marginRow, new HBox(10, run, cancel, progress), status, logs)
        box.padding = new Insets(16); VBox.setVgrow(logs, Priority.ALWAYS)
        dialog.scene = new Scene(box, 830, 740)
        dialog.show()
        stage = dialog
    }
}
