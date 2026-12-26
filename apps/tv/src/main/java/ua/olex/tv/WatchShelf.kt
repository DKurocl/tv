package ua.olex.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ua.olex.tv.ui.*

internal enum class ViewFilter { All, Watchlist, Unfinished }

internal fun Library.browse(mode:ViewFilter,query:String?):List<List<Entry>> {
    val term=query.orEmpty().trim()
    return titles.values.filter { group ->
        val visible=when(mode){
            ViewFilter.All->true
            ViewFilter.Watchlist->group.first().titleId in watchlist
            ViewFilter.Unfinished->group.any{ marks[it.id]?.watched!=true }
        }
        visible && (term.isEmpty() || group.any { it.title.contains(term,true) || it.path.substringAfterLast('/').contains(term,true) })
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER){it.first().title})
}

@Composable internal fun WatchlistAction(entry:Entry,saved:Boolean,change:(Boolean)->Unit){
    val haptics=rememberHaptics()
    val label=if(saved)"Remove ${entry.title} from watchlist" else "Add ${entry.title} to watchlist"
    IconToggleButton(checked=saved,onCheckedChange={haptics.toggle(it);change(it)},
        modifier=Modifier.size(48.dp).semantics{contentDescription=label}) {
        Symbol(Glyph.STAR,filled=saved)
    }
}

@Composable internal fun Cover(entry:Entry){
    val colors=MaterialTheme.colorScheme
    Box(Modifier.size(64.dp,48.dp).clip(RoundedCornerShape(16.dp)).background(colors.secondaryContainer),
        contentAlignment=Alignment.Center){
        Symbol(if(entry.section==Section.Movies)Glyph.MOVIE else Glyph.TV,color=colors.onSecondaryContainer)
        LocalFrame(entry.id,1000,Modifier.matchParentSize())
    }
}

@Composable internal fun ContinueShelf(library:Library,play:(Entry)->Unit) {
    LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)){
        items(library.resume,key=Entry::titleId){entry->
            val width=if(library.resume.size==1)1f else .86f
            PlayCard(entry,library.marks[entry.id],null,Modifier.fillParentMaxWidth(width)){play(entry)}
        }
    }
}

@Composable internal fun PlayCard(entry:Entry,mark:Bookmark?,action:String?,modifier:Modifier=Modifier,play:()->Unit){
    val colors=MaterialTheme.colorScheme
    val progress=mark?.takeIf{it.resume>0}
    val info=listOfNotNull(if(progress==null && action==null)"Up next" else null,entry.caption.takeIf(String::isNotEmpty),progress?.left)
    Surface(onClick=play,modifier=modifier,shape=RoundedCornerShape(28.dp),
        color=colors.primaryContainer,contentColor=colors.onPrimaryContainer){
        Row(Modifier.padding(start=20.dp,end=16.dp,top=18.dp,bottom=18.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(action ?: entry.title,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(info.isNotEmpty())Text(info.joinToString(" · "),style=MaterialTheme.typography.bodyMedium)
                if(progress!=null){
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress={progress.resume.toFloat()/progress.duration},
                        modifier=Modifier.fillMaxWidth(),color=colors.primary,trackColor=colors.surface,drawStopIndicator={})
                }
            }
            Box(Modifier.size(56.dp).background(colors.primary,CircleShape),contentAlignment=Alignment.Center){
                Symbol(Glyph.PLAY,Modifier.semantics { contentDescription=if(progress==null)"Play" else "Resume" },
                    size=32.dp,color=colors.onPrimary,filled=true)
            }
        }
    }
}
