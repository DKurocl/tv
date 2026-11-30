package ua.olex.tv

import android.animation.ValueAnimator
import android.app.Activity
import android.view.View
import android.view.animation.PathInterpolator

internal fun installSplash(activity:Activity) {
    activity.splashScreen.setOnExitAnimationListener { splash ->
        if(!ValueAnimator.areAnimatorsEnabled()) { splash.remove();return@setOnExitAnimationListener }
        val content=activity.findViewById<View>(android.R.id.content)
        val elapsed=splash.iconAnimationStart?.toEpochMilli()?.let { System.currentTimeMillis()-it } ?: Long.MAX_VALUE
        val delay=((splash.iconAnimationDuration?.toMillis() ?: 0L)-elapsed).coerceAtLeast(0)
        content.alpha=0f
        content.translationY=16*activity.resources.displayMetrics.density
        splash.postDelayed({
            splash.iconView?.animate()?.scaleX(.92f)?.scaleY(.92f)?.alpha(0f)?.setDuration(130)?.start()
            splash.animate().alpha(0f).setDuration(160).withEndAction { splash.remove() }.start()
            content.animate().alpha(1f).translationY(0f).setStartDelay(110).setDuration(270)
                .setInterpolator(PathInterpolator(0.05f,0.7f,0.1f,1f)).start()
        },delay)
    }
}
