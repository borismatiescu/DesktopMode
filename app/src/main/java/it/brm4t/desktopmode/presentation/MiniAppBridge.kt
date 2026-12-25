package it.brm4t.desktopmode.presentation

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Base64
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.festa.PhoneParty
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Ponte `window.fdc` per le mini-app installate: poche funzioni dell'app, ognuna con un permesso
 * che la pagina dichiara nell'HTML e l'utente approva all'installazione:
 *
 * ```html
 * <meta name="fdc-permissions" content="files, notifications, apps, party">
 * ```
 *
 * - `files`: leggere/scrivere file nella SUA cartella Documenti/Mini-app/<nome> (nient'altro)
 * - `notifications`: notifiche sul monitor e sul telefono (`fdc.notify`)
 * - `apps`: aprire siti in FireBrowser, i suoi file con le app interne, le app interne
 * - `party`: gioco con gli amici dal browser del loro telefono (`fdc.party`, vedi [MiniAppParty])
 * - `ai`: domande al modello dell'Assistente, sul telefono (`fdc.ai`, vedi [MiniAppAi])
 *
 * Le chiamate arrivano a [MiniAppServer] come POST su `/__fdc/api` della porta della mini-app,
 * con un codice segreto ([tokenFor]) scritto solo nella pagina servita: altri siti non possono
 * usarle (niente CORS, intestazione personalizzata e controllo dell'Origin).
 */
object MiniAppBridge {
    const val PERM_FILES = MiniAppMeta.PERM_FILES
    const val PERM_NOTIFICATIONS = MiniAppMeta.PERM_NOTIFICATIONS
    const val PERM_APPS = MiniAppMeta.PERM_APPS
    const val PERM_PARTY = MiniAppMeta.PERM_PARTY
    const val PERM_AI = MiniAppMeta.PERM_AI
    val PERMS = MiniAppMeta.PERMS

    const val API_PATH = "__fdc/api"
    /** Stream degli eventi della festa (SSE, vedi [MiniAppParty.stream]). */
    const val PARTY_PATH = "__fdc/party"
    const val TOKEN_HEADER = "x-fdc-token"
    /** Massimo per un file scritto dalla pagina. */
    const val MAX_FILE_BYTES = 20L * 1024 * 1024

    private var appContext: Context? = null
    private val tokens = ConcurrentHashMap<String, String>()
    private val random = SecureRandom()
    private val main = Handler(Looper.getMainLooper())

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Descrizione dei permessi per la finestra di installazione. */
    fun describe(perm: String): String = when (perm) {
        PERM_FILES -> "File: legge e salva file nella sua cartella Documenti/Mini-app"
        PERM_NOTIFICATIONS -> "Notifiche: avvisi sul monitor e sul telefono"
        PERM_APPS -> "App: apre siti, i suoi file e le app interne"
        PERM_PARTY -> "Festa: gli amici giocano dal browser del loro telefono (QR sul monitor, rete locale)"
        PERM_AI -> "AI: fa domande all'Assistente sul telefono (niente esce dal telefono; mentre risponde il telefono lavora di più)"
        else -> perm
    }

    /** Permessi dichiarati nella pagina (solo quelli che conosciamo). */
    fun declared(html: String): List<String> = MiniAppMeta.declared(html)

    /** Codice segreto della mini-app (nuovo a ogni avvio dell'app). */
    fun tokenFor(appId: String): String = tokens.getOrPut(appId) {
        val b = ByteArray(24)
        random.nextBytes(b)
        Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Mini-app servita su questo indirizzo (http://127.0.0.1:porta/...). */
    fun appForUrl(url: String?): WebApp? {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (u.host != MiniApps.LOOPBACK || u.port <= 0) return null
        return WebApps.list.firstOrNull { it.local && it.port == u.port }
    }

    fun hasPermission(url: String?, perm: String): Boolean = appForUrl(url)?.permissions?.contains(perm) == true

    /** Script inserito in testa alla pagina: definisce `window.fdc`. */
    fun script(appId: String): String {
        val token = tokenFor(appId)
        return """<script>(function(){if(window.fdc)return;var T="$token";
function call(a,g){return fetch("/$API_PATH",{method:"POST",headers:{"Content-Type":"application/json","X-FDC-Token":T},body:JSON.stringify({action:a,args:g||{}})}).then(function(r){return r.json()}).then(function(j){if(!j.ok)throw new Error(j.error||"Errore");return j.result})}
function blobToDataUrl(b){return new Promise(function(ok,ko){var r=new FileReader();r.onload=function(){ok(r.result)};r.onerror=function(){ko(r.error)};r.readAsDataURL(b)})}
function party(){var h={},inp={},es=null,P;
function emit(t,e){(h[t]||[]).slice().forEach(function(f){try{f(e)}catch(x){console.error(x)}})}
function open(){if(es)return;es=new EventSource("/$PARTY_PATH?token="+encodeURIComponent(T));es.onmessage=function(m){var a;try{a=JSON.parse(m.data)}catch(x){return}a.forEach(function(e){if(e.type==="input")inp[e.seat]=e;if(e.type==="leave")delete inp[e.seat];if(e.type==="stop"){inp={};if(es){es.close();es=null}}emit(e.type,e);emit("*",e)})}}
function none(s){return{type:"input",seat:s,x:0,y:0,a:false,b:false,c:false,d:false,start:false,tilt:null}}
P={start:function(o){return call("party.start",o||{}).then(function(r){open();return r})},
stop:function(){if(es){es.close();es=null}inp={};return call("party.stop")},
on:function(t,f){(h[t]=h[t]||[]).push(f);return P},
off:function(t,f){h[t]=(h[t]||[]).filter(function(g){return g!==f});return P},
send:function(s,d){return call("party.send",{seat:s,data:d===undefined?null:d})},
broadcast:function(d){return call("party.broadcast",{data:d===undefined?null:d})},
players:function(){return call("party.players")},
info:function(){return call("party.info")},
panel:function(m){return call("party.panel",{mode:String(m)})},
input:function(s){return inp[s]||none(s)}};
return P}
function ai(){
function run(p,cb,o){o=o||{};return call("ai.start",{prompt:String(p),system:o.system==null?null:String(o.system),temperature:o.temperature==null?null:+o.temperature,maxTokens:o.maxTokens==null?null:+o.maxTokens}).then(function(r){var id=r.id,txt="";
function step(){return call("ai.poll",{id:id,from:txt.length}).then(function(s){if(s.text){txt+=s.text;if(cb){try{cb(s.text,txt)}catch(x){console.error(x)}}}if(s.error)throw new Error(s.error);return s.done?txt:step()})}
return step()})}
function json(p,o){return run(String(p)+"\n\nRispondi solo con JSON valido, senza testo prima o dopo.",null,o).then(function(t){var m=t.replace(/```(?:json)?/g,""),a=m.indexOf("{"),b=m.indexOf("["),s=(b>=0&&(a<0||b<a))?b:a,e=Math.max(m.lastIndexOf("}"),m.lastIndexOf("]"));if(s<0||e<s)throw new Error("La risposta non contiene JSON");return JSON.parse(m.slice(s,e+1))})}
return{status:function(){return call("ai.status")},ask:function(p,o){return run(p,null,o)},stream:function(p,cb,o){return run(p,cb,o)},json:json,stop:function(){return call("ai.stop")}}}
function notify(t,b){if(!("Notification" in window))return Promise.reject(new Error("Notifiche non disponibili"));return Notification.requestPermission().then(function(p){if(p!=="granted")throw new Error("Notifiche non consentite");new Notification(String(t),{body:b==null?"":String(b)});return true})}
window.fdc={version:1,
info:function(){return call("info")},
files:{list:function(){return call("files.list")},
read:function(n){return call("files.read",{name:n})},
readDataUrl:function(n){return call("files.read",{name:n,dataUrl:true})},
write:function(n,t){return call("files.write",{name:n,text:String(t)})},
writeDataUrl:function(n,d){return call("files.write",{name:n,dataUrl:String(d)})},
writeBlob:function(n,b){return blobToDataUrl(b).then(function(d){return call("files.write",{name:n,dataUrl:d})})},
remove:function(n){return call("files.delete",{name:n})}},
notify:notify,
openUrl:function(u){return call("open",{url:String(u)})},
openFile:function(n){return call("open",{file:String(n)})},
openApp:function(id){return call("open",{app:String(id)})},
party:party(),
ai:ai()};
try{document.dispatchEvent(new Event("fdcready"))}catch(e){}})();</script>"""
    }

    /** Inserisce lo script nella pagina HTML (dopo `<head>`, altrimenti all'inizio). */
    fun inject(html: String, appId: String): String {
        // Pagina di un gioco della Festa sul telefono: in più `fdc.table` lato host.
        val s = script(appId) + if (appId == PhoneParty.BRIDGE_ID) PhoneParty.hostScript(tokenFor(appId)) else ""
        val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        return if (head != null) html.substring(0, head.range.last + 1) + s + html.substring(head.range.last + 1) else s + html
    }

    // ------------------------------------------------------------------ API

    class BridgeError(message: String) : Exception(message)

    /** Esegue una chiamata della pagina. Restituisce il JSON della risposta. */
    fun handle(appId: String, body: String): JSONObject = if (appId == PhoneParty.BRIDGE_ID) PhoneParty.bridge(body) else try {
        val app = WebApps.byId(appId) ?: throw BridgeError("Mini-app non installata")
        val req = JSONObject(body)
        val args = req.optJSONObject("args") ?: JSONObject()
        val result: Any = when (val action = req.optString("action")) {
            "info" -> JSONObject()
                .put("name", app.name)
                .put("permissions", JSONArray(app.permissions.toList()))
                .put("folder", if (PERM_FILES in app.permissions) "Documenti/Mini-app/" + folderName(app) else JSONObject.NULL)
            "files.list" -> listFiles(require(app, PERM_FILES))
            "files.read" -> readFile(require(app, PERM_FILES), args)
            "files.write" -> writeFile(require(app, PERM_FILES), args)
            "files.delete" -> {
                val f = fileIn(dirOf(require(app, PERM_FILES)), args.optString("name"))
                f.isFile && f.delete()
            }
            "open" -> open(require(app, PERM_APPS), args)
            else -> when {
                action.startsWith("party.") -> MiniAppParty.handle(require(app, PERM_PARTY), action, args)
                action.startsWith("ai.") -> MiniAppAi.handle(require(app, PERM_AI), action, args)
                else -> throw BridgeError("Funzione sconosciuta: $action")
            }
        }
        JSONObject().put("ok", true).put("result", result)
    } catch (e: BridgeError) {
        JSONObject().put("ok", false).put("error", e.message)
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("error", e.message ?: "Errore")
    }

    private fun require(app: WebApp, perm: String): WebApp {
        if (perm !in app.permissions) throw BridgeError("Permesso \"$perm\" non concesso a questa mini-app")
        return app
    }

    // --- File ---

    /** Nome della cartella: fissato al primo uso (dal nome della mini-app). */
    private fun folderName(app: WebApp): String {
        if (app.folder.isNotBlank()) return app.folder
        val name = app.name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trim('.').ifBlank { app.id }.take(60)
        val updated = app.copy(folder = name)
        main.post { WebApps.put(WebApps.byId(app.id)?.copy(folder = name) ?: updated) }
        return name
    }

    private fun dirOf(app: WebApp): File {
        val ctx = appContext ?: throw BridgeError("App non pronta")
        if (!hasFilesAccess(ctx)) throw BridgeError("Serve l'accesso ai file: aprilo dal gestore File")
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        return File(docs, "Mini-app/" + folderName(app)).apply { mkdirs() }
    }

    /** Solo nomi semplici: niente cartelle, niente "..", niente file nascosti. */
    private fun fileIn(dir: File, name: String): File {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 120 || clean.startsWith(".") ||
            clean.any { it == '/' || it == '\\' || it < ' ' }
        ) {
            throw BridgeError("Nome di file non valido: $name")
        }
        return File(dir, clean)
    }

    private fun listFiles(app: WebApp): JSONArray {
        val arr = JSONArray()
        dirOf(app).listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedBy { it.name.lowercase() }?.forEach {
            arr.put(JSONObject().put("name", it.name).put("size", it.length()).put("modified", it.lastModified()))
        }
        return arr
    }

    private fun readFile(app: WebApp, args: JSONObject): String {
        val f = fileIn(dirOf(app), args.optString("name"))
        if (!f.isFile) throw BridgeError("File non trovato: ${f.name}")
        if (f.length() > MAX_FILE_BYTES) throw BridgeError("File troppo grande")
        return if (args.optBoolean("dataUrl", false)) {
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
                ?: "application/octet-stream"
            "data:$mime;base64," + Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
        } else {
            f.readText()
        }
    }

    private fun writeFile(app: WebApp, args: JSONObject): Boolean {
        val f = fileIn(dirOf(app), args.optString("name"))
        val bytes = when {
            args.has("dataUrl") -> {
                val d = args.getString("dataUrl")
                val comma = d.indexOf(',')
                if (!d.startsWith("data:") || comma < 0) throw BridgeError("dataUrl non valido")
                val meta = d.substring(5, comma)
                val payload = d.substring(comma + 1)
                if (meta.endsWith(";base64")) Base64.decode(payload, Base64.DEFAULT) else Uri.decode(payload).toByteArray()
            }
            else -> args.optString("text").toByteArray()
        }
        if (bytes.size > MAX_FILE_BYTES) throw BridgeError("File troppo grande")
        f.writeBytes(bytes)
        return true
    }

    // --- Aprire siti, file, app ---

    private fun open(app: WebApp, args: JSONObject): Boolean {
        val controller = DesktopSession.presentationHost as? PresentationController
            ?: throw BridgeError("Desktop non attivo")
        when {
            args.has("url") -> {
                val url = args.getString("url")
                val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
                if (scheme != "http" && scheme != "https") throw BridgeError("Indirizzo non valido")
                main.post { controller.openInBrowser(url) }
            }
            args.has("file") -> {
                if (PERM_FILES !in app.permissions) throw BridgeError("Permesso \"files\" non concesso a questa mini-app")
                val f = fileIn(dirOf(app), args.getString("file"))
                if (!f.isFile) throw BridgeError("File non trovato: ${f.name}")
                main.post { controller.openFile(f) }
            }
            args.has("app") -> {
                val id = when (val a = args.getString("app").lowercase()) {
                    "browser", "firebrowser" -> APP_FIRE
                    "files", "file" -> APP_FILES
                    "notes", "note" -> APP_NOTES
                    "settings", "impostazioni" -> APP_SCREENS
                    else -> throw BridgeError("App sconosciuta: $a")
                }
                main.post {
                    if (id == APP_FILES && PERM_FILES in app.permissions) {
                        runCatching { dirOf(app) }.getOrNull()?.let { controller.open(APP_FILES, FilesState().apply { dir = it }) }
                            ?: controller.open(APP_FILES)
                    } else {
                        controller.open(id)
                    }
                }
            }
            else -> throw BridgeError("Cosa aprire? (url, file o app)")
        }
        return true
    }
}
