package ua.olex.tv

import java.util.Locale

internal object SubtitleNames {
    private val language=Regex("[a-zA-Z]{2,3}(?:-[a-zA-Z]{2})?")
    fun mime(name:String)=when(name.substringAfterLast('.', "").lowercase(Locale.ROOT)){
        "ass","ssa"->"text/x-ssa"
        "srt"->"application/x-subrip"
        "vtt"->"text/vtt"
        else->null
    }
    fun match(video:String,uri:String,subtitle:String):SubtitleFile? {
        val type=mime(subtitle) ?: return null
        val videoStem=video.substringBeforeLast('.')
        val textStem=subtitle.substringBeforeLast('.')
        if(!videoStem.equals(textStem,true) && !textStem.startsWith("$videoStem.",true))return null
        val suffix=textStem.drop(videoStem.length).trimStart('.')
        val tags=suffix.split('.')
        val lang=tags.firstOrNull{language.matches(it) && !it.equals("sdh",true)}
        return SubtitleFile(uri,suffix.ifBlank{subtitle},type,lang,tags.any{it.equals("forced",true)})
    }
}
