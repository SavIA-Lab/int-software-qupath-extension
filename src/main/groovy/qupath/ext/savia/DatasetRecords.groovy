package qupath.ext.savia

import java.nio.file.Path

/** CSV files that describe the slides and patches of a dataset. */
class DatasetRecords {
    static final String RECORDS_FOLDER = '_records'
    static final String SLIDES_FILENAME = 'slides.csv'
    static final String PATCHES_FILENAME = 'patches.csv'
    static final List<String> SLIDE_COLUMNS = ['slide_id', 'wsi_name', 'site', 'patient', 'slide', 'scanner']
    static final List<String> PATCH_COLUMNS = ['image', 'label', 'class', 'highest_squamous', 'highest_glandular', 'classes',
            'site', 'patient', 'slide', 'scanner', 'slide_id', 'x', 'y', 'patch_size', 'magnification']

    static CsvTable slides(File root) {
        new CsvTable(root.toPath().resolve(RECORDS_FOLDER).resolve(SLIDES_FILENAME), SLIDE_COLUMNS, { it.slide_id })
    }

    static CsvTable patches(File root) {
        new CsvTable(root.toPath().resolve(PATCHES_FILENAME), PATCH_COLUMNS, { it.image })
    }

    /** Stop if this slide conflicts with those already in the dataset. Case is ignored because some file systems ignore it. */
    static void checkIdentity(CsvTable slides, String slideId, String wsiName, SlideIdentity identity) {
        slides.rows.each { row ->
            boolean sameId = row.slide_id.equalsIgnoreCase(slideId)
            if (sameId && row.wsi_name != wsiName)
                throw new IllegalArgumentException("Another slide in this dataset (${row.wsi_name}) already uses the identity ${row.slide_id}. " +
                        (identity.isEmpty() ? 'Enter Site, Patient and Slide to tell them apart.' : 'Enter a different Slide number.'))
            if (row.wsi_name == wsiName && row.slide_id != slideId)
                throw new IllegalArgumentException("This slide was already exported to this dataset as ${row.slide_id}. Use that identity or choose another folder.")
            if (identity.site && row.site.equalsIgnoreCase(identity.site) && row.patient != identity.patient &&
                    withoutZeros(row.patient) == withoutZeros(identity.patient))
                throw new IllegalArgumentException("Site ${row.site} already has this patient as ${row.patient}, not ${identity.patient}. Use the same number of zeros.")
        }
    }

    private static String withoutZeros(String number) { number.replaceFirst(/^0+/, '') }
}
