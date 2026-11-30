package ua.olex.tv

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import ua.olex.tv.ui.*

internal class PlaybackSettings(context:Context) {
    private val prefs=context.getSharedPreferences("playback",Context.MODE_PRIVATE)
    var autoplay:Boolean
        get()=prefs.getBoolean("autoplay",true)
        set(value)=prefs.edit{putBoolean("autoplay",value)}
    var automaticPip:Boolean
        get()=prefs.getBoolean("automatic_pip",true)
        set(value)=prefs.edit{putBoolean("automatic_pip",value)}
}
@Composable internal fun PlaybackSettingsPage(close:()->Unit){
    val context=LocalContext.current
    val settings=remember(context){PlaybackSettings(context)}
    var autoplay by remember(settings){mutableStateOf(settings.autoplay)}
    var pip by remember(settings){mutableStateOf(settings.automaticPip)}
    BackHandler(onBack=close)
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surfaceContainer){
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal=16.dp)){
            AppHeader("Playback",close)
            Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                SwitchRow(RowPlace(true,false),"Play next episode","Start after a five-second countdown.",autoplay){
                    autoplay=it;settings.autoplay=it
                }
                SwitchRow(RowPlace(false,true),"Automatic picture in picture","Keep the video visible when you leave TV.",pip){
                    pip=it;settings.automaticPip=it
                }
            }
        }
    }
}
