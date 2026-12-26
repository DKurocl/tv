package ua.olex.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class SleepOption(val label:String,val minutes:Int=0) {
    Off("Off"), End("End of video"), Fifteen("15 minutes",15), Thirty("30 minutes",30),
    FortyFive("45 minutes",45), Hour("1 hour",60)
}

/** One timer per playback session, including time spent in picture in picture. */
internal class SleepTimer(private val scope:CoroutineScope,private val pause:()->Unit) {
    private var alarm:Job?=null
    var option by mutableStateOf(SleepOption.Off)
        private set
    var stopAt by mutableLongStateOf(0L)
        private set

    fun set(choice:SleepOption) {
        alarm?.cancel()
        option=choice
        val duration=choice.minutes*60_000L
        stopAt=if(duration>0) System.currentTimeMillis()+duration else 0L
        alarm=if(duration==0L)null else scope.launch {
            delay(duration)
            option=SleepOption.Off
            stopAt=0L
            pause()
        }
    }

    fun stopAtEnd():Boolean {
        if(option!=SleepOption.End)return false
        set(SleepOption.Off)
        return true
    }
}
