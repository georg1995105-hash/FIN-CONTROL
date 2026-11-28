package pro.veor.phantomcontrol

/** Group opaque server identifiers for presentation only. Never synthesize a selectable profile. */
internal fun profileGroups(profiles:List<String>):Map<String,List<String>> =
    profiles.distinct().groupBy { it.substringBeforeLast('/',it) }
