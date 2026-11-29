package pro.veor.phantomcontrol

/** Group opaque server identifiers for presentation only. Never synthesize a selectable profile. */
internal fun profileGroups(profiles:List<String>):Map<String,List<String>> =
    profiles.distinct().groupBy { it.substringBeforeLast('/',it) }

// The server pauses only Codex profiles when an authoritative fresh allowance is absent.
// Never infer permission from a reset timestamp or from a different model's name.
internal fun codexQuotaDeferred(profile:String?,usage:CodexUsage?,offline:Boolean,now:Long):Boolean =
    profile?.startsWith("codex:")==true &&
        (offline || usage==null || !usage.isFresh(now) || usage.ordinaryUsageAllowed!=true)

/** Prioritize independent advertised profiles during a Codex quota pause; never select one implicitly. */
internal fun quotaAwareProfiles(profiles:List<String>,deferred:Boolean):List<String> =
    if(deferred) profiles.filterNot{it.startsWith("codex:")} + profiles.filter{it.startsWith("codex:")} else profiles
