package ua.olex.tv

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import ua.olex.family.*

internal class PlaybackSettings(context:Context) {
    internal val prefs=context.getSharedPreferences("playback",Context.MODE_PRIVATE)
    var skipIntros:Boolean
        get()=prefs.getBoolean("skip_intros",false)
        set(value)=prefs.edit{putBoolean("skip_intros",value)}
    var economy:Boolean
        get()=prefs.getBoolean("economy",false)
        set(value)=prefs.edit{putBoolean("economy",value)}
    fun strength(look:Look)=prefs.getInt("strength_${look.name}",100)
    fun saveStrength(look:Look,amount:Int)=prefs.edit{putInt("strength_${look.name}",amount.coerceIn(1,100))}
    var holdToSpeed:Boolean
        get()=prefs.getBoolean("hold_speed",true)
        set(value)=prefs.edit{putBoolean("hold_speed",value)}
    var verticalGestures:Boolean
        get()=prefs.getBoolean("vertical_gestures",true)
        set(value)=prefs.edit{putBoolean("vertical_gestures",value)}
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
    var hold by remember(settings){mutableStateOf(settings.holdToSpeed)}
    var swipes by remember(settings){mutableStateOf(settings.verticalGestures)}
    var skip by remember(settings){mutableStateOf(settings.skipIntros)}
    var economy by remember(settings){mutableStateOf(settings.economy)}
    PageScaffold("Playback",close){
        Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
            MainSwitchBar("Save power",economy){economy=it;settings.economy=it}
            FamilyRow(RowPlace.Alone,if(economy)"Original video only" else "Automatic protection",
                if(economy)"Picture effects, frame previews and extra motion are off."
                else "Battery Saver and heat protection turn off effects, frame previews and extra motion.")
            GroupTitle("While watching")
            SwitchRow(RowPlace(true,false),"Play next episode","Start after a five-second countdown.",autoplay){
                autoplay=it;settings.autoplay=it
            }
            SwitchRow(RowPlace(false,false),"Skip intros","Skip a marked opening once. Tap Replay to watch it.",skip){
                skip=it;settings.skipIntros=it
            }
            SwitchRow(RowPlace(false,true),"Automatic picture in picture","Keep the video visible when you leave TV.",pip){
                pip=it;settings.automaticPip=it
            }
            GroupTitle("Gestures")
            SwitchRow(RowPlace(true,false),"Hold for 2× speed","Release to return to your speed.",hold){
                hold=it;settings.holdToSpeed=it
            }
            SwitchRow(RowPlace(false,false),"Swipe for brightness and volume","Swipe up or down on the left for brightness, right for volume.",swipes){
                swipes=it;settings.verticalGestures=it
            }
            FamilyRow(RowPlace(false,true),"Move through a video","Double tap either side to skip 10 seconds. Drag sideways to seek. Pinch to fill or fit.")
        }
    }
}
