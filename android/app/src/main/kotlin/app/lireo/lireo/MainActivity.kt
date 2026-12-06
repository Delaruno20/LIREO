package app.lireo.lireo

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.concurrent.Executors

// FlutterFragmentActivity est requis par local_auth (authentification biométrique).
class MainActivity : FlutterFragmentActivity() {
  private var channel: MethodChannel? = null
  private val io = Executors.newSingleThreadExecutor()
  private val main = Handler(Looper.getMainLooper())

  /** Fichiers reçus avant que Dart ne soit prêt (démarrage à froid). */
  private var pending: List<String>? = null
  private var dartReady = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Une recréation (rotation…) ou une relance depuis les récents ne doit pas réimporter.
    val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
    if (savedInstanceState == null && !fromHistory) handleIntent(intent)
  }

  override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
    super.configureFlutterEngine(flutterEngine)
    channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "lireo/open_with").apply {
      setMethodCallHandler { call, result ->
        when (call.method) {
          // Appelé par Dart une fois l'écran principal monté.
          "ready" -> {
            dartReady = true
            result.success(pending)
            pending = null
          }
          else -> result.notImplemented()
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIntent(intent)
  }

  override fun onDestroy() {
    io.shutdown()
    super.onDestroy()
  }

  private fun handleIntent(intent: Intent) {
    val uris = urisOf(intent)
    if (uris.isEmpty()) return
    // La copie d'un gros PDF ne doit pas bloquer le thread UI.
    io.execute {
      val paths = uris.mapNotNull { copyToCache(it) }
      if (paths.isEmpty()) return@execute
      main.post { deliver(paths) }
    }
  }

  private fun deliver(paths: List<String>) {
    if (dartReady) channel?.invokeMethod("files", paths)
    else pending = (pending ?: emptyList()) + paths
  }

  @Suppress("DEPRECATION")
  private fun urisOf(intent: Intent): List<Uri> = when (intent.action) {
    Intent.ACTION_VIEW -> listOfNotNull(intent.data)
    Intent.ACTION_SEND -> listOfNotNull(
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM),
    )
    Intent.ACTION_SEND_MULTIPLE ->
      (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
      else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
    else -> emptyList()
  }

  /**
   * Copie le contenu partagé dans le cache : l'autorisation sur une URI
   * `content://` ne survit pas à l'intent, et Dart ne sait lire que des chemins.
   * Le nom d'origine est conservé, car l'import détecte le format par l'extension.
   */
  private fun copyToCache(uri: Uri): String? = try {
    val dir = File(cacheDir, "open_with/${System.nanoTime()}").apply { mkdirs() }
    val out = File(dir, displayName(uri))
    contentResolver.openInputStream(uri)?.use { input ->
      out.outputStream().use { input.copyTo(it) }
    } ?: return null
    out.absolutePath
  } catch (e: Exception) {
    android.util.Log.w("Lireo", "Lecture impossible : $uri", e)
    null
  }

  private fun displayName(uri: Uri): String {
    var name: String? = null
    if (uri.scheme == "content") {
      contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
      }
    }
    if (name.isNullOrBlank()) name = uri.lastPathSegment?.substringAfterLast('/')
    var safe = (name ?: "document").replace(Regex("[/\\\\:*?\"<>|]"), "_")
    // Sans extension, on la déduit du type MIME annoncé.
    if (!safe.contains('.')) {
      val ext = contentResolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
      if (ext != null) safe += ".$ext"
    }
    return safe
  }
}
