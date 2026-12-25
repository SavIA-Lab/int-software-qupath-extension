package qupath.ext.savia

import org.junit.jupiter.api.Test
import static org.junit.jupiter.api.Assertions.*

class ClassCatalogTest {
    static final List<String> SQUAMOUS = ['ASC-US', 'LSIL', 'ASC-H', 'HSIL', 'SCC']
    static final List<String> NON_NEOPLASTIC = ['Trichomonas', 'Candida', 'Actinomyces', 'HSV', 'CMV',
            'Squamous-metaplasia', 'Keratotic-changes', 'Tubal-metaplasia', 'Atrophy', 'Pregnancy-changes',
            'Reactive-inflammation', 'Reactive-radiation', 'Reactive-IUD', 'Glandular-post-hysterectomy']
    static final List<String> EXTENDED = ['NILM', 'ASC-US', 'LSIL', 'ASC-H', 'HSIL', 'SCC',
            'Atypical-endocervical-NOS', 'Atypical-endometrial-NOS', 'AGC-NOS', 'Atypical-endocervical-FN', 'AGC-FN',
            'AIS', 'ADC-endocervical', 'ADC-endometrial', 'ADC-extrauterine', 'ADC-NOS', 'Other-malignancy',
            'Endometrial'] + NON_NEOPLASTIC

    /** Check IDs and the output of every extended name; names missing from expected must be omitted. */
    static void check(ClassMap map, List<String> classes, Map<String, String> expected) {
        assertEquals(classes, map.classNames)
        assertEquals((0..<classes.size()).toList(), map.ids.values().toList())
        EXTENDED.each { assertEquals(expected[it], map.outputClass(it), "${map.id}: ${it}") }
        classes.each { assertEquals(it, map.outputClass(it)) }
        [null, '', 'Tumor', 'nilm', 'Unknown-class'].each { assertNull(map.outputClass(it)) }
        assertThrows(UnsupportedOperationException) { map.ids.put('new', 99) }
    }
    static Map<String, String> all(List<String> names, String output) { names.collectEntries { [it, output] } }

    @Test void screening() {
        def positive = EXTENDED[1..16]
        check(ClassCatalog.SCREENING, ['Negative', 'Positive', 'Endometrial'],
                all(['NILM'] + NON_NEOPLASTIC, 'Negative') + all(positive, 'Positive') + ['Endometrial': 'Endometrial'])
        assertEquals('Positive', ClassCatalog.SCREENING.outputClass('ADC'))
    }
    @Test void bethesda6() {
        check(ClassCatalog.BETHESDA_6, ['NILM'] + SQUAMOUS,
                all(['NILM'] + NON_NEOPLASTIC, 'NILM') + SQUAMOUS.collectEntries { [it, it] })
        assertNull(ClassCatalog.BETHESDA_6.outputClass('ADC'))
    }
    @Test void bethesdaGlandular() {
        check(ClassCatalog.BETHESDA_GLANDULAR, ['NILM'] + SQUAMOUS + ['AGC-NOS', 'AGC-FN', 'AIS', 'ADC'],
                all(['NILM'] + NON_NEOPLASTIC, 'NILM') + SQUAMOUS.collectEntries { [it, it] } +
                all(EXTENDED[6..8], 'AGC-NOS') + all(EXTENDED[9..10], 'AGC-FN') + ['AIS': 'AIS'] + all(EXTENDED[12..15], 'ADC'))
    }
    @Test void bethesdaExtended() {
        assertEquals(32, EXTENDED.size())
        check(ClassCatalog.BETHESDA_EXTENDED, EXTENDED, EXTENDED.collectEntries { [it, it] })
        assertEquals('ADC-NOS', ClassCatalog.BETHESDA_EXTENDED.outputClass('ADC'))
    }

    @Test void everyClassOfEveryMapHasASeverity() {
        ClassCatalog.ALL.each { map -> map.classNames.each { assertNotNull(ClassCatalog.SEVERITY[it], "${map.id}: ${it}") } }
        def level = { ClassCatalog.SEVERITY[it] }
        [SQUAMOUS, ['AGC-NOS', 'AGC-FN', 'AIS', 'ADC'], ['Negative', 'Endometrial', 'Positive'],
         ['NILM', 'Endometrial', 'ASC-US'], ['SCC', 'Other-malignancy'], ['ASC-H', 'AGC-FN', 'HSIL']].each { order ->
            order.collate(2, 1, false).each { lower, higher -> assertTrue(level(lower) < level(higher), "${lower} < ${higher}") }
        }
        [['ASC-H'] + EXTENDED[6..8], EXTENDED[9..10], ['HSIL', 'AIS'], ['SCC', 'ADC'] + EXTENDED[12..15], ['NILM'] + NON_NEOPLASTIC].each { tied ->
            assertEquals(1, tied.collect(level).unique().size(), tied.toString())
        }
        assertEquals(SQUAMOUS as Set, ClassCatalog.SQUAMOUS_LESIONS)
        assertEquals((EXTENDED[6..15] + ['ADC']) as Set, ClassCatalog.GLANDULAR_LESIONS)
        assertThrows(UnsupportedOperationException) { ClassCatalog.SEVERITY.put('NILM', 9) }
    }
    @Test void abnormalClassesAreThoseScreeningReportsAsPositive() {
        (EXTENDED[1..16] + ['ADC', 'Positive']).each { assertTrue(ClassCatalog.isAbnormal(it), it) }
        (['NILM', 'Endometrial', 'Negative', 'Tumor', 'Unknown-class', null] + NON_NEOPLASTIC).each { assertFalse(ClassCatalog.isAbnormal(it)) }
    }
    @Test void recognizesTheMapOnlyFromItsExactClasses() {
        ClassCatalog.ALL.each { map ->
            assertSame(map, ClassCatalog.matching(map.classNames))
            assertSame(map, ClassCatalog.matching(map.classNames.reverse()))
            assertNull(ClassCatalog.matching(map.classNames.drop(1)))
            assertNull(ClassCatalog.matching(map.classNames + 'My class'))
            assertNull(ClassCatalog.matching(map.classNames*.toLowerCase()))
        }
        assertNull(ClassCatalog.matching([]))
        assertNull(ClassCatalog.matching(['Tumor', 'Stroma', 'Positive', 'Negative']))
    }
}
