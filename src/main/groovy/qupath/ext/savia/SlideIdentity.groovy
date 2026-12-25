package qupath.ext.savia

/** Optional study codes that replace the image name in folders and file names, for example A02-2-GT450. */
class SlideIdentity {
    static final String PRIVACY_NOTE = 'Use study codes. Never enter names, ID numbers or medical record numbers.'
    private static final String METADATA_PREFIX = 'SavIA '
    private static final List<String> FIELDS = ['site', 'patient', 'slide', 'scanner']
    private static final String SLIDE_EXTENSIONS =
            /(?i)(\.ome)?\.(svs|svslide|ndpi|vms|vmu|mrxs|scn|bif|vsi|czi|lif|nd2|dcm|isyntax|qptiff|tiff?|btf|zarr|jp2|jpe?g|png|bmp)$/

    String site = ''
    String patient = ''
    String slide = ''
    String scanner = ''

    boolean isEmpty() { FIELDS.every { !this[it] } }

    void validate() {
        if (isEmpty()) return
        if (!site || !patient)
            throw new IllegalArgumentException('Slide identity: enter both Site and Patient, or leave all fields empty.')
        if (!(site ==~ /[A-Za-z]+/)) throw new IllegalArgumentException('Site can only contain letters (A-Z).')
        if (!(patient ==~ /[0-9]+/)) throw new IllegalArgumentException('Patient can only contain digits.')
        if (slide && !(slide ==~ /[0-9]+/)) throw new IllegalArgumentException('Slide can only contain digits.')
        if (scanner && !(scanner ==~ /[A-Za-z0-9]*[A-Za-z][A-Za-z0-9]*/))
            throw new IllegalArgumentException('Scanner can only contain letters and digits, with at least one letter.')
    }

    /** Study codes, or the image name without its extension if there are none. */
    String idFor(String imageName) {
        if (!isEmpty()) return [site + patient, slide, scanner].findAll { it }.join('-')
        // Characters that are not valid in file names would break the output paths.
        return imageName.replaceFirst(SLIDE_EXTENSIONS, '').replaceAll(/[\\\/:*?"<>|\p{Cntrl}]/, '-').trim()
    }

    static SlideIdentity fromMetadata(Map<String, String> metadata) {
        new SlideIdentity(FIELDS.collectEntries { [it, metadata?.get(METADATA_PREFIX + it) ?: ''] })
    }

    /** Store the codes in the metadata of a project entry. Empty codes are removed. Returns true if anything changed. */
    boolean saveTo(Map<String, String> metadata) {
        boolean changed = false
        FIELDS.each { field ->
            String key = METADATA_PREFIX + field
            if ((metadata.get(key) ?: '') == this[field]) return
            if (this[field]) metadata.put(key, this[field])
            else metadata.remove(key)
            changed = true
        }
        return changed
    }
}
