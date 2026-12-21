package no.kianosh.kiaplay

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(val versionCode: Int, val versionName: String, val apkUrl: String, val notes: String)

/** Updates Kiaplay straight from the GitHub releases, so no app store or Obtainium is needed. */
object Updater {
  private const val REPO = "Kianosh-Solheim/kiaplay-launcher"

  /** Latest message from the system installer, shown in the settings. */
  var installStatus by mutableStateOf<String?>(null)

  fun currentCode(context: Context): Long = runCatching {
    PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
  }.getOrDefault(0L)

  /** The newest release on GitHub, or null when GitHub can't be reached. */
  suspend fun latest(): ReleaseInfo? = withContext(Dispatchers.IO) {
    runCatching {
      val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
      conn.setRequestProperty("Accept", "application/vnd.github+json")
      conn.setRequestProperty("User-Agent", "Kiaplay")
      conn.connectTimeout = 8000
      conn.readTimeout = 10000
      val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
      conn.disconnect()
      val tag = json.getString("tag_name").removePrefix("v")
      val assets = json.getJSONArray("assets")
      val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
        .firstOrNull { it.getString("name") == "kiaplay.apk" } ?: return@runCatching null
      ReleaseInfo(
        // Tags are 0.1.<build number>, and the build number is also the app's version code.
        versionCode = tag.substringAfterLast('.').toIntOrNull() ?: 0,
        versionName = tag,
        apkUrl = apk.getString("browser_download_url"),
        notes = json.optString("body", "").trim(),
      )
    }.getOrNull()
  }

  /** Downloads the APK to the app's cache, reporting progress from 0 to 1. */
  suspend fun download(context: Context, url: String, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
    val file = File(context.cacheDir, "kiaplay-update.apk")
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.setRequestProperty("User-Agent", "Kiaplay")
    conn.instanceFollowRedirects = true
    conn.connectTimeout = 10000
    conn.readTimeout = 30000
    val total = conn.contentLengthLong
    conn.inputStream.use { input ->
      file.outputStream().use { out ->
        val buf = ByteArray(64 * 1024)
        var done = 0L
        while (true) {
          val n = input.read(buf)
          if (n < 0) break
          out.write(buf, 0, n)
          done += n
          if (total > 0) onProgress(done.toFloat() / total)
        }
      }
    }
    conn.disconnect()
    file
  }

  /** Android must allow Kiaplay to install apps before it can update itself. */
  fun canInstall(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

  fun openInstallPermission(context: Context) {
    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
      SystemShortcuts.open(context, Settings.ACTION_SECURITY_SETTINGS)
    }
  }

  /** Hands the APK to Android's installer; Kiaplay restarts on the new version afterwards. */
  fun install(context: Context, apk: File) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
      setAppPackageName(context.packageName)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
      }
    }
    val id = installer.createSession(params)
    installer.openSession(id).use { session ->
      session.openWrite("kiaplay.apk", 0, apk.length()).use { out ->
        apk.inputStream().use { it.copyTo(out) }
        session.fsync(out)
      }
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
      val pending = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags)
      session.commit(pending.intentSender)
    }
  }
}

/** Receives the installer's answer: asks the user to confirm, or reports an error. */
class UpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        Updater.installStatus = "Bekreft installasjonen på skjermen"
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
          it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          runCatching { context.startActivity(it) }
        }
      }
      PackageInstaller.STATUS_SUCCESS -> Updater.installStatus = "Oppdatert"
      else -> {
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "kode $status"
        Updater.installStatus = "Installasjonen feilet: $msg"
      }
    }
  }
}

/** The "Oppdateringer" block in the settings. */
@Composable
fun UpdatePanel(state: AppState, accent: Color) {
  val prefs = state.prefs
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var progress by remember { mutableFloatStateOf(0f) }
  var message by remember { mutableStateOf("") }
  val update = state.update

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Txt("Installert: KIAPLAY ${BuildInfo.versionName}", Kp.vt(24.sp))
    if (update != null) {
      Txt("Ny versjon: ${update.versionName}", Kp.vt(24.sp, Kp.Green))
      update.notes.lineSequence().firstOrNull { it.isNotBlank() }?.let {
        Txt(it, Kp.vt(20.sp, Kp.Body), maxLines = 2)
      }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      if (update == null) {
        KpButton("SØK ETTER OPPDATERING", accent, {
          if (busy) return@KpButton
          busy = true
          message = "Ser etter oppdatering …"
          scope.launch {
            val found = state.checkForUpdate(context)
            message = when {
              found == null -> "Fikk ikke kontakt med GitHub"
              state.update == null -> "Du har nyeste versjon"
              else -> ""
            }
            busy = false
          }
        }, height = 44.dp, fontSize = 18)
      } else {
        KpButton("⬇ OPPDATER TIL ${update.versionName}", accent, {
          if (busy) return@KpButton
          if (!Updater.canInstall(context)) {
            message = "Gi Kiaplay lov til å installere apper, og trykk Oppdater igjen"
            Updater.openInstallPermission(context)
            return@KpButton
          }
          busy = true
          progress = 0f
          message = "Laster ned …"
          scope.launch {
            runCatching {
              val apk = Updater.download(context, update.apkUrl) { progress = it }
              message = "Installerer … Kiaplay starter på nytt"
              withContext(Dispatchers.IO) { Updater.install(context, apk) }
            }.onFailure { message = "Feil: ${it.message ?: "ukjent"}" }
            busy = false
          }
        }, primary = true, height = 44.dp, fontSize = 18)
      }
    }
    if (busy && progress > 0f) ProgressBar(progress, accent, 420.dp)
    val status = Updater.installStatus ?: message
    if (status.isNotBlank()) Txt(status, Kp.vt(22.sp, Kp.Muted), maxLines = 2)
    Focusable(onClick = { prefs.updateAutoUpdate(!prefs.autoUpdate) }) { focused ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt(if (prefs.autoUpdate) "☑" else "☐", Kp.vt(26.sp, if (focused) accent else Kp.Cream))
        Txt("Se etter oppdateringer automatisk", Kp.vt(22.sp, if (focused) Kp.Cream else Kp.Muted))
      }
    }
  }
}
