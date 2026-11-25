package qupath.ext.savia
import javafx.application.Platform
import javafx.concurrent.Task
import javafx.geometry.Insets
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.*
import qupath.lib.common.Version
import qupath.lib.gui.QuPathGUI
import qupath.lib.gui.extensions.QuPathExtension
import org.slf4j.LoggerFactory

class SaviaExtension implements QuPathExtension {
    private boolean installed
    private Stage stage
    String getName() { 'SavIA — Exportación YOLO' }
    String getDescription() { 'Exporta parches y etiquetas YOLO desde anotaciones de la imagen activa' }
    Version getQuPathVersion() { Version.parse('0.7.0') }
    void installExtension(QuPathGUI qupath) {
        if (installed) return
        installed = true
        def item = new MenuItem('Exportar parches YOLO…')
        item.setOnAction { open(qupath) }
        qupath.getMenu('Extensions>SavIA', true).items.add(item)
    }
    private void open(QuPathGUI qupath) {
        if (stage) { stage.show(); stage.toFront(); return }
        stage = new Stage(); stage.initOwner(qupath.stage); stage.title = name
        def output = new TextField(); output.editable = false
        def size = new TextField('640')
        def distance = new TextField('400')
        def validation = new CheckBox('Generar imágenes de validación'); validation.selected = true
        def permissions = new CheckBox('Aplicar permisos POSIX 770')
        def gid = new TextField(); gid.promptText = 'Opcional; grupo numérico'
        def grid = new GridPane(hgap: 10, vgap: 10)
        def controls = []
        def add = { int row, String label, Control control ->
            grid.add(new Label(label), 0, row); grid.add(control, 1, row); controls.add(control)
            GridPane.setHgrow(control, Priority.ALWAYS)
        }
        add(0, 'Carpeta de salida', output)
        def chooseOutput = new Button('Seleccionar…')
        chooseOutput.setOnAction {
            def folder = new DirectoryChooser(title: 'Seleccionar carpeta del dataset').showDialog(stage)
            if (folder) output.text = folder.absolutePath
        }
        grid.add(chooseOutput, 2, 0); controls.add(chooseOutput)
        add(1, 'Tamaño del parche (px)', size)
        add(2, 'Distancia de agrupación (px)', distance)
        grid.add(validation, 1, 3); controls.add(validation)
        grid.add(permissions, 1, 4); controls.add(permissions)
        add(5, 'GID para chgrp', gid)
        def classSource = new ComboBox<String>()
        classSource.items.addAll('Clases del proyecto', 'Papanicolaou (SavIA)')
        classSource.selectionModel.selectFirst()
        add(6, 'Clases para exportar', classSource)
        def importClasses = new Button('Agregar clases SavIA al proyecto')
        grid.add(importClasses, 1, 7); controls.add(importClasses)
        def margin = new Label('El desplazamiento máximo es tamaño del parche menos tamaño del contenido, por eje.')
        margin.wrapText = true
        def logs = new TextArea(); logs.editable = false; logs.prefRowCount = 12
        def progress = new ProgressIndicator(0); progress.prefWidth = 24; progress.prefHeight = 24
        def status = new Label('Preparado. Se procesará la imagen activa.')
        importClasses.setOnAction {
            try {
                if (qupath.isReadOnly()) throw new IllegalArgumentException('El proyecto está en modo de solo lectura')
                def result = ClassImporter.importInto(qupath.project, qupath.availablePathClasses)
                status.text = "Clases guardadas: ${result.added} agregadas; ${result.existing} ya existían."
                logs.appendText(status.text + '\n')
            } catch (Exception error) {
                LoggerFactory.getLogger(SaviaExtension).error('No se pudieron guardar las clases', error)
                new Alert(Alert.AlertType.ERROR, 'No se pudo completar la importación: ' + (error.message ?: error.toString()), ButtonType.OK).showAndWait()
            }
        }
        def run = new Button('Exportar'); def cancel = new Button('Cancelar'); cancel.disable = true
        // Cooperative cancellation finishes the current file before releasing the image server.
        def cancelRequested = new java.util.concurrent.atomic.AtomicBoolean(false)
        def busy = new java.util.concurrent.atomic.AtomicBoolean(false)
        cancel.setOnAction { cancelRequested.set(true); status.text = 'Cancelando…' }
        run.setOnAction {
            try {
                def imageData = qupath.imageData
                if (!imageData) throw new IllegalArgumentException('Abra una imagen antes de exportar')
                def config = new ExportConfig(outputDirectory: output.text ? new File(output.text) : null,
                    patchSize: Integer.parseInt(size.text.trim()), groupingDistance: Integer.parseInt(distance.text.trim()),
                    validationEnabled: validation.selected,
                    posixPermissions: permissions.selected, groupId: gid.text.trim())
                if (classSource.selectionModel.selectedIndex == 0) {
                    def projectClasses = qupath.project?.getPathClasses() ?: qupath.availablePathClasses
                    config.projectClassNames = projectClasses.collect { it?.toString()?.trim() }.findAll { it }
                }
                config.validate()
                def annotations = new ArrayList(imageData.hierarchy.annotationObjects)
                if (!annotations) throw new IllegalArgumentException('La imagen no contiene anotaciones')
                logs.clear(); cancelRequested.set(false); busy.set(true)
                controls.each { it.disable = true }; run.disable = true; cancel.disable = false; progress.progress = -1
                status.text = 'Exportando; mantenga abierta la imagen actual.'
                Task task = new Task() {
                    protected Object call() {
                        new ExportEngine().run(imageData, annotations, config, { message ->
                            LoggerFactory.getLogger(SaviaExtension).info(message.toString())
                            Platform.runLater { logs.appendText(message.toString() + '\n') }
                        }, { cancelRequested.get() })
                    }
                }
                def finish = {
                    busy.set(false); controls.each { it.disable = false }; run.disable = false; cancel.disable = true; progress.progress = 0
                }
                task.setOnSucceeded { finish(); status.text = "Completado: ${task.value.individual} individuales, ${task.value.grouped} grupales." }
                task.setOnFailed {
                    finish()
                    status.text = task.exception instanceof java.util.concurrent.CancellationException ? 'Cancelado; se conservan los archivos ya escritos.' : 'Error: ' + task.exception.message
                    LoggerFactory.getLogger(SaviaExtension).error('Exportación interrumpida', task.exception)
                }
                def thread = new Thread(task, 'savia-yolo-export'); thread.daemon = true; thread.start()
            } catch (Exception error) {
                new Alert(Alert.AlertType.ERROR, error.message ?: error.toString(), ButtonType.OK).showAndWait()
            }
        }
        stage.setOnCloseRequest { event ->
            if (busy.get()) { event.consume(); status.text = 'Cancele la exportación antes de cerrar esta ventana.' }
        }
        def box = new VBox(12, grid, margin, new HBox(10, run, cancel, progress), status, logs)
        box.padding = new Insets(16); VBox.setVgrow(logs, Priority.ALWAYS)
        stage.scene = new Scene(box, 830, 650); stage.show()
    }
}
