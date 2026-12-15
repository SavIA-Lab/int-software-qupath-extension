# SavIA for QuPath · Whole-slide images to YOLO datasets

SavIA turns annotations on an active whole-slide image (WSI) into JPEG patches and normalized YOLO bounding boxes for object detection. It runs inside QuPath 0.7.0 and can generate annotated copies for visual review without Python, OpenCV or NumPy.

[Install via the catalog](https://github.com/SavIA-Lab/savia-qupath-catalog#installation) · [Releases](https://github.com/SavIA-Lab/int-software-qupath-extension/releases) · [Export engine](src/main/groovy/qupath/ext/savia/ExportEngine.groovy) · [Tests](src/test/groovy/qupath/ext/savia)

## Project credits

**[Andrés Felipe Cardona-Mendoza](https://github.com/ThePibe)** created and designed SavIA for QuPath and developed the original Groovy scripts and core dataset export algorithms. His implementation groups annotations, extracts image patches and converts bounding boxes into normalized YOLO labels.

**Santiago Lugo** integrated the original implementation into a native QuPath extension as part of his internship.

The repository includes the [original reference script](src/test/resources/reference/original.groovy) and the [compiled Groovy implementation](src/main/groovy/qupath/ext/savia/ExportEngine.groovy). The extension uses the official QuPath extension template.

## Installation and first export

Use the [SavIA extension catalog](https://github.com/SavIA-Lab/savia-qupath-catalog) or install the JAR manually. For manual installation, close QuPath and replace the previous SavIA JAR in the extensions folder with `qupath-extension-savia-0.4.0.jar`. Alternatively, drag the JAR onto QuPath and restart. Keep only one version installed. The host application supplies the QuPath, Groovy and ImageJ dependencies.

1. Open an image with classified annotations.
2. Choose **Extensions → SavIA → Exportar parches YOLO…**. The extension's controls currently use Spanish labels.
3. Choose an existing, writable output folder. Start with an empty folder for a new project-class dataset.
4. Select a class mode and a square patch size. The default is 640 pixels. For other sizes, enable **Tamaño personalizado** (custom size).
5. Keep **Generar imágenes de validación** (generate validation images) enabled to save copies with green boxes and class IDs.
6. Select **Exportar** (export). Keep the slide open and avoid editing it until the export finishes. Check the log and review the generated overlays.

## Output

| Path relative to the output folder | Contents |
| --- | --- |
| `<class>/<image>/images/` | Original JPEG patches |
| `<class>/<image>/labels/` | Matching text files with one YOLO box per line |
| `<class>/<image>/validation/` | Optional previews with boxes and class IDs |
| `_registros/` | Processing records and configuration for each image |
| `classes.properties` | Persistent class mapping in project-class mode |

Each label row uses `class_id x_center y_center width height`, with coordinates normalized to the patch. For example, a 160 × 80 pixel box centered on a 640 × 640 patch with class ID 2 produces the following values.

```text
2 0.5 0.5 0.25 0.125
```

## Patch size and grouping

The optional calculator reads image magnification from metadata when available. You can also enter or edit it manually. Enter the encoder input size in pixels and its expected magnification.

```text
recommended patch size = round(encoder input size × image magnification / encoder magnification)
```

For a 224-pixel input at 20× and a slide scanned at 40×, the recommended crop is 448 pixels per side. Select **Usar tamaño recomendado** to apply the result.

SavIA groups annotations of the same class by distance to the first annotation in each group. The maximum distance is 62% of the patch size, rounded up. For each axis, the random offset ranges from zero to the difference between the patch size and the content extent, inclusive. Content that fills an axis has zero offset on that axis.

## Class mappings

- **Clases del proyecto** (project classes) uses the classes defined in QuPath and those assigned to annotations in the active image. Assign classes before exporting. The log reports skipped unclassified annotations.
- **Papanicolaou (SavIA)** uses the original 34-class preset and preserves the IDs and output folders from v0.2.0.

Use a separate output folder for each mode. In project-class mode, keep `classes.properties` with the dataset. Existing IDs persist across images and newly encountered classes receive new IDs. SavIA sanitizes folder names, uses names such as `Tumor--2` and respects existing `class-<id>` folders when resuming.

To import the preset into an editable project, select **Agregar clases SavIA al proyecto** (add SavIA classes). This adds missing entries, preserves other classes and existing colors, saves the project and reports counts. Running the import again avoids duplicates. The import does not create objects or reclassify annotations. Preset IDs 0–33 follow the shared map independently of the display order in QuPath.

## Reviewing exported labels

The [validation renderer](src/main/groovy/qupath/ext/savia/ValidationRenderer.groovy) reads each new JPEG and its YOLO text file and writes a separate preview with green two-pixel boxes and class IDs. The training JPEG stays untouched. Coordinate conversion and edge clipping are preserved. Font rendering, line drawing and JPEG compression may differ from the earlier Python validator.

The renderer logs and skips malformed rows, non-finite coordinates and non-positive dimensions. Read or write failures stop the validation step and leave files already written in place. Visual inspection can reveal alignment errors but cannot establish whether each class assignment is correct.

Previews are generated only for newly processed patches. Enabling validation later will not recreate previews for entries already recorded as processed. Choose a fresh folder for a complete export.

## Known limitations

- Export processes only the active image and leaves annotations unchanged. Grouping depends on annotation order. A patch can contain multiple boxes of the same class.
- If a group exceeds the patch size, SavIA processes its annotations individually. Individual annotations larger than the patch are skipped.
- The processing log skips previously recorded IDs. Changing patch size or grouping distance triggers reprocessing without removing old files. Changes to annotation geometry or class do not automatically invalidate the log.
- Grouped crops can request negative coordinates or extend beyond the right or bottom edge. The image server determines how these requests are handled. Filename collisions can overwrite existing patches.
- Review the log after image or label errors. A failed label write can leave an annotation marked as processed.
- Cancellation is checked between patches and between labels during preview generation. Files already written remain on disk.
- Users select paths through the interface. The operating system determines permissions and group ownership. Auxiliary maintenance and snapshot scripts are outside this release.

## Build and testing

Use JDK 25 with access to the Maven repositories for the initial build.

```bash
./gradlew clean build
```

Install `build/libs/qupath-extension-savia-0.4.0.jar`. The `sources` and `javadoc` JARs are for development and documentation.

JUnit tests cover grouping, random margins across patch sizes, YOLO normalization, JPEG export, processing logs, rebuilds after resizing, fallback behavior, configuration and cancellation. A differential test runs the reference script in memory with a controlled seed and compares regions, JPEGs, labels and logs. The test harness substitutes paths and external side effects.

Additional tests cover multiple boxes, boundary conditions, invalid labels, retention of the original JPEG, preview generation without Python, duplicate-free class import, color preservation and persistence after reopening a project.

The tests use QuPath regions of interest and a synthetic image server. Verify installation in the QuPath interface and compare output on a real WSI separately.
