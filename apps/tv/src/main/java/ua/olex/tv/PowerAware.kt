package ua.olex.tv

import android.content.SharedPreferences
import android.os.PowerManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import ua.olex.family.LocalPowerSave

@Composable internal fun PowerAware(content:@Composable ()->Unit) {
    val ctx=LocalContext.current.applicationContext
    val power=remember(ctx){ctx.getSystemService(PowerManager::class.java)}
    val settings=remember(ctx){PlaybackSettings(ctx)}
    var economy by remember(settings){mutableStateOf(settings.economy)}
    var warm by remember(power){mutableStateOf(power.currentThermalStatus>=PowerManager.THERMAL_STATUS_MODERATE)}
    DisposableEffect(power) {
        val listener=PowerManager.OnThermalStatusChangedListener { warm=it>=PowerManager.THERMAL_STATUS_MODERATE }
        val changed=SharedPreferences.OnSharedPreferenceChangeListener { _,_->economy=settings.economy }
        settings.prefs.registerOnSharedPreferenceChangeListener(changed)
        power.addThermalStatusListener(ctx.mainExecutor,listener)
        onDispose {
            settings.prefs.unregisterOnSharedPreferenceChangeListener(changed)
            power.removeThermalStatusListener(listener)
        }
    }
    CompositionLocalProvider(LocalPowerSave provides (LocalPowerSave.current || warm || economy),content=content)
}
