# SavIA for QuPath · Whole-slide images to object detection datasets

Export image patches and bounding-box labels for object detection. Labels are written in YOLO format.

SavIA works from the annotations of the active whole-slide image (WSI). It runs inside QuPath and can generate annotated copies for visual review without Python, OpenCV or NumPy.

**Requirements** · QuPath 0.7.0 or later in the 0.7 series. Tested with 0.7.0 and 0.7.1.

[Install via the catalog](https://github.com/SavIA-Lab/savia-qupath-catalog#installation) · [Releases](https://github.com/SavIA-Lab/int-software-qupath-extension/releases) · [Export engine](src/main/groovy/qupath/ext/savia/ExportEngine.groovy) · [Tests](src/test/groovy/qupath/ext/savia)

## Project credits

- **[Andrés Felipe Cardona-Mendoza](https://github.com/ThePibe)** created & designed the workflow and wrote the [original Groovy script](src/test/resources/reference/original.groovy) for patch extraction and YOLO label generation.
- **[Santiago Lugo](https://github.com/SantyLugo)** integrated the script into a native extension using the official QuPath template.

**Scientific basis** · Cardona-Mendoza et al. describe the original prototype for generating and reviewing labeled patches from Pap smear slides in their [PACBB 2025 paper (Springer, 2026)](https://link.springer.com/chapter/10.1007/978-3-032-10634-6_1).

## Installation and first export

Use the [SavIA extension catalog](https://github.com/SavIA-Lab/savia-qupath-catalog) or install the JAR manually. For manual installation, download `qupath-extension-savia-1.0.0.jar` from the [releases page](https://github.com/SavIA-Lab/int-software-qupath-extension/releases), drag it onto QuPath and restart. Keep only one version installed. The host application supplies the QuPath, Groovy and ImageJ dependencies.

1. Open an image with classified annotations.
2. Choose **Extensions → SavIA → Export patches…**.
3. Under **Output folder**, choose an existing, writable folder. Start each dataset with an empty folder.
4. Under **Classes to export**, select **Project classes** or one of the [SavIA class maps](#class-maps). If the class list of the project has exactly the classes of a map, the window opens with that map selected. Otherwise, it opens with **Project classes**. The first line of the log says which one is used. Select a square **Patch size (px)**. The default is 640 pixels. For other sizes, enable **Custom size**.
5. Keep **Generate preview images** enabled to save copies with the boxes and class names drawn.
6. Optionally, fill in **Slide identity** to name the files with [study codes](#slide-identity).
7. Select **Export**. Keep the slide open and avoid editing it until the export finishes. Check the log and review the generated overlays.

## Output

Patches are saved as JPEG images. Labels are written in YOLO format: one `.txt` file per patch, and a `data.yaml` file with the class names.

| Path relative to the output folder | Contents |
| --- | --- |
| `<class>/<identity>/images/` | Original JPEG patches |
| `<class>/<identity>/labels/` | Matching `.txt` files in YOLO format, with one box per line |
| `<class>/<identity>/previews/` | Optional previews with boxes and class names, for visual review only |
| `patches.csv` | One row per patch: paths, classes, slide identity, position, size and magnification |
| `classes.properties` | Class IDs and names, one `id=name` entry per line, consecutive from 0 |
| `data.yaml` | The same classes in YOLO format, as a `names` block |
| `savia-map.properties` | Class map used by the dataset, and its version |
| `_records/` | Processing records and settings for each slide, and `slides.csv`, which links each identity to its image name |

Files are named `<identity>_<CLASS>_x<X>_y<Y>`, for example `HSIL/A02/images/A02_HSIL_x10998_y123803.jpg`. X and Y are the position of the patch in the slide, in pixels.

> **Do not share `_records/`.** It can contain the original names of the slides. Without study codes, those names also appear in folders, file names and `patches.csv`.

Each label row uses `class_id x_center y_center width height`, with coordinates normalized to the patch. For example, a 160 × 80 pixel box centered on a 640 × 640 patch with class ID 2 produces the following values.

```text
2 0.5 0.5 0.25 0.125
```

### Using the dataset for training

Add your own `train` and `val` entries to `data.yaml`. They must point to `images/` folders, for example `HSIL/A02/images`, never to the root of the dataset: the root also contains the previews. The `previews/` folders are for visual review and are not the `val` set.

Split training and validation sets by patient, not by patch. A cell can appear in several patches, and patches from one patient are not independent.

### patches.csv

| Columns | Contents |
| --- | --- |
| `image`, `label` | Paths relative to the dataset, with `/` separators |
| `class` | Class that decided the folder |
| `highest_squamous`, `highest_glandular` | Most severe class of each line in the patch. Empty if there is none, and always empty for Screening and project classes |
| `classes` | Number of boxes of each class, for example `HSIL:1;NILM:3` |
| `site`, `patient`, `slide`, `scanner`, `slide_id` | Study codes and the resulting identity |
| `x`, `y`, `patch_size`, `magnification` | Position and size in pixels, and slide magnification if known |

If you delete a patch by hand, delete its row too. Close the file in other programs before exporting.

## Slide identity

These optional codes replace the image name in folders and file names. **Use study codes. Never enter names, ID numbers or medical record numbers.**

| Field | Rule | Example |
| --- | --- | --- |
| Site | Letters A-Z | `A` |
| Patient | Digits. Leading zeros are kept | `02` |
| Slide | Optional. Digits | `2` |
| Scanner | Optional. Letters and digits, with at least one letter | `GT450` |

Site and Patient go together, and Slide and Scanner need both. The resulting identity is `A02`, `A02-2`, `A02-GT450` or `A02-2-GT450`. If all fields are empty, the identity is the image name in QuPath without its extension.

SavIA saves the codes in the image's metadata in the QuPath project and fills in the fields the next time. Without a project, or if it is read-only, the codes are used for that export only.

The export stops before writing any patch in these cases:

- Another slide in the dataset already uses that identity. Enter a different Slide number.
- The same slide was already exported to that dataset with another identity.
- The site already has that patient with a different number of zeros, such as `A2` and `A02`.

Slides are recognized by their image name in QuPath. Renaming an image after exporting it makes it look like another slide, and two slides with the same name look like one.

## Patch size and grouping

The optional calculator reads image magnification from metadata when available. You can also enter or edit it manually. Enter the encoder input size in pixels and its expected magnification.

```text
recommended patch size = round(encoder input size × image magnification / encoder magnification)
```

For a 224-pixel input at 20× and a slide scanned at 40×, the recommended crop is 448 pixels per side. Select **Use recommended size** to apply the result.

SavIA groups annotations of the same output class by distance to the first annotation in each group. The maximum distance is 62% of the patch size, rounded up. For each axis, the random offset ranges from zero to the difference between the patch size and the content extent, inclusive. Content that fills an axis has zero offset on that axis. The patch is then moved, if needed, to stay completely inside the slide, so cells near the edges are exported too.

If that position cuts another exported annotation or shows an [omitted abnormal cell](#labels-in-each-patch), SavIA checks every position that keeps the group complete. Among those that do not show the abnormal cell, it chooses at random one that cuts no annotation or, if there is none, one that cuts as few as possible.

If the slide is smaller than the patch in either direction, the export stops before writing anything. Annotations that cross the edge of the slide are clipped to it, and those completely outside are omitted and reported.

## Labels in each patch

Every exported annotation visible in a patch is labeled, including those of other classes, because YOLO treats unlabeled objects as background.

- The patch is moved to avoid cutting any box. When no position avoids it, a cut box is labeled by its visible part if that is at least 50% of its area, and counts for the preview, the folder and `patches.csv` like any other. If less is visible, it is not labeled and does not count. The log reports both numbers.
- An annotation that crosses the edge of the slide is clipped to it first. It is complete if the part inside the slide is complete in the patch.
- An annotation that is already complete and labeled in a saved patch does not originate another one, now or in a later export. If only part of a group is covered, the new patch is built around the rest and still labels every annotation visible in it. An annotation that was cut does not count as covered. The log reports how many annotations were covered by the patch of another. A cell can still appear in several patches, as a neighbor.
- A patch never shows 50% or more of an abnormal cell that the selected map omits, such as an AGC with Bethesda 6. It is moved to avoid it, and is not exported only if every position that keeps the group complete shows the cell. Abnormal means that Screening would report it as Positive. The annotations of that patch stay pending unless another patch covers them, and the log reports how many patches were skipped and how many annotations are still pending.
- Other omitted annotations, such as Endometrial or those without a class, are not labeled. The log reports how many patches show them.

### Folder of each patch

Each patch is saved once, in the folder of the **most severe class among its labels**, whichever cell originated it. A patch with NILM, LSIL and HSIL boxes goes to `HSIL/`. Boxes left unlabeled at the edge do not count.

Severity increases from top to bottom. Classes in the same row are tied.

| Level | Squamous | Glandular | Other |
| --- | --- | --- | --- |
| Benign | | | NILM, organisms and reactive changes. Negative in Screening |
| Endometrial | | | Endometrial |
| 1 | ASC-US | | |
| 2 | LSIL | | |
| 3 | ASC-H | AGC-NOS, Atypical-endocervical-NOS, Atypical-endometrial-NOS | |
| 4 | | AGC-FN, Atypical-endocervical-FN | |
| 5 | HSIL | AIS | |
| 6 | SCC | ADC and its subtypes | |
| Highest | | | Other-malignancy. Positive in Screening |

If the highest classes are tied, the class that originated the patch decides if it is one of them. Otherwise, the class closest to the originating annotation decides. This order is a SavIA criterion for organizing patches, not a clinical scale.

The severity of project classes is unknown, so those patches stay in the folder of the class that originated them.

## Class maps

The terminology follows Bethesda 2014. The maps are SavIA selections, not official versions. IDs are consecutive from 0, in the order shown.

| Map | Classes |
| --- | --- |
| **Screening** (3) | Negative, Positive, Endometrial |
| **Bethesda 6** (squamous) | NILM, ASC-US, LSIL, ASC-H, HSIL, SCC |
| **Bethesda glandular** (10) | NILM, ASC-US, LSIL, ASC-H, HSIL, SCC, AGC-NOS, AGC-FN, AIS, ADC |
| **Bethesda extended** (32) | The classes in the table below |

You can annotate with the extended classes and export to any map. Each map groups the detailed names as follows.

| Extended ID and class | Screening | Bethesda 6 | Glandular |
| --- | --- | --- | --- |
| 0 NILM | Negative | NILM | NILM |
| 1 ASC-US, 2 LSIL, 3 ASC-H, 4 HSIL, 5 SCC | Positive | same name | same name |
| 6 Atypical-endocervical-NOS, 7 Atypical-endometrial-NOS, 8 AGC-NOS | Positive | omitted | AGC-NOS |
| 9 Atypical-endocervical-FN, 10 AGC-FN | Positive | omitted | AGC-FN |
| 11 AIS | Positive | omitted | AIS |
| 12 ADC-endocervical, 13 ADC-endometrial, 14 ADC-extrauterine, 15 ADC-NOS | Positive | omitted | ADC |
| 16 Other-malignancy | Positive | omitted | omitted |
| 17 Endometrial | Endometrial | omitted | omitted |
| 18 Trichomonas, 19 Candida, 20 Actinomyces, 21 HSV, 22 CMV | Negative | NILM | NILM |
| 23 Squamous-metaplasia, 24 Keratotic-changes, 25 Tubal-metaplasia, 26 Atrophy, 27 Pregnancy-changes | Negative | NILM | NILM |
| 28 Reactive-inflammation, 29 Reactive-radiation, 30 Reactive-IUD, 31 Glandular-post-hysterectomy | Negative | NILM | NILM |

Omitted annotations are never converted to NILM. The log lists them by name with their counts. Specimen adequacy and shifts in flora are not included.

Annotations named `ADC`, the class of the glandular map, are exported as Positive with Screening and as ADC-NOS with Bethesda extended. Any other name outside the map is omitted and reported.

### Project classes

**Project classes** exports your own classes: those defined in the QuPath project and those assigned to annotations in the current image. Names are used as they are, without grouping. Existing IDs persist across images and new classes receive new IDs. SavIA sanitizes folder names and adds the ID, as in `Tumor--2`. If you edited `data.yaml`, it is not updated when classes are added, and the log tells you so.

### Setting the classes of a project

Select a map and then **Set project classes**. The class list of the project is replaced: only **None** and the classes of that map remain, in the order of the map and with its colors. The default QuPath classes, the classes of other maps and your own classes are removed from the list, and the log names them. The list is saved in the project. Selecting a map without pressing the button changes nothing, and the button is disabled for **Project classes**.

Annotations are never changed or deleted. If any annotation in the project has a class that is not in the new list, the log shows the class, how many annotations have it and how the map exports it. For example, with Screening, `HSIL` annotations stay as they are and are exported as Positive.

Colors belong to the class, so annotations of a class of the map are displayed with the color of the map.

### One folder per map

Each output folder belongs to one map and version. The export stops if the folder is not empty and was created with another map, or has no `savia-map.properties`. Datasets exported with development versions are not compatible.

## Reviewing exported labels

The [preview renderer](src/main/groovy/qupath/ext/savia/PreviewRenderer.groovy) reads each new JPEG and its YOLO text file and writes a separate preview with two-pixel boxes and class names. Each box uses the color of its class in the QuPath class list. A class that is not in the list uses the color of its annotations or, for the output classes of a map, the color that **Set project classes** would give it. Names are always inside the image; in small patches, long names use a smaller font or are shortened. The training JPEG stays untouched. Coordinate conversion and edge clipping are preserved. Font rendering, line drawing and JPEG compression may differ from the earlier Python validator.

The renderer logs and skips malformed rows, non-finite coordinates and non-positive dimensions. Read or write failures stop the preview step and leave files already written in place. Visual inspection can reveal alignment errors but cannot establish whether each class assignment is correct.

Previews are generated only for newly processed patches. Enabling previews later will not recreate previews for entries already recorded as processed. Choose a fresh folder for a complete export.

## Known limitations

- Export processes only the active image and leaves annotations unchanged. Grouping, and which annotations originate a patch, depend on annotation order.
- If a group exceeds the patch size, SavIA processes its annotations individually. Individual annotations larger than the patch are skipped, and the log reports how many.
- The processing log skips previously recorded IDs. Changing patch size triggers reprocessing without removing the patches of the previous size. Changes to annotation geometry or class do not automatically invalidate the log. Annotations added later are not labeled in patches exported earlier.
- A patch exported again at the same position replaces the earlier one.
- Review the log after image or label errors. A patch that could not be saved leaves no files, and its annotations stay pending.
- Cancellation is checked between patches. Patches already saved remain on disk, with their rows in `patches.csv`.
- Users select paths through the interface. The operating system determines permissions and group ownership. Auxiliary maintenance and snapshot scripts are outside this release.

## Build and testing

Use JDK 25 with access to the Maven repositories for the initial build.

```bash
./gradlew clean build
```

Install `build/libs/qupath-extension-savia-1.0.0.jar`. The `sources` and `javadoc` JARs are for development and documentation.

JUnit tests cover the IDs, grouped names and omissions of each class map, incompatible output folders, class files, labels of neighboring annotations, the severity order and folder of each patch, slide identities and their conflicts, `patches.csv`, grouping, random margins across patch sizes, patch positions that avoid cutting annotations, cells at the corners and edges of the slide, YOLO normalization, JPEG export, processing logs, rebuilds after resizing, fallback behavior, configuration and cancellation. A differential test runs the original script in memory with a controlled seed and compares regions, JPEGs, labels and records. The test harness substitutes file and record names, paths and external side effects.

Additional tests cover multiple boxes, boundary conditions, invalid labels, retention of the original JPEG, preview generation without Python, preview colors and names, replacement of the project class list, its order and colors, annotations left unchanged, and persistence after reopening a project.

The tests use QuPath regions of interest and a synthetic image server. Verify installation in the QuPath interface and compare output on a real WSI separately.
