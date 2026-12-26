package ua.olex.tv

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import android.database.sqlite.SQLiteOpenHelper
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class Section { Movies, Shows, Anime }
data class Source(val id:String,val label:String,val section:Section?)
data class Entry(val id:String,val source:String,val path:String,val title:String,val section:Section,
    val year:Int?,val season:Int?,val episode:Int?,val last:Int?=episode) {
    val series:String=section.name+"/"+Normalizer.normalize(title,Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(seriesSeparator," ").trim()+"/"+(year ?: "")
    val titleId get()=if(section==Section.Movies) id else series
    val caption:String get()=episode?.let { "S${season.toString().padStart(2,'0')} · E${it.toString().padStart(2,'0')}"+if(last!=it) "-$last" else "" } ?: year?.toString().orEmpty()
}
private val seriesSeparator=Regex("[^\\p{L}\\p{N}]+")
data class Bookmark(val position:Long,val duration:Long,val watched:Boolean,val updated:Long) {
    val resume get()=if(watched) 0L else position.coerceIn(0,duration.coerceAtLeast(0))
    /** What is left to watch, "30 min left" or "1 h 5 min left", rounded up; empty when the length is unknown. */
    val left:String get(){
        if(duration<=0)return ""
        val minutes=(duration-resume+59_999)/60_000
        return when{minutes<60->"$minutes min left";minutes%60==0L->"${minutes/60} h left";else->"${minutes/60} h ${minutes%60} min left"}
    }
}
data class SubtitleFile(val uri:String,val name:String,val mime:String,val language:String?,val forced:Boolean)
data class IndexSnapshot(val entries:List<Entry>,val captions:Map<String,List<SubtitleFile>> = emptyMap())
data class Languages(val audio:String?=null,val text:String?=null,val off:Boolean=false)
data class Library(val items:List<Entry> = emptyList(),val sources:List<Source> = emptyList(),
    val marks:Map<String,Bookmark> = emptyMap(),val watchlist:Set<String> = emptySet()) {
    val titles by lazy { items.groupBy(Entry::titleId) }

    // Rank a new episode by the last viewing of its show, not by its own (absent) bookmark.
    val resume by lazy {
        titles.values.mapNotNull { group ->
            val latest=group.filter { marks[it.id]?.let { m -> m.watched || m.resume>0 }==true }
                .maxWithOrNull(compareBy({ marks[it.id]?.updated },{ it.season },{ it.episode })) ?: return@mapNotNull null
            val mark=marks.getValue(latest.id)
            val target=if(mark.watched) next(latest,group,marks) ?: return@mapNotNull null else latest
            target to mark.updated
        }.sortedWith(compareByDescending<Pair<Entry,Long>>{it.second}.thenBy{it.first.titleId}).map { it.first }
    }
}
object Names {
    private val episode=Regex("""(?i)(?<![a-z0-9])(?:s(\d{1,3})[ ._-]*e(\d{1,4})(?:[ ._-]*e(\d{1,4})|-(\d{1,4}))?|(\d{1,2})x(\d{1,3}))(?!\d)""")
    private val absolute=Regex("""(?i)(?:\s+-\s+|\b(?:episode|ep)\s*|^)(\d{1,3})(?:v\d+)?(?=\s|$|[.\[(])""")
    private val seasonDir=Regex("""(?i)^(?:season|s)[ ._-]*(\d{1,3})$""")
    private val release=Regex("""(?i)(?:^|[ ._\[(-])(?:2160[pi]|1080[pi]|720[pi]|480[pi]|blu[ .-]?ray|web[ .-]?(?:dl|rip)|x26[45]|hevc|av1|remux)\b""")
    private val year=Regex("""[ .\[(]+((?:19|20)\d{2})[ )\]]*$""")
    private val group=Regex("""^\s*\[[^]]+]\s*""")
    fun video(name:String)=name.substringAfterLast('.',"").lowercase(Locale.ROOT) in setOf("mp4","mkv","m4v","webm","mov","ts","m2ts","avi")
    fun parse(id:String,source:Source,path:String):Entry {
        val dirs=path.split('/').dropLast(1)
        val stem=path.substringAfterLast('/').substringBeforeLast('.')
        val plain=stem.replaceFirst(group,"").replace('_',' ')
        val tag=episode.find(plain)
        val seasonIndex=dirs.indexOfLast { seasonDir.matches(it) }
        val anime=source.section==Section.Anime || dirs.any { it.equals("Anime",true) } || group.containsMatchIn(stem) && absolute.containsMatchIn(plain)
        val number=if(tag==null && (anime || seasonIndex>=0 || source.section==Section.Shows)) absolute.find(plain) else null
        val fallback=(if(seasonIndex>0) dirs[seasonIndex-1] else dirs.lastOrNull { !seasonDir.matches(it) }) ?: source.label
        fun digit(i:Int)=tag?.groupValues?.get(i)?.toIntOrNull()
        val first=digit(2) ?: digit(6) ?: number?.groupValues?.get(1)?.toIntOrNull()
        val season=digit(1) ?: digit(5) ?: if(first!=null) dirs.getOrNull(seasonIndex)?.let { seasonDir.matchEntire(it)?.groupValues?.get(1)?.toInt() } ?: 1 else null
        val cut=listOfNotNull(tag?.range?.first,number?.range?.first,release.find(plain)?.range?.first).minOrNull() ?: plain.length
        val prefix=plain.take(cut).trim(' ','.','-','[').ifBlank { fallback }
        val date=year.find(prefix)
        val title=(date?.let { prefix.take(it.range.first) } ?: prefix).replace('.',' ').trim(' ','-','(').replace(Regex("\\s+")," ").ifBlank { stem }
        return Entry(id,source.id,path,title,source.section ?: if(anime) Section.Anime else if(first!=null) Section.Shows else Section.Movies,
            date?.groupValues?.get(1)?.toInt(),season,first,listOfNotNull(digit(3),digit(4),first).maxOrNull())
    }
}
fun next(current:Entry,items:List<Entry>,marks:Map<String,Bookmark> = emptyMap()):Entry? {
    val last=current.last ?: return null
    val season=current.season ?: return null
    if(current.section==Section.Movies)return null
    return items.asSequence().filter { it.series==current.series && it.season!=null && it.episode!=null &&
        (it.season>season || it.season==season && it.episode>last) && marks[it.id]?.watched!=true }
        .minWithOrNull(compareBy({it.season},{it.episode},{it.source!=current.source},{it.path}))
}
class Catalog(ctx:Context):SQLiteOpenHelper(ctx,"tv.db",null,4) {
    internal val historyVersion=MutableStateFlow(0L)
    private val changes=AtomicLong()
    internal val catalogVersion get()=changes.get()
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE source(id TEXT PRIMARY KEY,label TEXT NOT NULL,section TEXT)")
        db.execSQL("CREATE TABLE item(id TEXT PRIMARY KEY,source TEXT,path TEXT,title TEXT,section TEXT,year INTEGER,season INTEGER,episode INTEGER,last INTEGER,titleId TEXT)")
        db.execSQL("CREATE INDEX item_source ON item(source)")
        db.execSQL("CREATE TABLE bookmark(id TEXT PRIMARY KEY,position INTEGER,duration INTEGER,watched INTEGER,updated INTEGER)")
        db.execSQL("CREATE TABLE language(series TEXT PRIMARY KEY,audio TEXT,sub TEXT,off INTEGER)")
        createSubtitles(db)
        createWatchlist(db)
        indexHistory(db)
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){
        if(old<2)createSubtitles(db)
        if(old<3)createWatchlist(db)
        if(old<4){
            db.execSQL("ALTER TABLE item ADD COLUMN titleId TEXT")
            db.compileStatement("UPDATE item SET titleId=? WHERE id=?").use { update ->
                db.rawQuery("SELECT * FROM item ORDER BY rowid",null).use { rows ->
                    while(rows.moveToNext()){
                        val e=entry(rows)
                        update.bindString(1,e.titleId)
                        update.bindString(2,e.id)
                        update.executeUpdateDelete()
                    }
                }
            }
            indexHistory(db)
        }
    }
    private fun indexHistory(db:SQLiteDatabase){
        db.execSQL("CREATE INDEX item_episode ON item(titleId,season,episode)")
        db.execSQL("CREATE INDEX recent_bookmark ON bookmark(updated DESC)")
    }
    private fun createWatchlist(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE watchlist(titleId TEXT PRIMARY KEY)")
    }
    fun setSaved(titleId:String,saved:Boolean) {
        if(saved)writableDatabase.execSQL("INSERT OR IGNORE INTO watchlist VALUES(?)",arrayOf(titleId))
        else writableDatabase.delete("watchlist","titleId=?",arrayOf(titleId))
        changes.incrementAndGet()
    }
    private fun createSubtitles(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE subtitle(video TEXT,uri TEXT,name TEXT,mime TEXT,language TEXT,forced INTEGER,PRIMARY KEY(video,uri))")
    }
    fun subtitles(id:String)=query("SELECT uri,name,mime,language,forced FROM subtitle WHERE video=? ORDER BY name",arrayOf(id)){
        SubtitleFile(it.getString(0),it.getString(1),it.getString(2),it.getString(3),it.getInt(4)!=0)
    }
    private fun <T> query(sql:String,args:Array<String>?=null,map:(Cursor)->T):List<T> =
        readableDatabase.rawQuery(sql,args).use { c -> buildList { while(c.moveToNext()) add(map(c)) } }
    private fun entry(c:Cursor):Entry {
        fun number(i:Int)=if(c.isNull(i)) null else c.getInt(i)
        return Entry(c.getString(0),c.getString(1),c.getString(2),c.getString(3),Section.valueOf(c.getString(4)),number(5),number(6),number(7),number(8))
    }
    fun all()=Library(query("SELECT * FROM item ORDER BY title COLLATE NOCASE,season,episode,path",map=::entry),
        query("SELECT * FROM source ORDER BY label") { Source(it.getString(0),it.getString(1),it.getString(2)?.let(Section::valueOf)) },
        history(),
        query("SELECT titleId FROM watchlist"){it.getString(0)}.toSet())
    fun history()=query("SELECT bookmark.* FROM bookmark JOIN item USING(id)") { it.getString(0) to bookmark(it) }.toMap()
    private fun bookmark(c:Cursor)=Bookmark(c.getLong(1),c.getLong(2),c.getInt(3)!=0,c.getLong(4))
    fun find(id:String)=query("SELECT * FROM item WHERE id=?",arrayOf(id),::entry).firstOrNull()
    fun mark(id:String)=query("SELECT * FROM bookmark WHERE id=?",arrayOf(id),::bookmark).firstOrNull()
    fun following(current:Entry):Entry? {
        val season=current.season ?: return null
        val last=current.last ?: return null
        if(current.section==Section.Movies)return null
        return query("""SELECT i.* FROM item i LEFT JOIN bookmark b USING(id)
            WHERE i.titleId=? AND i.episode IS NOT NULL AND (i.season>? OR (i.season=? AND i.episode>?))
            AND COALESCE(b.watched,0)=0
            ORDER BY i.season,i.episode,i.source!=?,i.path LIMIT 1""",
            arrayOf(current.titleId,season.toString(),season.toString(),last.toString(),current.source),::entry).firstOrNull()
    }
    // Shortcuts need one title, even when the library contains thousands of unrelated files.
    fun resume():Entry? {
        val seen=hashSetOf<String>()
        readableDatabase.rawQuery("""SELECT i.*,b.watched FROM bookmark b JOIN item i USING(id)
            WHERE (b.watched=1 AND i.episode IS NOT NULL) OR (b.watched=0 AND b.position>0 AND b.duration>0)
            ORDER BY b.updated DESC,i.titleId,i.season DESC,i.episode DESC""",null).use { c ->
            while(c.moveToNext()){
                if(!seen.add(c.getString(9)))continue
                val e=entry(c)
                if(c.getInt(10)==0)return e
                following(e)?.let{return it}
            }
        }
        return null
    }
    fun pref(series:String)=query("SELECT audio,sub,off FROM language WHERE series=?",arrayOf(series)) { Languages(it.getString(0),it.getString(1),it.getInt(2)!=0) }.firstOrNull() ?: Languages()
    fun save(id:String,pos:Long,duration:Long,watched:Boolean){
        writableDatabase.execSQL("INSERT OR REPLACE INTO bookmark VALUES(?,?,?,?,?)",
            arrayOf<Any>(id,pos.coerceAtLeast(0),duration.coerceAtLeast(0),if(watched) 1 else 0,System.currentTimeMillis()))
        historyVersion.update { it+1 }
    }
    fun save(series:String,p:Languages)=writableDatabase.execSQL("INSERT OR REPLACE INTO language VALUES(?,?,?,?)",arrayOf<Any?>(series,p.audio,p.text,if(p.off) 1 else 0))
    fun save(s:Source){
        writableDatabase.execSQL("INSERT OR REPLACE INTO source VALUES(?,?,?)",arrayOf(s.id,s.label,s.section?.name))
        changes.incrementAndGet()
    }
    fun save(e:Entry){
        writeEntry(e)
        changes.incrementAndGet()
    }
    private fun writeEntry(e:Entry)=writableDatabase.execSQL("INSERT OR REPLACE INTO item VALUES(?,?,?,?,?,?,?,?,?,?)",
        arrayOf<Any?>(e.id,e.source,e.path,e.title,e.section.name,e.year,e.season,e.episode,e.last,e.titleId))
    fun replace(s:Source,items:List<Entry>?){
        replaceIndex(s,items?.let(::IndexSnapshot))
    }
    fun replaceIndex(s:Source,index:IndexSnapshot?){
        writableDatabase.transaction {
            val exists=rawQuery("SELECT 1 FROM source WHERE id=?",arrayOf(s.id)).use(Cursor::moveToFirst)
            if(!exists)return@transaction
            execSQL("DELETE FROM subtitle WHERE video IN (SELECT id FROM item WHERE source=?)",arrayOf(s.id))
            delete("item","source=?",arrayOf(s.id))
            if(index==null)delete("source","id=?",arrayOf(s.id))
            else{
                index.entries.forEach(::writeEntry)
                index.captions.forEach{(video,files)->
                    files.forEach{f->
                        execSQL("INSERT INTO subtitle VALUES(?,?,?,?,?,?)",arrayOf<Any?>(video,f.uri,f.name,f.mime,f.language,if(f.forced)1 else 0))
                    }
                }
            }
        }
        changes.incrementAndGet()
    }
}
class TVApp:android.app.Application() { val db by lazy { Catalog(this) } }
