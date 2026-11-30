package pro.veor.phantomcontrol

internal const val MAX_CHAT_INPUT_CHARS=16*1024
internal const val MAX_CHAT_INPUT_WIRE_BYTES=32*1024
internal fun chatInputLimit(features:Set<String>)=if("long_inputs_v1" in features)MAX_CHAT_INPUT_CHARS else 4000

/** Conservative JSON/UTF-8 bound, including quotes and escaping; no split surrogate. */
internal fun chatInputFits(text:String,limit:Int=MAX_CHAT_INPUT_CHARS):Boolean {
    if(text.length>limit)return false
    var bytes=2
    var index=0
    while(index<text.length) {
        val ch=text[index]
        if(ch.isLowSurrogate() || ch.isHighSurrogate() && (index+1==text.length || !text[index+1].isLowSurrogate()))return false
        val point=Character.codePointAt(text,index)
        bytes+=when {
            (point==8 || point==9 || point==10 || point==12 || point==13 || point==34 || point==47 || point==92)->2
            point<32 || point==0x2028 || point==0x2029 ->6
            point<128->1
            point<2048->2
            point<65536->3
            else->4
        }
        if(bytes>MAX_CHAT_INPUT_WIRE_BYTES)return false
        index+=Character.charCount(point)
    }
    return true
}
internal fun taskTitleFits(kind:String,text:String)=text.isNotEmpty() &&
    if(kind=="chat")chatInputFits(text) else if(kind=="development")developmentInputFits(text) else text.length<=4000
