package ua.olex.tv

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import java.util.concurrent.Executors

private fun openTV(context:Context,resume:Boolean):PendingIntent {
    val intent=Intent(context,if(resume)PlayerActivity::class.java else MainActivity::class.java).apply {
        flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return PendingIntent.getActivity(context,if(resume) 1 else 0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

class ContinueWidget:AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) {
        val pending=goAsync()
        worker.execute { try { render(context,manager,ids) } finally { pending.finish() } }
    }
    companion object {
        private val worker=Executors.newSingleThreadExecutor()
        fun refresh(context:Context) {
            val manager=AppWidgetManager.getInstance(context)
            val ids=manager.getAppWidgetIds(ComponentName(context,ContinueWidget::class.java))
            if(ids.isNotEmpty()) render(context,manager,ids)
        }
        private fun render(context:Context,manager:AppWidgetManager,ids:IntArray) {
            val title=(context.applicationContext as TVApp).db.resume()
            val views=RemoteViews(context.packageName,R.layout.continue_widget)
            views.setInt(R.id.continue_icon,"setColorFilter",context.getColor(R.color.widget_fg))
            views.setTextViewText(R.id.continue_title,title?.let { listOf(it.caption,it.title).filter(String::isNotEmpty).joinToString(" · ") } ?: "Open library")
            views.setOnClickPendingIntent(R.id.continue_root,openTV(context,title!=null))
            manager.updateAppWidget(ids,views)
        }
    }
}
class ContinueTile:TileService() {
    private var revision=0
    private var available=false
    override fun onStartListening() {
        super.onStartListening()
        val ticket=++revision
        val app=application as TVApp
        worker.execute {
            val entry=app.db.resume()
            val resume=entry!=null
            mainExecutor.execute {
                if(ticket==revision){
                    available=resume
                    qsTile?.apply {
                        state=if(resume)Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                        subtitle=entry?.let{it.caption.ifEmpty{it.title}} ?: "Open library"
                        updateTile()
                    }
                }
            }
        }
    }
    override fun onStopListening(){revision++;super.onStopListening()}
    override fun onClick(){super.onClick();startActivityAndCollapse(openTV(this,available))}
    companion object { private val worker=Executors.newSingleThreadExecutor() }
}
