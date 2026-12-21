package no.kianosh.kiaplay.remote

import android.content.Context
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** What a photo of the TV's Wireless debugging screen told us. */
data class ScreenInfo(val ip: String?, val port: Int?, val code: String?)

private val ipPort = Regex("""(\d{1,3}(?:\s*[.,]\s*\d{1,3}){3})\s*[:;]\s*(\d{2,5})""")
private val sixDigits = Regex("""(?<!\d)\d{6}(?!\d)""")

/** Reads IP, port and pairing code from a photo, on the phone (no network needed). */
suspend fun readTvScreen(context: Context, photo: Uri): ScreenInfo {
  val image = InputImage.fromFilePath(context, photo)
  val text = suspendCancellableCoroutine { cont ->
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(image)
      .addOnSuccessListener { cont.resume(it.text) }
      .addOnFailureListener { cont.resume("") }
  }
  // OCR sometimes reads O as 0-like letters; keep it simple and only fix the common ones.
  val clean = text.replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1')
  val match = ipPort.find(clean)
  val ip = match?.groupValues?.get(1)?.replace(Regex("""\s"""), "")?.replace(',', '.')
  val port = match?.groupValues?.get(2)?.toIntOrNull()
  val rest = if (match != null) clean.removeRange(match.range) else clean
  val code = sixDigits.find(rest)?.value
  return ScreenInfo(ip, port, code)
}

/**
 * Finds the TV's connect port by asking the network (mDNS) for Wireless debugging services,
 * so the user doesn't have to read it off the screen. Returns null if nothing answers in time.
 */
suspend fun findConnectPort(context: Context, ip: String, timeoutMs: Long = 8000): Int? {
  val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
  val lock = wifi.createMulticastLock("kiaplay-adb").apply { setReferenceCounted(false); acquire() }
  val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
  try {
    return withTimeoutOrNull(timeoutMs) {
      suspendCancellableCoroutine { cont ->
        val done = AtomicBoolean(false)
        val queue = ConcurrentLinkedQueue<NsdServiceInfo>()
        val resolving = AtomicBoolean(false)
        lateinit var discovery: NsdManager.DiscoveryListener

        fun finish(port: Int?) {
          if (done.compareAndSet(false, true)) {
            runCatching { nsd.stopServiceDiscovery(discovery) }
            cont.resume(port)
          }
        }

        fun resolveNext() {
          if (done.get() || !resolving.compareAndSet(false, true)) return
          val next = queue.poll()
          if (next == null) {
            resolving.set(false)
            return
          }
          @Suppress("DEPRECATION")
          nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
              resolving.set(false)
              resolveNext()
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
              resolving.set(false)
              @Suppress("DEPRECATION")
              val host = info.host?.hostAddress
              if (host == ip) finish(info.port) else resolveNext()
            }
          })
        }

        discovery = object : NsdManager.DiscoveryListener {
          override fun onDiscoveryStarted(serviceType: String) {}
          override fun onDiscoveryStopped(serviceType: String) {}
          override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { finish(null) }
          override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
          override fun onServiceLost(info: NsdServiceInfo) {}
          override fun onServiceFound(info: NsdServiceInfo) {
            queue.add(info)
            resolveNext()
          }
        }
        nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, discovery)
        cont.invokeOnCancellation { if (done.compareAndSet(false, true)) runCatching { nsd.stopServiceDiscovery(discovery) } }
      }
    }
  } finally {
    runCatching { lock.release() }
  }
}
