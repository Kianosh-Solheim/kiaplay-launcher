package no.kianosh.kiaplay.remote

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.muntashirakon.adb.AdbPairingRequiredException
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Black = Color(0xFF000000)
private val Surface = Color(0xFF141110)
private val Border = Color(0xFF2A2420)
private val Cream = Color(0xFFEFE4CC)
private val Muted = Color(0xFF8F8579)
private val Red = Color(0xFFE0402E)
private val Green = Color(0xFF8DB580)
private val Mustard = Color(0xFFD9A441)
private val Anton = FontFamily(Font(R.font.anton))
private val Vt = FontFamily(Font(R.font.vt323))

private fun anton(size: TextUnit, color: Color = Cream) = TextStyle(fontFamily = Anton, fontSize = size, color = color, letterSpacing = 2.sp)
private fun vt(size: TextUnit, color: Color = Cream) = TextStyle(fontFamily = Vt, fontSize = size, color = color)

private const val KIAPLAY = "no.kianosh.kiaplay"
private const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
private const val GOOGLE_SETUP = "com.google.android.tungsten.setupwraith"

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent { RemoteApp() }
  }
}

@Composable
private fun RemoteApp() {
  val context = LocalContext.current
  val prefs = remember { context.getSharedPreferences("adb", Context.MODE_PRIVATE) }
  val scope = rememberCoroutineScope()
  val adb = remember { AdbManager.get(context) }

  var ip by remember { mutableStateOf(prefs.getString("ip", "") ?: "") }
  var pairPort by remember { mutableStateOf("") }
  var code by remember { mutableStateOf("") }
  var connectPort by remember { mutableStateOf(prefs.getString("port", "") ?: "") }
  var command by remember { mutableStateOf("") }
  var connected by remember { mutableStateOf(false) }
  var busy by remember { mutableStateOf(false) }
  var progress by remember { mutableFloatStateOf(0f) }
  var log by remember { mutableStateOf("Klar. Slå på Trådløs feilsøking på TV-en først.") }

  fun say(line: String) { log = (line + "\n" + log).take(6000) }

  var job by remember { mutableStateOf<Job?>(null) }
  var doing by remember { mutableStateOf("") }

  fun run(label: String, block: suspend () -> String) {
    if (busy) {
      say("Vent, holder på: $doing. Trykk AVBRYT hvis det står fast.")
      return
    }
    busy = true
    doing = label
    say("› $label")
    job = scope.launch {
      val result = runCatching { block() }
      result.onSuccess { if (it.isNotBlank()) say(it) }
      result.onFailure { e ->
        say(
          when (e) {
            is AdbPairingRequiredException -> "TV-en kjenner ikke telefonen ennå. Par med kode først."
            else -> "Feil: ${e.message ?: e.javaClass.simpleName}"
          },
        )
      }
      connected = runCatching { adb.isConnected }.getOrDefault(false)
      busy = false
      doing = ""
      progress = 0f
    }
  }

  fun cancel() {
    job?.cancel()
    busy = false
    doing = ""
    progress = 0f
    connected = runCatching { adb.isConnected }.getOrDefault(false)
    say("Avbrutt.")
  }

  /** Connects to the TV, finding the port over the network when it isn't known. */
  suspend fun findPort(host: String): Int {
    say("Leter etter TV-en på nettverket …")
    return findConnectPort(context, host)
      ?: error("Fant ikke porten. Ta bilde av Trådløs feilsøking-skjermen (der IP-adresse og port står øverst).")
  }

  suspend fun connectTo(host: String, knownPort: Int?): String {
    val port: Int = knownPort ?: findPort(host)
    connectPort = port.toString()
    prefs.edit().putString("ip", host).putString("port", connectPort).apply()
    withContext(Dispatchers.IO) { if (adb.isConnected) adb.disconnect() }
    // Never wait forever on the TV.
    blocking(15_000, "koble til") { adb.connect(host, port) }
    return if (adb.isConnected) "Tilkoblet $host:$port." else "Fikk ikke koblet til."
  }

  // Photo of the TV screen → read IP, port and code → pair and/or connect by itself.
  val photoUri = remember {
    val dir = File(context.cacheDir, "photos").apply { mkdirs() }
    FileProvider.getUriForFile(context, context.packageName + ".photos", File(dir, "tv.jpg"))
  }
  val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
    if (!ok) return@rememberLauncherForActivityResult
    run("Leser bildet") {
      val info = readTvScreen(context, photoUri)
      if (info.ip == null) error("Fant ingen IP-adresse i bildet. Prøv igjen litt nærmere skjermen.")
      ip = info.ip
      say("Fant ${info.ip}:${info.port ?: "?"}" + (info.code?.let { " og kode $it" } ?: ""))
      if (info.code != null && info.port != null && connected) {
        "Allerede paret og tilkoblet. Du trenger ikke pare igjen."
      } else if (info.code != null && info.port != null) {
        pairPort = info.port.toString()
        code = info.code
        prefs.edit().putString("ip", info.ip).apply()
        say("Parer …")
        val paired = blocking(20_000, "pare") { adb.pair(info.ip, info.port, info.code) }
        if (!paired) error("Paringen feilet. Ta et nytt bilde, koden kan ha byttet.")
        say("Paret! Gå tilbake til Trådløs feilsøking på TV-en.")
        connectTo(info.ip, null)
      } else {
        connectTo(info.ip, info.port)
      }
    }
  }

  // Reconnect by itself when the app opens, if this TV has been paired before.
  LaunchedEffect(Unit) {
    if (ip.isNotBlank()) run("Kobler til $ip igjen") { connectTo(ip, null) }
  }

  fun requireConnection(): Boolean {
    if (!connected) say("Koble til TV-en først.")
    return connected
  }

  val pickApk = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
    if (uri == null || !requireConnection()) return@rememberLauncherForActivityResult
    val size = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
      if (it.moveToFirst()) it.getLong(0) else -1L
    } ?: -1L
    run("Installerer APK fra telefonen") {
      if (size <= 0) error("Fant ikke filstørrelsen")
      adb.installApk(size, { context.contentResolver.openInputStream(uri)!! }) { progress = it }
    }
  }

  Column(
    Modifier
      .fillMaxSize()
      .background(Black)
      .safeDrawingPadding()
      .imePadding()
      .verticalScroll(rememberScrollState())
      .padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    BasicText("KIAPLAY ADB", style = anton(34.sp, Red))
    BasicText(
      if (connected) "● Tilkoblet $ip" else "○ Ikke tilkoblet",
      style = vt(24.sp, if (connected) Green else Muted),
    )
    if (busy) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText("⏳ $doing …", Modifier.weight(1f), style = vt(22.sp, Mustard))
        KButton("AVBRYT", false, modifier = Modifier.width(110.dp), height = 44.dp) { cancel() }
      }
    }

    KButton("📷 TA BILDE AV TV-SKJERMEN", busy, primary = true, height = 64.dp) {
      takePhoto.launch(photoUri)
    }
    Hint("Ta bilde av «Koble til enhet med kode» første gang, eller av Trådløs feilsøking-skjermen senere. Appen leser IP, port og kode og kobler til selv.")

    Heading("1 · PAR MED TV-EN (FØRSTE GANG)")
    Hint("TV: Innstillinger → System → Utvikleralternativer → Trådløs feilsøking → Koble til enhet med kode.")
    Field("IP-adresse til TV-en", ip, KeyboardType.Uri) { ip = it.trim() }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Field("Paringsport", pairPort, KeyboardType.Number, Modifier.weight(1f)) { pairPort = it.trim() }
      Field("Sekssifret kode", code, KeyboardType.Number, Modifier.weight(1f)) { code = it.trim() }
    }
    KButton("PAR", busy) {
      prefs.edit().putString("ip", ip).apply()
      if (connected) {
        say("Allerede paret og tilkoblet. Du trenger ikke pare igjen.")
        return@KButton
      }
      run("Parer med $ip:$pairPort") {
        val ok = blocking(20_000, "pare") { adb.pair(ip, pairPort.toInt(), code) }
        if (ok) "Paret! Koble til med porten som står øverst under Trådløs feilsøking." else "Paringen feilet. Sjekk koden og porten."
      }
    }

    Heading("2 · KOBLE TIL")
    Hint("La porten stå tom, så finner appen den selv. Ellers: porten øverst under Trådløs feilsøking.")
    Field("Port", connectPort, KeyboardType.Number) { connectPort = it.trim() }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      KButton("KOBLE TIL", busy, primary = true, modifier = Modifier.weight(1f)) {
        prefs.edit().putString("ip", ip).putString("port", connectPort).apply()
        run("Kobler til $ip") { connectTo(ip, connectPort.toIntOrNull()) }
      }
      KButton("KOBLE FRA", busy, modifier = Modifier.weight(1f)) {
        run("Kobler fra") { withContext(Dispatchers.IO) { adb.disconnect() }; "Frakoblet." }
      }
    }

    Heading("3 · HANDLINGER")
    KButton("⌂ BRUK KIAPLAY SOM STARTSKJERM", busy, primary = true) {
      if (!requireConnection()) return@KButton
      run("Slår av Google TV-startskjermen") {
        val a = adb.shell("pm disable-user --user 0 $GOOGLE_HOME")
        val b = adb.shell("pm disable-user --user 0 $GOOGLE_SETUP")
        "$a\n$b\nTrykk Hjem på fjernkontrollen."
      }
    }
    KButton("↺ TILBAKE TIL GOOGLE TV", busy) {
      if (!requireConnection()) return@KButton
      run("Slår på Google TV-startskjermen") {
        adb.shell("pm enable $GOOGLE_HOME") + "\n" + adb.shell("pm enable $GOOGLE_SETUP")
      }
    }
    KButton("⬇ INSTALLER NYESTE KIAPLAY", busy) {
      if (!requireConnection()) return@KButton
      run("Laster ned nyeste Kiaplay fra GitHub") {
        val (url, size) = latestKiaplayApk() ?: error("Fant ingen release på GitHub")
        say("Sender til TV-en …")
        adb.installApk(size, { URL(url).openConnection().apply { setRequestProperty("User-Agent", "Kiaplay ADB") }.getInputStream() }) {
          progress = it
        }
      }
    }
    KButton("📁 INSTALLER APK FRA TELEFONEN", busy) {
      if (requireConnection()) pickApk.launch("application/vnd.android.package-archive")
    }
    KButton("▶ START KIAPLAY", busy) {
      if (!requireConnection()) return@KButton
      run("Starter Kiaplay") { adb.shell("monkey -p $KIAPLAY -c android.intent.category.LEANBACK_LAUNCHER 1") }
    }
    if (busy && progress > 0f) {
      Box(Modifier.fillMaxWidth().height(6.dp).background(Border)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp).background(Red))
      }
    }

    Heading("4 · EGEN KOMMANDO")
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Field("adb shell …", command, KeyboardType.Ascii, Modifier.weight(1f)) { command = it }
      KButton("KJØR", busy, primary = true, modifier = Modifier.width(96.dp)) {
        if (!requireConnection() || command.isBlank()) return@KButton
        val cmd = command.removePrefix("adb shell ").removePrefix("adb ")
        run("adb shell $cmd") { adb.shell(cmd) }
      }
    }

    Heading("LOGG")
    BasicText(
      log,
      Modifier
        .fillMaxWidth()
        .heightIn(min = 120.dp)
        .clip(RoundedCornerShape(3.dp))
        .background(Surface)
        .padding(12.dp),
      style = vt(18.sp, Green),
    )
    Spacer(Modifier.height(24.dp))
  }
}

/** URL and size of kiaplay.apk in the newest GitHub release. */
private suspend fun latestKiaplayApk(): Pair<String, Long>? = withContext(Dispatchers.IO) {
  runCatching {
    val conn = URL("https://api.github.com/repos/Kianosh-Solheim/kiaplay-launcher/releases/latest").openConnection() as HttpURLConnection
    conn.setRequestProperty("Accept", "application/vnd.github+json")
    conn.setRequestProperty("User-Agent", "Kiaplay ADB")
    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
    val assets = json.getJSONArray("assets")
    (0 until assets.length()).map { assets.getJSONObject(it) }
      .firstOrNull { it.getString("name") == "kiaplay.apk" }
      ?.let { it.getString("browser_download_url") to it.getLong("size") }
  }.getOrNull()
}

@Composable
private fun Heading(text: String) {
  Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
    BasicText(text, style = vt(22.sp, Mustard))
    Box(Modifier.fillMaxWidth().height(2.dp).background(Border))
  }
}

@Composable
private fun Hint(text: String) {
  BasicText(text, style = vt(18.sp, Muted))
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    BasicText(label, style = vt(18.sp, Muted))
    BasicTextField(
      value = value,
      onValueChange = onChange,
      singleLine = true,
      textStyle = vt(24.sp),
      cursorBrush = SolidColor(Red),
      keyboardOptions = KeyboardOptions(keyboardType = type),
      modifier = Modifier
        .fillMaxWidth()
        .border(2.dp, Border, RoundedCornerShape(3.dp))
        .background(Surface)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    )
  }
}

@Composable
private fun KButton(
  text: String,
  busy: Boolean,
  modifier: Modifier = Modifier.fillMaxWidth(),
  primary: Boolean = false,
  height: Dp = 52.dp,
  onClick: () -> Unit,
) {
  Box(
    modifier
      .height(height)
      .clip(RoundedCornerShape(3.dp))
      .background(if (primary) Red else Black)
      .border(2.dp, if (primary) Red else Border, RoundedCornerShape(3.dp))
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    BasicText(text, style = anton(18.sp, if (busy) Muted else Cream))
  }
}

/**
 * Runs a blocking ADB call on its own thread and gives up after [timeoutMs], so a TV that
 * stops answering (for example a closed pairing window) can't freeze the app.
 */
suspend fun <T> blocking(timeoutMs: Long, what: String, block: () -> T): T {
  val result = CompletableDeferred<Result<T>>()
  Thread({ result.complete(runCatching(block)) }, "adb-$what").apply { isDaemon = true }.start()
  val r = withTimeoutOrNull(timeoutMs) { result.await() }
    ?: error("TV-en svarte ikke (prøvde å $what i ${timeoutMs / 1000} s).")
  return r.getOrThrow()
}
