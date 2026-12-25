package qupath.ext.savia

/** A fixed set of output classes. IDs are the positions in the list, so they always start at 0. */
class ClassMap {
    final String id
    final String displayName
    final int version
    final Map<String, Integer> ids
    private final Map<String, String> grouping

    /** @param grouping output class for each name of the extended map; names left out are omitted from export */
    ClassMap(String id, String displayName, int version, List<String> classes, Map<String, String> grouping) {
        this.id = id
        this.displayName = displayName
        this.version = version
        Map<String, Integer> positions = [:]
        classes.eachWithIndex { name, index -> positions[name] = index }
        this.ids = Collections.unmodifiableMap(positions)
        this.grouping = Collections.unmodifiableMap(new LinkedHashMap<>(grouping))
    }

    List<String> getClassNames() { ids.keySet().toList() }

    /** Output class for an annotation class, or null if this map does not include it. */
    String outputClass(String annotationClass) {
        if (!annotationClass) return null
        if (ids.containsKey(annotationClass)) return annotationClass
        // ADC is a class of the glandular map. The other maps treat it as its extended equivalent.
        return grouping[annotationClass == 'ADC' ? 'ADC-NOS' : annotationClass]
    }
}
