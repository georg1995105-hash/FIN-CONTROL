package pro.veor.phantomcontrol

/** Read-only server assessment. No local inference or repair authorization. */
data class AssessmentFinding(val name:String,val state:String,val nextStep:String)
data class Assessment(val state:String,val coverageComplete:Boolean,val findings:List<AssessmentFinding>) {
    fun validate(services:List<ServiceStatus>):Assessment {
        require(services.size<=100 && services.map{it.name}.distinct().size==services.size)
        val missing=services.filter{it.state!="ok"}
        require(findings.size==missing.size && findings.map{it.name}.distinct().size==findings.size)
        val actions=mapOf("failed" to "investigate_cause","degraded" to "confirm_observation","unknown" to "obtain_current_evidence")
        require(findings.all{f->missing.any{it.name==f.name&&it.state==f.state}&&actions[f.state]==f.nextStep})
        val expected=when{
            findings.any{it.state=="failed"}->"confirmed_faults"
            !coverageComplete->"insufficient_evidence"
            findings.any{it.state=="degraded"}->"degraded_observations"
            else->"no_fault_observed"
        }
        require(state==expected)
        require(!coverageComplete||(services.isNotEmpty()&&findings.none{it.state=="unknown"}))
        return this
    }
}
data class TaskEvent(val seq:Long,val state:String,val at:Double)
data class TaskEventPage(val id:String,val state:String,val events:List<TaskEvent>,val nextAfter:Long,val hasMore:Boolean) {
    fun validate(expectedId:String,after:Long):TaskEventPage {
        require(id==expectedId&&after>=0&&events.size<=64&&state.length in 1..64)
        var previous=after
        for(event in events){
            require(event.seq>previous&&event.at.isFinite()&&event.at>=0&&event.at<=253402300799.0&&event.state.length in 1..64)
            previous=event.seq
        }
        require(nextAfter==previous&&(!hasMore||events.size==64))
        return this
    }
}

/** Last verified event page for a task; this is evidence at receipt, not a live assertion. */
internal data class CachedTaskEvents(val after:Long,val page:TaskEventPage) {
    fun validate():CachedTaskEvents {
        require(java.util.UUID.fromString(page.id).toString()==page.id)
        page.validate(page.id,after)
        return this
    }
}
internal const val EVENT_CACHE_LIMIT=12
internal fun retainEventPage(previous:List<CachedTaskEvents>,newPage:CachedTaskEvents):List<CachedTaskEvents> =
    (listOf(newPage.validate())+previous.filter{it.page.id!=newPage.page.id}).take(EVENT_CACHE_LIMIT)
