package no.kianosh.kiaplay.remote

import android.content.Context
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * ADB over Wi-Fi to the TV. The key and certificate are created once and kept in the app's
 * private files, so the TV only needs to be paired the first time.
 */
class AdbManager private constructor(context: Context) : AbsAdbConnectionManager() {
  private val key: PrivateKey
  private val cert: Certificate

  init {
    // The TV runs Android 11 or newer, which uses TLS for Wireless debugging.
    setApi(34)
    setTimeout(10, TimeUnit.SECONDS)
    val keyFile = File(context.filesDir, "adb.key")
    val certFile = File(context.filesDir, "adb.crt")
    if (keyFile.exists() && certFile.exists()) {
      key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
      cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certFile.readBytes()))
    } else {
      val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
      val name = X500Name("CN=Kiaplay ADB")
      val now = System.currentTimeMillis()
      val builder = JcaX509v3CertificateBuilder(
        name,
        BigInteger.valueOf(now),
        Date(now - 86_400_000L),
        Date(now + 3650L * 86_400_000L),
        name,
        pair.public,
      )
      val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
      key = pair.private
      cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
      keyFile.writeBytes(key.encoded)
      certFile.writeBytes(cert.encoded)
    }
  }

  override fun getPrivateKey(): PrivateKey = key
  override fun getCertificate(): Certificate = cert
  override fun getDeviceName(): String = "Kiaplay ADB"

  companion object {
    @Volatile private var instance: AdbManager? = null
    fun get(context: Context): AdbManager =
      instance ?: synchronized(this) { instance ?: AdbManager(context.applicationContext).also { instance = it } }
  }
}

/** Runs a shell command on the TV and returns everything it printed. */
suspend fun AdbManager.shell(command: String): String = blocking(30_000, "kjøre kommandoen") {
  openStream("shell:$command").use { stream ->
    stream.openInputStream().bufferedReader().use { it.readText() }.trimEnd()
  }
}

/** Streams an APK to the TV's package manager, like `adb install -r`. */
suspend fun AdbManager.installApk(size: Long, open: () -> InputStream, onProgress: (Float) -> Unit): String =
  withContext(Dispatchers.IO) {
    openStream("exec:cmd package install -r -S $size").use { stream ->
      val out = stream.openOutputStream()
      open().use { input ->
        val buf = ByteArray(64 * 1024)
        var sent = 0L
        while (true) {
          val n = input.read(buf)
          if (n < 0) break
          out.write(buf, 0, n)
          sent += n
          if (size > 0) onProgress(sent.toFloat() / size)
        }
      }
      out.flush()
      stream.openInputStream().bufferedReader().use { it.readText() }.trim()
    }
  }
