package qupath.ext.savia

/** One source of truth: class names are QuPath labels; IDs belong to YOLO export. */
class ClassCatalog {
    static final Map<String, Integer> YOLO_IDS = Collections.unmodifiableMap([
            "BS_UNC": 0, "PBS_UNC": 1, "INT_UNC": 2, "SUP_UNC": 3, "MET_UNC": 4,
            "LEUC_UNC": 5, "BS_AGP": 6, "PBS_AGP": 7, "INT_AGP": 8, "SUP_AGP": 9,
            "MET_AGP": 10, "LEUC_AGP": 11, "EC_GL": 12, "EM_GL": 13, "GLA_GL": 14,
            "MC": 15, "DC": 16, "CRCT": 17, "ASC-US_UNC": 18, "ASC-H_UNC": 19,
            "LSIL_UNC": 20, "HSIL_UNC": 21, "SCC-NQ_UNC": 22, "SCC-QRT_UNC": 23,
            "ACG_NOS": 24, "ADC": 25, "ASC-US_AGP": 26, "ASC-H_AGP": 27,
            "LSIL_AGP": 28, "HSIL_AGP": 29, "SCC-NQ_AGP": 30, "SCC-QRT_AGP": 31,
            "CND": 32, "TRI": 33
        ])
}
