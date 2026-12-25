package qupath.ext.savia

/**
 * SavIA class maps. The terminology follows Bethesda 2014, but the maps are SavIA selections, not official versions.
 * Increase a map's version whenever its classes, their order or its grouping change.
 */
class ClassCatalog {
    private static final List<String> SQUAMOUS = ['ASC-US', 'LSIL', 'ASC-H', 'HSIL', 'SCC']
    private static final List<String> AGC_NOS = ['Atypical-endocervical-NOS', 'Atypical-endometrial-NOS', 'AGC-NOS']
    private static final List<String> AGC_FN = ['Atypical-endocervical-FN', 'AGC-FN']
    private static final List<String> ADENOCARCINOMA = ['ADC-endocervical', 'ADC-endometrial', 'ADC-extrauterine', 'ADC-NOS']
    /** Organisms and non-neoplastic findings: negative for intraepithelial lesion or malignancy. */
    private static final List<String> NON_NEOPLASTIC = [
            'Trichomonas', 'Candida', 'Actinomyces', 'HSV', 'CMV',
            'Squamous-metaplasia', 'Keratotic-changes', 'Tubal-metaplasia', 'Atrophy', 'Pregnancy-changes',
            'Reactive-inflammation', 'Reactive-radiation', 'Reactive-IUD', 'Glandular-post-hysterectomy']

    static final ClassMap SCREENING = new ClassMap('screening', 'Screening (3 classes)', 1,
            ['Negative', 'Positive', 'Endometrial'],
            group('Negative', ['NILM'] + NON_NEOPLASTIC) +
            group('Positive', SQUAMOUS + AGC_NOS + AGC_FN + ['AIS'] + ADENOCARCINOMA + ['Other-malignancy']))

    static final ClassMap BETHESDA_6 = new ClassMap('bethesda-6', 'Bethesda 6 (squamous)', 1,
            ['NILM'] + SQUAMOUS,
            group('NILM', NON_NEOPLASTIC))

    static final ClassMap BETHESDA_GLANDULAR = new ClassMap('bethesda-glandular', 'Bethesda glandular (10 classes)', 1,
            ['NILM'] + SQUAMOUS + ['AGC-NOS', 'AGC-FN', 'AIS', 'ADC'],
            group('NILM', NON_NEOPLASTIC) + group('AGC-NOS', AGC_NOS) +
            group('AGC-FN', AGC_FN) + group('ADC', ADENOCARCINOMA))

    private static final List<String> EXTENDED_CLASSES = ['NILM'] + SQUAMOUS + AGC_NOS + AGC_FN + ['AIS'] +
            ADENOCARCINOMA + ['Other-malignancy', 'Endometrial'] + NON_NEOPLASTIC

    static final ClassMap BETHESDA_EXTENDED = new ClassMap('bethesda-extended', 'Bethesda extended (32 classes)', 1,
            EXTENDED_CLASSES, EXTENDED_CLASSES.collectEntries { [it, it] })

    static final List<ClassMap> ALL = Collections.unmodifiableList(
            [SCREENING, BETHESDA_6, BETHESDA_GLANDULAR, BETHESDA_EXTENDED])

    /** Map with exactly these classes, in any order, or null if there is none. */
    static ClassMap matching(Collection<String> classNames) {
        def names = classNames as Set
        ALL.find { it.ids.keySet() == names }
    }

    private static Map<String, String> group(String output, List<String> names) {
        names.collectEntries { [it, output] }
    }

    /** Lesion classes of each line, used to report the most severe one in a patch. */
    static final Set<String> SQUAMOUS_LESIONS = Collections.unmodifiableSet(new LinkedHashSet<>(SQUAMOUS))
    static final Set<String> GLANDULAR_LESIONS = Collections.unmodifiableSet(
            new LinkedHashSet<>(AGC_NOS + AGC_FN + ['AIS', 'ADC'] + ADENOCARCINOMA))

    /**
     * Severity of every output class, from least to most severe. Classes with the same value are tied.
     * It is defined here and never derived from the class ID.
     */
    static final Map<String, Integer> SEVERITY = Collections.unmodifiableMap(severityLevels([
            ['Negative', 'NILM'] + NON_NEOPLASTIC,
            ['Endometrial'],
            ['ASC-US'],
            ['LSIL'],
            ['ASC-H'] + AGC_NOS,
            AGC_FN,
            ['HSIL', 'AIS'],
            ['SCC', 'ADC'] + ADENOCARCINOMA,
            ['Other-malignancy', 'Positive']]))

    private static Map<String, Integer> severityLevels(List<List<String>> levels) {
        Map<String, Integer> severity = [:]
        levels.eachWithIndex { names, level -> names.each { severity[it] = level } }
        return severity
    }

    /** True for classes that the Screening map reports as Positive. */
    static boolean isAbnormal(String annotationClass) {
        SCREENING.outputClass(annotationClass) == 'Positive'
    }
}
