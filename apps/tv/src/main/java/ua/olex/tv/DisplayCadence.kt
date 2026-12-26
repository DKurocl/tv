package ua.olex.tv

import kotlin.math.abs
import kotlin.math.roundToInt

internal fun fitsCadence(refresh:Float,contentFps:Float):Boolean {
    if(!refresh.isFinite() || !contentFps.isFinite() || contentFps<=0 || refresh<contentFps-.12f)return false
    val multiple=(refresh/contentFps).roundToInt()
    return multiple>=1 && abs(refresh-contentFps*multiple)<=.15f
}
