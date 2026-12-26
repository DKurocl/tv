package ua.olex.tv

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ua.olex.family.*

@Composable internal fun SourceSettings(close:()->Unit,save:(Server,String,Section?)->Unit) {
    var protocol by rememberSaveable { mutableStateOf(Protocol.WebDAV) }
    var label by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf<Section?>(null) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Server?>(null) }
    fun submit(s:Server) { save(s,label.trim().ifBlank{s.uri.host},type) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        val selected=pending
        pending=null
        if(it)selected?.let(::submit)
        else error="Allow local network access to connect to this share."
    }
    val context=androidx.compose.ui.platform.LocalContext.current
    PageHost(picker,{null},{if(it==null)0 else 1},{picker=null}) { page ->
        if(page=="Protocol"){
            ChoicePage("Protocol",Protocol.entries.map(Protocol::name),protocol.ordinal,{picker=null}){
                protocol=Protocol.entries[it];user="";password="";error=null
            }
        }else if(page=="Contents"){
            ChoicePage("Contents",listOf("Automatic")+Section.entries.map(Section::name),(type?.ordinal ?: -1)+1,{picker=null}){
                type=Section.entries.getOrNull(it-1)
            }
        }else CompositionLocalProvider(LocalBackHost provides true){
            PageScaffold("Network source",close,Modifier.imePadding()){
                FamilyRow(RowPlace.Alone,"Protocol",protocol.name,onClick={picker="Protocol"})
                OutlinedTextField(label,{label=it},Modifier.fillMaxWidth(),label={Text("Source name")},singleLine=true)
                OutlinedTextField(address,{address=it},Modifier.fillMaxWidth(),label={Text(if(protocol==Protocol.SMB) "SMB share address" else "HTTPS server address")},singleLine=true)
                if(protocol!=Protocol.Jellyfin)OutlinedTextField(user,{user=it},Modifier.fillMaxWidth(),label={Text("Username (optional)")},singleLine=true)
                OutlinedTextField(password,{password=it},Modifier.fillMaxWidth(),label={Text(if(protocol==Protocol.Jellyfin) "API key" else "Password")},
                    singleLine=true,visualTransformation=PasswordVisualTransformation())
                FamilyRow(RowPlace.Alone,"Contents",type?.name ?: "Automatic",onClick={picker="Contents"})
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium)}
                FamilyButton("Add source",{
                    val s=Server(protocol,address.trim(),user.trim(),password)
                    runCatching{s.validate()}.onSuccess{
                        if(protocol==Protocol.SMB && context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                            pending=s;permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        }else submit(s)
                    }.onFailure{error=it.message ?: "Invalid source address."}
                },kind=ButtonKind.PRIMARY)
                if(protocol!=Protocol.SMB && context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                    FamilyButton("Allow local network access",{
                        pending=null
                        permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    },kind=ButtonKind.TEXT)
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
