package ua.olex.tv.ui
import android.content.*
import android.os.PowerManager
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

internal val LocalPowerSave=staticCompositionLocalOf { false }
@Composable internal fun PowerAware(content:@Composable ()->Unit) {
    val ctx=LocalContext.current.applicationContext
    val power=ctx.getSystemService(PowerManager::class.java)
    fun limited()=power.isPowerSaveMode || power.currentThermalStatus>=PowerManager.THERMAL_STATUS_MODERATE
    var low by remember { mutableStateOf(limited()) }
    DisposableEffect(ctx) {
        val listener=PowerManager.OnThermalStatusChangedListener { low=limited() }
        val receiver=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){low=limited()}}
        power.addThermalStatusListener(ctx.mainExecutor,listener)
        ctx.registerReceiver(receiver,IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),Context.RECEIVER_NOT_EXPORTED)
        onDispose { power.removeThermalStatusListener(listener);ctx.unregisterReceiver(receiver) }
    }
    CompositionLocalProvider(LocalPowerSave provides low,content=content)
}
internal class Haptics(val view:android.view.View) {
    fun toggle(on:Boolean){view.performHapticFeedback(if(on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF)}
    fun tick(){view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)}
}
@Composable internal fun rememberHaptics():Haptics { val view=LocalView.current;return remember(view){Haptics(view)} }
