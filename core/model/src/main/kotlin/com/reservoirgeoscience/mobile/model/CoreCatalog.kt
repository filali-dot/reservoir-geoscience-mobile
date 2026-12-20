package com.reservoirgeoscience.mobile.model

/**
 * Code lists of the core description module of the Windows software
 * (LITH, LCOL, DEFW, GS, BASES, COLS, HCS, FEATS, COND, SMP, POR, TREND).
 * Keys are the ones stored in the files, so descriptions made on the phone
 * open unchanged in Windows.
 */
object CoreCatalog {
    data class Opt(val key: String, val label: String)
    data class FeatureGroup(val title: String, val items: List<Opt>)
    data class GrainSize(val key: String, val label: String, val width: Double, val carbonate: Boolean)

    val LITH = listOf(
        Opt("sand", "Sandstone / sand"), Opt("silt", "Siltstone"), Opt("mud", "Claystone / shale"),
        Opt("hetero", "Heterolithic (sand-mud)"), Opt("conglo", "Conglomerate / gravel"),
        Opt("lime", "Limestone"), Opt("dolo", "Dolomite"), Opt("marl", "Marl"),
        Opt("coal", "Coal"), Opt("evap", "Evaporite"),
        Opt("oolite", "Oolitic limestone"), Opt("biocl", "Bioclastic limestone"), Opt("reefl", "Reefal limestone (boundstone)"),
        Opt("chalk", "Chalk"), Opt("ldolo", "Dolomitic limestone"),
        Opt("sand_vf", "Sandstone – very fine"), Opt("sand_f", "Sandstone – fine"), Opt("sand_m", "Sandstone – medium"),
        Opt("sand_c", "Sandstone – coarse"), Opt("sand_vc", "Sandstone – very coarse"),
    )

    val LITH_COLOR = mapOf(
        "sand" to "#f4d35e", "sand_vf" to "#f7e7a8", "sand_f" to "#f4d35e", "sand_m" to "#e8b830", "sand_c" to "#d99a1e",
        "sand_vc" to "#c47a12", "silt" to "#d8c79a", "mud" to "#9fb0a8", "hetero" to "#c9c28f", "conglo" to "#e3a35c",
        "lime" to "#8fc3e8", "dolo" to "#b79ad6", "marl" to "#8fbf9f", "coal" to "#3a3a3a", "evap" to "#eaa3c4",
        "oolite" to "#6fb3e0", "biocl" to "#80a9d8", "reefl" to "#4f9fcf", "chalk" to "#cfe6f3", "ldolo" to "#9fb0e3",
    )

    /** Default column width (0–1) of a lithology when no grain size is entered (DEFW). */
    val LITH_WIDTH = mapOf(
        "sand" to .4, "sand_vf" to .2, "sand_f" to .3, "sand_m" to .45, "sand_c" to .65, "sand_vc" to .8, "silt" to .12,
        "mud" to .04, "hetero" to .2, "conglo" to .9, "lime" to .4, "dolo" to .35, "marl" to .1, "coal" to .05, "evap" to .25,
        "oolite" to .7, "biocl" to .5, "reefl" to .95, "chalk" to .1, "ldolo" to .4,
    )

    val GRAIN = listOf(
        GrainSize("clay", "Clay", 0.0, false), GrainSize("silt", "Silt", .1, false),
        GrainSize("vf", "Very fine sand", .2, false), GrainSize("f", "Fine sand", .3, false),
        GrainSize("m", "Medium sand", .45, false), GrainSize("c", "Coarse sand", .6, false),
        GrainSize("vc", "Very coarse sand", .72, false), GrainSize("gran", "Granules", .82, false),
        GrainSize("peb", "Pebbles", .9, false), GrainSize("cob", "Cobbles", .96, false),
        GrainSize("boul", "Boulders", 1.0, false),
        GrainSize("tm", "Mudstone", .1, true), GrainSize("tw", "Wackestone", .3, true),
        GrainSize("tp", "Packstone", .5, true), GrainSize("tg", "Grainstone", .7, true),
        GrainSize("tr", "Rudstone / boundstone", .95, true),
    )
    val GRAIN_BY_KEY = GRAIN.associateBy { it.key }

    /** Grain-size scale printed above the log (GRID). */
    val GRAIN_SCALE = listOf(
        "clay" to "clay", "silt" to "silt", "vf" to "vf", "f" to "f", "m" to "m", "c" to "c", "vc" to "vc",
        "gran" to "gr", "peb" to "pb", "cob" to "cb", "boul" to "bd",
    )

    val BASES = listOf(
        Opt("", "not specified"), Opt("sharp", "sharp"), Opt("gradual", "gradational"),
        Opt("erosive", "erosive"), Opt("irregular", "irregular"), Opt("bioturbated", "bioturbated"),
    )

    val COLORS = mapOf(
        "black" to "#1b1b1b", "dark grey" to "#4d5256", "grey" to "#8a9094", "light grey" to "#c3c7c9",
        "white" to "#f2f2ee", "beige" to "#d8c7a0", "brown" to "#7a5a3a", "red" to "#a2412f", "green" to "#6f8f5a",
    )

    val HC = listOf(
        Opt("", "no show"), Opt("trace", "traces / odor"), Opt("fluo", "fluorescence / oil bleeding"), Opt("sat", "full saturation"),
    )
    /** Darkness of the hydrocarbon column (HCL). */
    val HC_LEVEL = mapOf("trace" to .28, "fluo" to .6, "sat" to 1.0)

    val COND = listOf(Opt("", "good condition"), Opt("frac", "fragmented"), Opt("rubble", "rubble"), Opt("gap", "gap (missing)"))
    val SAMPLES = listOf(
        Opt("T", "Thin section (TS)"), Opt("X", "XRD"), Opt("S", "SEM"), Opt("W", "Sidewall core (SWC)"),
        Opt("B", "Biostratigraphy"), Opt("P", "Plug"),
    )
    val POROSITY = listOf(Opt("", "not specified"), Opt("vlow", "very low"), Opt("low", "low"), Opt("mod", "moderate"), Opt("high", "high"))
    val TREND = listOf(Opt("", "automatic"), Opt("fu", "fining-upward"), Opt("cu", "coarsening-upward"), Opt("none", "none"))
    val VALIDATION = listOf(
        Opt("", "Not set"), Opt("described", "Described by geologist"), Opt("proposed", "Automatic proposal (not validated)"),
        Opt("validated", "Validated by geologist"), Opt("rejected", "Rejected by geologist"),
    )

    val FACIES_COLORS = listOf(
        "#e6b800", "#4f9d5d", "#3b78c4", "#c4553b", "#8e6bbf", "#d98c3f", "#2f9e9e", "#b04a7f",
        "#7a8f2f", "#6b7b8c", "#c9a66b", "#5a5aa8", "#9a6b3c", "#3c9a6b", "#c24b4b", "#4b8fc2",
    )

    val FEATURES = listOf(
        FeatureGroup("Depositional structures", listOf(Opt("xtrough", "Trough cross-bedding"), Opt("xplan", "Planar cross-bedding"), Opt("epsilon", "Epsilon cross-bedding"), Opt("ripple", "Current ripple bedding"), Opt("ripclimb", "Climbing ripple bedding"), Opt("wavy", "Wavy bedding"), Opt("lam", "Horizontal planar bedding"), Opt("convol", "Contorted bedding"), Opt("wripple", "Wave ripple bedding"), Opt("sigm", "Sigmoidal x-bedding"), Opt("lowang", "Low-angle x-bedding"), Opt("swaley", "Swaley x-bedding"), Opt("hcs", "Hummocky x-bedding"), Opt("shelldeb", "Shell debris"), Opt("mudcrack", "Mud cracks"), Opt("karst", "Karstified surface"), Opt("root", "Roots"), Opt("plant", "Plant debris"), Opt("algmat", "Algal mats"), Opt("bioturb", "Bioturbation"), Opt("load", "Loading"), Opt("lag", "Mud clast"), Opt("wood", "Wood debris"), Opt("nodsid", "Sideritic nodule"), Opt("noddol", "Dolomitic nodule"), Opt("nodevap", "Evaporite nodule"), Opt("s_carb", "Carbonate"), Opt("s_dolo", "Dolomite"), Opt("s_anhy", "Anhydrite"), Opt("s_gyps", "Gypsum"), Opt("s_halite", "Halite"), Opt("s_silic", "Silicified"), Opt("s_coal", "Coal"))),
        FeatureGroup("Other structures (previous list)", listOf(Opt("massive", "Massive"), Opt("graded", "Normal grading"), Opt("invgrade", "Reverse grading"), Opt("flaser", "Flaser bedding"), Opt("lenticular", "Lenticular bedding"), Opt("mudrape", "Mud drapes"), Opt("herring", "Herringbone cross-bedding"), Opt("bouma", "Bouma sequence"), Opt("eolian", "Aeolian lamination"), Opt("varve", "Varves"), Opt("dropstone", "Dropstones"), Opt("diamict", "Diamicton"))),
        FeatureGroup("Deformation, surfaces", listOf(Opt("slump", "Slump / slide"), Opt("sole", "Sole marks"), Opt("eros", "Erosion surface"), Opt("stylo", "Stylolites"))),
        FeatureGroup("Pedogenesis, diagenesis", listOf(Opt("paleosol", "Paleosol"), Opt("nodule", "Nodules"), Opt("pyrite", "Pyrite"), Opt("glauc", "Glauconite"))),
        FeatureGroup("Fossils", listOf(Opt("shell", "Bivalves"), Opt("gastro", "Gastropods"), Opt("brach", "Brachiopods"), Opt("coral", "Corals"), Opt("foram", "Foraminifera"), Opt("echino", "Echinoderms"), Opt("ostra", "Ostracods"), Opt("ammo", "Ammonites / belemnites"))),
        FeatureGroup("Trace fossils", listOf(Opt("skol", "Skolithos"), Opt("ophio", "Ophiomorpha"), Opt("diplo", "Diplocraterion"), Opt("thalas", "Thalassinoides"), Opt("planol", "Planolites"), Opt("chond", "Chondrites"), Opt("zoo", "Zoophycos"), Opt("teich", "Teichichnus"), Opt("paleod", "Paleodictyon"))),
        FeatureGroup("Fractures and faults", listOf(Opt("fault", "Fault"), Opt("fr_open", "Open fracture"), Opt("fr_tight", "Closed fracture"))),
        FeatureGroup("Qualifiers", listOf(Opt("q_intra", "Intraclasts"), Opt("q_arg", "Argillaceous"), Opt("q_carb", "Carbonaceous"), Opt("q_peb", "Pebbly"), Opt("q_calc", "Calcareous"), Opt("q_sid", "Siderite"), Opt("q_mica", "Micaceous"), Opt("q_calcite", "Calcite"))),
        FeatureGroup("Carbonates: components, porosity, diagenesis", listOf(Opt("ooid", "Ooids"), Opt("peloid", "Peloids"), Opt("skeletal", "Bioclastic debris"), Opt("stromato", "Stromatolites / microbial mats"), Opt("oncoid", "Oncoids"), Opt("algae", "Calcareous algae"), Opt("rudist", "Rudists"), Opt("bryo", "Bryozoans"), Opt("sponge", "Sponges"), Opt("p_inter", "Interparticle porosity"), Opt("p_moldic", "Moldic porosity"), Opt("p_vug", "Vuggy porosity"), Opt("p_intercr", "Intercrystalline porosity"), Opt("d_dolo", "Dolomitization"), Opt("d_cement", "Calcite cement"), Opt("d_dissol", "Dissolution / karst"), Opt("d_silic", "Silicification"), Opt("d_anhy", "Anhydrite / gypsum"), Opt("d_recryst", "Recrystallization"), Opt("d_bitum", "Bitumen / pyrobitumen"))),
    )
    val FEATURE_LABEL: Map<String, String> = FEATURES.flatMap { it.items }.associate { it.key to it.label }

    fun lithLabel(key: String): String = LITH.firstOrNull { it.key == key }?.label ?: key
    fun label(list: List<Opt>, key: String): String = list.firstOrNull { it.key == key }?.label ?: key

    /**
     * 16×16 symbols of the Windows software (GL), as SVG path data. A path
     * that starts with '*' is filled, the others are stroked.
     */
    val GLYPHS: Map<String, List<String>> = mapOf(
        "s_coal" to listOf("*M1 3H15V13H1Z"),
        "s_silic" to listOf("M7 5H3V8H7V11H3", "M11 6V11", "M11 4V4.4"),
        "s_halite" to listOf("M2 5V10H4", "M7 5V10H9", "M12 5V10H14"),
        "s_gyps" to listOf("M2 9L4.5 6L7 9", "M9 9L11.5 6L14 9"),
        "s_anhy" to listOf("M1 5L6 11", "M6 5L1 11", "M1 8H6", "M9 5L14 11", "M14 5L9 11", "M9 8H14"),
        "s_dolo" to listOf("M1 4H15", "M1 8H15", "M1 12H15", "M4 8L6 4", "M10 8L12 4", "M3 12L5 8", "M9 12L11 8"),
        "s_carb" to listOf("M1 4H15", "M1 8H15", "M1 12H15", "M5 4V8", "M11 4V8", "M3 8V12", "M8 8V12", "M13 8V12"),
        "nodevap" to listOf("M1 8a3 2.3 0 1 0 6 0a3 2.3 0 1 0 -6 0", "M14 5H10V11H14", "M10 8H13"),
        "noddol" to listOf("M1 8a3 2.3 0 1 0 6 0a3 2.3 0 1 0 -6 0", "M10 5V11H11.5Q14.5 11 14.5 8Q14.5 5 11.5 5Z"),
        "nodsid" to listOf("M1 8a3 2.3 0 1 0 6 0a3 2.3 0 1 0 -6 0", "M14 5Q10 4 10.5 6.5Q11 8 12.5 8Q14.5 8.5 14 10.5Q13 12 10 11"),
        "bioturb" to listOf("M4 3Q4 12 8 12Q12 12 12 3"),
        "algmat" to listOf("M1 8Q3 6 5 8T9 8T13 8T15 8"),
        "karst" to listOf("M1 4H15", "M1 4L3 10L5 4", "M5 4L7 10L9 4", "M9 4L11 10L13 4", "M13 4L15 10"),
        "shelldeb" to listOf("M13 4Q4 3 3 8Q3 12 14 11"),
        "swaley" to listOf("M1 4Q8 4 15 8", "M1 8Q8 7 15 8", "M1 12Q8 10 15 8", "M4 6Q8 6 12 8"),
        "lowang" to listOf("M1 7L15 9", "M1 10L15 9", "M2 13L13 9", "M1 5L9 7"),
        "sigm" to listOf("M1 6Q8 7 12 10Q14 11 15 11", "M1 6Q6 6 9 8"),
        "ripclimb" to listOf("M2 7L8 3", "M4 6V3", "M6 4.5V2", "M1 13L9 8", "M3 11V8", "M6 9.5V7", "M9 8L13 11"),
        "lam" to listOf("M1 4H15", "M1 8H15", "M1 12H15"),
        "xplan" to listOf("M1 1L15 15", "M1 6L10 15", "M6 1L15 10", "M1 11L5 15", "M11 1L15 5"),
        "xtrough" to listOf("M2 4Q8 4 11 8Q12 10 14 10", "M3 6Q7 6 10 9"),
        "ripple" to listOf("M2 12L13 7", "M6 10V7", "M9 9V6", "M12 7.5V4.5"),
        "wripple" to listOf("M4 9L8 5L12 9", "M5 12L8 9L11 12"),
        "hcs" to listOf("M2 5Q6 3 9 6Q12 8 14 8", "M2 8Q6 6 9 8Q12 10 14 9", "M3 11Q7 9 12 11"),
        "massive" to listOf("M3 13V3L8 9L13 3V13"),
        "graded" to listOf("M2 13H14L8 3Z"),
        "invgrade" to listOf("M2 3H14L8 13Z"),
        "flaser" to listOf("M1 5Q8 2 15 5", "M2 10Q8 7 14 10", "M5 14H11"),
        "wavy" to listOf("M1 5Q4.5 2 8 5T15 5", "M1 11Q4.5 8 8 11T15 11"),
        "lenticular" to listOf("M1 8Q4 4 7 8Q4 12 1 8", "M9 8Q12 4 15 8Q12 12 9 8"),
        "mudrape" to listOf("M1 4H15", "M1 8Q8 11 15 8", "M1 13H15"),
        "herring" to listOf("M8 1V15", "M8 4L2 8", "M8 4L14 8", "M8 9L2 13", "M8 9L14 13"),
        "bouma" to listOf("M1 14H15V11H11V8H8V5H5V2H1Z"),
        "eolian" to listOf("M1 14Q8 -1 15 14", "M4 14Q8 6 12 14"),
        "epsilon" to listOf("M1 4Q6 2 8 7T15 10", "M1 9Q3 11 5 15", "M6 1Q10 3 15 5"),
        "varve" to listOf("M1 3H15", "M1 5H15", "M1 8H15", "M1 10H15", "M1 13H15"),
        "dropstone" to listOf("M5 4a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M1 10H15", "M1 13H15"),
        "diamict" to listOf("M3 4a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "M9 9a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0", "*M4 11a1 1 0 1 0 .01 0Z", "*M11 4a1 1 0 1 0 .01 0Z"),
        "q_arg" to listOf("M2 3H14V13H2Z", "M2 6H14", "M2 10H14"),
        "q_carb" to listOf("*M2 3H14V13H2Z"),
        "q_peb" to listOf("M2 3H14V13H2Z", "M5 8a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "M10 6a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0"),
        "q_calc" to listOf("M2 3H14V13H2Z", "M4 11L12 5", "M4 8L9 4"),
        "q_sid" to listOf("M2 3H14V13H2Z", "M8 5V11", "M5 8H11"),
        "q_mica" to listOf("M2 3H14V13H2Z", "M4 6H8", "M7 9H12"),
        "q_calcite" to listOf("M2 3H14V13H2Z", "M4 5L12 11", "M12 5L4 11"),
        "q_intra" to listOf("M2 3H14V13H2Z", "M4 5h4v2H4z", "M8 9h4v2H8z"),
        "fault" to listOf("M4 2L12 14", "M8 6H12"),
        "fr_open" to listOf("M5 1L7 6L5 10L7 15", "M9 1L11 6L9 10L11 15"),
        "fr_tight" to listOf("M7 1L9 6L7 10L9 15"),
        "load" to listOf("M1 9Q3 4 5 8Q6 12 8 8Q9 5 11 8Q12 11 14 8"),
        "convol" to listOf("M2 3Q6 1 7 5Q8 9 4 8Q1 7 3 11Q5 14 9 12", "M9 3Q13 3 12 6Q11 9 14 10", "M10 14Q13 14 14 12"),
        "slump" to listOf("M1 3Q6 3 8 8Q10 13 15 13", "M1 9Q4 9 6 12"),
        "sole" to listOf("M2 3Q4 8 2 13", "M7 3Q9 8 7 13", "M12 3Q14 8 12 13"),
        "eros" to listOf("M1 10Q4 4 7 10T13 10L15 7"),
        "lag" to listOf("*M2 8a6 3 0 1 0 12 0a6 3 0 1 0 -12 0"),
        "mudcrack" to listOf("M1 7H15", "M1 7L2 10L3 7L4 10L5 7L6 10L7 7L8 10L9 7L10 10L11 7L12 10L13 7L14 10L15 7"),
        "stylo" to listOf("M1 8L3 4L5 11L7 3L9 12L11 5L13 10L15 8"),
        "root" to listOf("M4 2V9", "M4 5L2 8", "M4 5L6 8", "M4 9L2 14", "M4 9L6 14", "M11 2V9", "M11 5L9 8", "M11 5L13 8", "M11 9L9 14", "M11 9L13 14"),
        "paleosol" to listOf("M1 4H15", "M2 9H5", "M7 9H10", "M12 9H14", "M1 14H15"),
        "nodule" to listOf("M3 8a5 4 0 1 0 10 0a5 4 0 1 0 -10 0"),
        "pyrite" to listOf("M3 5L8 2L13 5V11L8 14L3 11Z", "M3 5L8 8L13 5", "M8 8V14"),
        "glauc" to listOf("*M4 5a1.5 1.5 0 1 0 .01 0Z", "*M10 4a1.5 1.5 0 1 0 .01 0Z", "*M7 10a1.5 1.5 0 1 0 .01 0Z", "*M12 11a1.5 1.5 0 1 0 .01 0Z"),
        "ooid" to listOf("M3 5a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "M9 4a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "M6 11a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"),
        "peloid" to listOf("*M3 6a2 1.4 0 1 0 4 0a2 1.4 0 1 0 -4 0", "*M9 5a2 1.4 0 1 0 4 0a2 1.4 0 1 0 -4 0", "*M6 11a2 1.4 0 1 0 4 0a2 1.4 0 1 0 -4 0"),
        "skeletal" to listOf("M2 6Q4 2 6 6", "M8 11Q10 7 12 11", "M10 5Q12 2 14 5"),
        "stromato" to listOf("M1 13Q8 2 15 13", "M3 13Q8 5 13 13", "M5 13Q8 8 11 13"),
        "shell" to listOf("M2 12Q8 0 14 12Z", "M8 12V4"),
        "gastro" to listOf("M8 2Q13 2 13 8Q13 14 8 14Q4 14 4 10Q4 6 8 6Q10 6 10 9"),
        "brach" to listOf("M8 14L3 6Q8 -1 13 6Z", "M8 14V5"),
        "coral" to listOf("M8 15V8", "M8 10L4 5", "M8 8L12 4", "M4 5V2", "M12 4V1"),
        "foram" to listOf("M2 11a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "M6 9a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"),
        "echino" to listOf("M8 2L9.5 6.5L14 6.5L10.5 9.5L12 14L8 11L4 14L5.5 9.5L2 6.5L6.5 6.5Z"),
        "ostra" to listOf("M3 8Q8 3 13 8Q8 13 3 8Z", "M3 8H13"),
        "ammo" to listOf("M8 8a1 1 0 0 1 2 0a3 3 0 0 1 -6 0a5 5 0 0 1 10 0"),
        "plant" to listOf("M4 5Q9 3 13 4Q14 9 11 12Q8 13 6 11", "M4 5Q3 10 6 11", "M5 9Q8 8 9 10"),
        "wood" to listOf("*M2 6H14V10H2Z"),
        "skol" to listOf("M4 2V14", "M8 3V13", "M12 2V12"),
        "ophio" to listOf("M6 2V11Q6 14 9 14H13", "M3 4H6", "M3 8H6"),
        "diplo" to listOf("M4 2V10Q4 14 8 14Q12 14 12 10V2", "M6 5Q8 7 10 5"),
        "thalas" to listOf("M8 2V8", "M8 8L3 13", "M8 8L13 13", "M3 13H1", "M13 13H15"),
        "planol" to listOf("M2 6H8", "M4 10H13", "M8 13H14"),
        "chond" to listOf("M8 15V8", "M8 11L3 7", "M8 11L13 7", "M8 8L5 3", "M8 8L11 3"),
        "zoo" to listOf("M2 13Q8 14 14 9", "M2 10Q8 11 14 6", "M2 7Q8 8 14 3"),
        "teich" to listOf("M3 14Q8 12 13 14", "M3 11Q8 9 13 11", "M3 8Q8 6 13 8", "M3 5Q8 3 13 5"),
        "paleod" to listOf("M8 2L13 5V11L8 14L3 11V5Z", "M8 2V14", "M3 5L13 11", "M13 5L3 11"),
        "oncoid" to listOf("M3 8a5 5 0 1 0 10 0a5 5 0 1 0 -10 0", "M5.5 8a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0"),
        "algae" to listOf("M8 14V6", "M8 10Q5 9 4 5", "M8 10Q11 9 12 5", "M8 6Q6 4 6 2"),
        "rudist" to listOf("M5 3H11L9 14H7Z", "M5 3Q8 6 11 3"),
        "bryo" to listOf("M2 5H14", "M2 9H14", "M4 3V12", "M8 3V12", "M12 3V12"),
        "sponge" to listOf("M4 13V6Q4 3 8 3Q12 3 12 6V13", "M7 13V8", "M10 13V8"),
        "p_inter" to listOf("M3 6a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0", "M9.5 6a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0", "M6.2 11.5a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0"),
        "p_moldic" to listOf("M2 8a6 3.4 0 1 0 12 0a6 3.4 0 1 0 -12 0", "M5 8Q8 5.5 11 8"),
        "p_vug" to listOf("M3 7Q6 2 11 4Q14 8 10 12Q4 13 3 7Z"),
        "p_intercr" to listOf("M8 2L13 8L8 14L3 8Z", "M8 5L10.5 8L8 11L5.5 8Z"),
        "d_dolo" to listOf("*M8 3L12 8L8 13L4 8Z"),
        "d_cement" to listOf("M3 4l3 3", "M8 4l3 3", "M3 9l3 3", "M8 9l3 3"),
        "d_dissol" to listOf("M4 3Q7 8 4 13", "M10 3Q13 8 10 13"),
        "d_silic" to listOf("M3 13L8 3L13 13Z", "M6 10H10"),
        "d_anhy" to listOf("M2 8H14", "M4 5L12 11", "M4 11L12 5"),
        "d_recryst" to listOf("M2 6L7 4L9 9L4 11Z", "M9 9L14 7V13H9Z"),
        "d_bitum" to listOf("*M3 12Q8 3 13 12Z"),
    )
}
