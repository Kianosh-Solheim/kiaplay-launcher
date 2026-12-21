package no.kianosh.kiaplay

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Helpers for making Kiaplay the TV's home screen. */
object HomeScreenSetting {
  private const val GOOGLE_TV_HOME = "com.google.android.apps.tv.launcherx"

  /** The package that opens when Home is pressed. */
  fun currentHome(context: Context): String? {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
  }

  fun isDefault(context: Context) = currentHome(context) == context.packageName

  fun googleHomeEnabled(context: Context): Boolean = runCatching {
    context.packageManager.getApplicationInfo(GOOGLE_TV_HOME, 0).enabled
  }.getOrDefault(false)

  /**
   * Tries, in order: Android's "default home app" dialog, the system's home-app setting, and its
   * default-apps page. Returns false when the TV offers none of them (normal on Google TV).
   */
  fun openSystemChooser(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val roles = context.getSystemService(RoleManager::class.java)
      if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
        val intent = roles.createRequestRoleIntent(RoleManager.ROLE_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (start(context, intent)) return true
      }
    }
    if (start(context, Intent(Settings.ACTION_HOME_SETTINGS))) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
      start(context, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    ) {
      return true
    }
    return false
  }

  private fun start(context: Context, intent: Intent): Boolean {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (intent.resolveActivity(context.packageManager) == null) return false
    return runCatching { context.startActivity(intent) }.isSuccess
  }
}

/** The "Startskjerm" block in the settings. */
@Composable
fun HomeScreenPanel(accent: Color) {
  val context = LocalContext.current
  var refresh by remember { mutableIntStateOf(0) }
  var showAdb by remember { mutableStateOf(false) }
  // Re-read whenever the user comes back to this screen or presses a button.
  val isDefault = remember(refresh) { HomeScreenSetting.isDefault(context) }
  val googleOn = remember(refresh) { HomeScreenSetting.googleHomeEnabled(context) }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Txt(
      if (isDefault) "● Kiaplay er startskjermen" else "○ Google TV er startskjermen",
      Kp.vt(24.sp, if (isDefault) Kp.Green else Kp.Muted),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      KpButton("⌂ VELG STARTSKJERM", accent, {
        val opened = HomeScreenSetting.openSystemChooser(context)
        showAdb = !opened
        refresh++
      }, height = 44.dp, fontSize = 18)
      KpButton(if (showAdb) "SKJUL VEILEDNING" else "VEILEDNING", accent, { showAdb = !showAdb; refresh++ }, height = 44.dp, fontSize = 18)
    }
    if (showAdb) {
      Column(
        Modifier.fillMaxWidth().clip(corner).background(Kp.Surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Txt(
          "Google TV har ingen egen innstilling for å bytte startskjerm. Kjør dette fra en PC med adb:",
          Kp.vt(20.sp, Kp.Body),
        )
        if (googleOn) {
          Txt("Bruk Kiaplay:", Kp.vt(20.sp, Kp.Mustard))
          Txt("adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx", Kp.vt(18.sp))
          Txt("adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith", Kp.vt(18.sp))
        } else {
          Txt("Tilbake til Google TV:", Kp.vt(20.sp, Kp.Mustard))
          Txt("adb shell pm enable com.google.android.apps.tv.launcherx", Kp.vt(18.sp))
          Txt("adb shell pm enable com.google.android.tungsten.setupwraith", Kp.vt(18.sp))
        }
      }
    }
  }
}
