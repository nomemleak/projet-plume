package fr.plumedediderot

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.graphics.Insets
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale
import org.json.JSONArray

/**
 * La Plume de Diderot pour Android : une WebView qui affiche le site embarqué
 * dans les assets (dossier « site », copié depuis publication/ à la compilation).
 *
 * Les pages sont servies sous une adresse https fictive, interceptée localement,
 * pour que les adresses absolues du site (/regles/a-a…) et le localStorage
 * fonctionnent comme sur le web. Rien ne sort de l'appareil.
 */
class MainActivity : Activity() {

  private lateinit var web: WebView
  private var choixFichier: ValueCallback<Array<Uri>>? = null
  private var contenuAEnregistrer: String? = null

  private var voix: TextToSpeech? = null
  /** null tant que la synthèse vocale démarre, puis vrai si elle sait lire le français. */
  @Volatile private var voixFrancaise: Boolean? = null
  private var lectureEnAttente: (() -> Unit)? = null

  @SuppressLint("SetJavaScriptEnabled")
  override fun onCreate(etat: Bundle?) {
    super.onCreate(etat)
    web = WebView(this)
    // Une WebView ignore ses propres marges intérieures : c'est son conteneur qui les porte.
    val cadre = FrameLayout(this)
    cadre.addView(web)
    setContentView(cadre)

    // Android 15 affiche l'application sous les barres système et le clavier : on décale la page.
    // Les marges déjà appliquées sont remises à zéro, sinon la WebView les ajouterait une 2e fois.
    cadre.setOnApplyWindowInsetsListener { vue, encarts ->
      if (Build.VERSION.SDK_INT >= 30) {
        val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
          WindowInsets.Type.ime()
        val marges = encarts.getInsets(types)
        vue.setPadding(marges.left, marges.top, marges.right, marges.bottom)
        WindowInsets.Builder(encarts).setInsets(types, Insets.NONE).build()
      } else {
        @Suppress("DEPRECATION")
        vue.setPadding(encarts.systemWindowInsetLeft, encarts.systemWindowInsetTop,
          encarts.systemWindowInsetRight, encarts.systemWindowInsetBottom)
        @Suppress("DEPRECATION")
        encarts.consumeSystemWindowInsets()
      }
    }

    web.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      allowFileAccess = false
      allowContentAccess = false
      setSupportMultipleWindows(false)
    }
    web.addJavascriptInterface(Pont(), "PlumeAndroid")
    web.webViewClient = Client()
    web.webChromeClient = Chrome()
    voix = TextToSpeech(this) { statut -> runOnUiThread { preparerVoix(statut) } }

    if (Build.VERSION.SDK_INT >= 33) {
      onBackInvokedDispatcher.registerOnBackInvokedCallback(
        OnBackInvokedDispatcher.PRIORITY_DEFAULT
      ) { retour() }
    }

    if (etat == null || web.restoreState(etat) == null) web.loadUrl("$ORIGINE/")
  }

  override fun onSaveInstanceState(etat: Bundle) {
    super.onSaveInstanceState(etat)
    web.saveState(etat)
  }

  @Deprecated("Remplacé par OnBackInvokedCallback à partir d'Android 13")
  override fun onBackPressed() = retour()

  private fun retour() {
    if (web.canGoBack()) web.goBack() else finish()
  }

  override fun onStop() {
    super.onStop()
    taire()
  }

  override fun onDestroy() {
    voix?.shutdown()
    voix = null
    super.onDestroy()
  }

  /* ---------- Lecture à voix haute : dictée et leçons ---------- */

  private fun preparerVoix(statut: Int) {
    val moteur = voix
    val francais = statut == TextToSpeech.SUCCESS && moteur != null &&
      moteur.setLanguage(Locale.FRANCE) >= TextToSpeech.LANG_AVAILABLE
    if (francais) choisirVoixLocale(moteur!!)
    voixFrancaise = francais
    if (francais) lectureEnAttente?.invoke()
    lectureEnAttente = null
  }

  /** Certaines voix passent par Internet : on préfère une voix installée sur le téléphone. */
  private fun choisirVoixLocale(moteur: TextToSpeech) {
    try {
      if (moteur.voice?.isNetworkConnectionRequired != true) return
      moteur.voices
        ?.filter {
          it.locale.isO3Language == "fra" && !it.isNetworkConnectionRequired &&
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }
        ?.maxByOrNull { if (it.locale.isO3Country == "FRA") 1 else 0 }
        ?.let { moteur.voice = it }
    } catch (e: RuntimeException) {
      // Quelques moteurs ne savent pas donner la liste de leurs voix : on garde celle par défaut.
    }
  }

  private fun lire(morceaux: List<String>, vitesse: Float) {
    if (voixFrancaise == null) {
      lectureEnAttente = { lire(morceaux, vitesse) }
      return
    }
    val moteur = voix ?: return
    moteur.setSpeechRate(vitesse)
    moteur.stop()
    morceaux.forEachIndexed { i, texte ->
      if (i > 0) moteur.playSilentUtterance(PAUSE_MS, TextToSpeech.QUEUE_ADD, "pause-$i")
      moteur.speak(texte, TextToSpeech.QUEUE_ADD, null, "morceau-$i")
    }
  }

  private fun taire() {
    lectureEnAttente = null
    voix?.stop()
  }

  /* ---------- Pont appelé par js/app.js ---------- */

  /** Ce que la WebView ne sait pas faire : écrire un fichier, lire à voix haute. */
  inner class Pont {
    @JavascriptInterface
    fun copiePossible(): Boolean = Build.VERSION.SDK_INT >= 29

    // Appelé hors du fil principal : l'écriture ne bloque pas l'affichage.
    @JavascriptInterface
    fun copier(contenu: String) = copierProgression(contenu)

    /** Faux seulement si l'on sait que le téléphone n'a pas de voix française. */
    @JavascriptInterface
    fun voixDisponible(): Boolean = voixFrancaise != false

    @JavascriptInterface
    fun lire(morceaux: String, vitesse: Float) {
      val textes = JSONArray(morceaux).let { liste -> List(liste.length()) { liste.getString(it) } }
      runOnUiThread { this@MainActivity.lire(textes, vitesse) }
    }

    @JavascriptInterface
    fun taire() {
      runOnUiThread { this@MainActivity.taire() }
    }

    @JavascriptInterface
    fun enregistrer(nom: String, contenu: String) {
      runOnUiThread {
        contenuAEnregistrer = contenu
        val intention = Intent(Intent.ACTION_CREATE_DOCUMENT)
          .addCategory(Intent.CATEGORY_OPENABLE)
          .setType("application/json")
          .putExtra(Intent.EXTRA_TITLE, nom)
        try {
          startActivityForResult(intention, CODE_ENREGISTRER)
        } catch (e: ActivityNotFoundException) {
          Toast.makeText(this@MainActivity, R.string.echec_enregistrement, Toast.LENGTH_LONG).show()
        }
      }
    }
  }

  /* ---------- Copie automatique de la progression ---------- */

  /**
   * Copie la progression dans Documents/Plume, que la désinstallation n'efface pas. À partir
   * d'Android 10, une application n'a besoin d'aucune permission pour ses propres fichiers.
   * Après une réinstallation, l'ancienne copie ne lui appartient plus : Android en crée une
   * autre à côté, sans l'écraser.
   */
  @Synchronized
  private fun copierProgression(contenu: String) {
    if (Build.VERSION.SDK_INT < 29) return
    val memoire = getPreferences(MODE_PRIVATE)
    val connue = memoire.getString(CLE_COPIE, null)
    if (connue != null && ecrire(Uri.parse(connue), contenu)) return
    val fichier = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, "progression-plume.json")
      put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
      put(MediaStore.MediaColumns.RELATIVE_PATH, DOSSIER_COPIE)
    }
    val nouvelle = try {
      contentResolver.insert(MediaStore.Files.getContentUri("external"), fichier)
    } catch (e: RuntimeException) {
      null // stockage indisponible : la progression reste enregistrée dans l'application
    }
    if (nouvelle != null && ecrire(nouvelle, contenu)) {
      memoire.edit().putString(CLE_COPIE, nouvelle.toString()).apply()
    }
  }

  /** Faux si le fichier a été supprimé, ou s'il date d'une installation précédente. */
  private fun ecrire(uri: Uri, contenu: String): Boolean = try {
    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(contenu.toByteArray()) }
    true
  } catch (e: Exception) {
    false
  }

  /* ---------- Fichiers : export et import de la progression ---------- */

  @Deprecated("API Activity simple, sans dépendance AndroidX")
  override fun onActivityResult(code: Int, resultat: Int, donnees: Intent?) {
    super.onActivityResult(code, resultat, donnees)
    when (code) {
      CODE_FICHIER -> {
        choixFichier?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultat, donnees))
        choixFichier = null
      }
      CODE_ENREGISTRER -> {
        val contenu = contenuAEnregistrer
        contenuAEnregistrer = null
        val uri = donnees?.data
        if (resultat != RESULT_OK || uri == null || contenu == null) return
        val message = try {
          contentResolver.openOutputStream(uri, "wt")!!.use { it.write(contenu.toByteArray()) }
          R.string.enregistre
        } catch (e: Exception) {
          R.string.echec_enregistrement
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
      }
    }
  }

  private inner class Chrome : WebChromeClient() {
    override fun onShowFileChooser(
      vue: WebView,
      rappel: ValueCallback<Array<Uri>>,
      parametres: FileChooserParams,
    ): Boolean {
      choixFichier?.onReceiveValue(null)
      choixFichier = rappel
      // Les fichiers .json n'ont pas toujours le bon type MIME sur Android : on accepte tout.
      val intention = Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("*/*")
        // Ouvre directement le dossier de la copie automatique, s'il existe.
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
          "com.android.externalstorage.documents", "primary:$DOSSIER_COPIE"))
      return try {
        startActivityForResult(intention, CODE_FICHIER)
        true
      } catch (e: ActivityNotFoundException) {
        choixFichier = null
        false
      }
    }
  }

  /* ---------- Service des pages embarquées ---------- */

  private inner class Client : WebViewClient() {
    override fun shouldInterceptRequest(vue: WebView, requete: WebResourceRequest): WebResourceResponse? {
      val url = requete.url
      if (url.host != HOTE) return null
      return servir(url.path ?: "/")
    }

    override fun shouldOverrideUrlLoading(vue: WebView, requete: WebResourceRequest): Boolean {
      val url = requete.url
      return when (url.host) {
        HOTE -> false
        // Lien absolu vers le site public : on reste dans la version embarquée.
        SITE_PUBLIC, "www.$SITE_PUBLIC" -> {
          vue.loadUrl(ORIGINE + (url.encodedPath ?: "/") + (url.encodedFragment?.let { "#$it" } ?: ""))
          true
        }
        // Tout le reste (dépôt, licences, courriel…) s'ouvre dans l'application adaptée.
        else -> {
          try {
            startActivity(Intent(Intent.ACTION_VIEW, url))
          } catch (e: ActivityNotFoundException) {
            Toast.makeText(this@MainActivity, R.string.aucune_appli, Toast.LENGTH_SHORT).show()
          }
          true
        }
      }
    }
  }

  /** Même logique que outils/servir.py et Cloudflare Pages. */
  private fun servir(chemin: String): WebResourceResponse {
    val relatif = chemin.trim('/')
    val candidats = if (relatif.isEmpty()) listOf("index.html")
    else listOf(relatif, "$relatif.html", "index.html")
    for (candidat in candidats) {
      val flux = ouvrirAsset(candidat) ?: continue
      val type = typeMime(candidat)
      val encodage = if (type.startsWith("text/") || type.endsWith("json") ||
        type.endsWith("javascript") || type.endsWith("xml")) "utf-8" else null
      return WebResourceResponse(type, encodage, flux)
    }
    return WebResourceResponse("text/plain", "utf-8", 404, "Introuvable", emptyMap(), "".byteInputStream())
  }

  private fun ouvrirAsset(nom: String): InputStream? =
    if (nom.contains("..")) null
    else try {
      assets.open("site/$nom")
    } catch (e: FileNotFoundException) {
      null // fichier absent, ou dossier
    } catch (e: java.io.IOException) {
      null
    }

  private fun typeMime(nom: String): String = when (nom.substringAfterLast('.', "").lowercase()) {
    "html" -> "text/html"
    "css" -> "text/css"
    "js" -> "text/javascript"
    "json" -> "application/json"
    "webmanifest" -> "application/manifest+json"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "ico" -> "image/x-icon"
    "woff2" -> "font/woff2"
    "xml" -> "application/xml"
    else -> "text/plain" // COPYING, .md…
  }

  private companion object {
    const val HOTE = "app.plumedediderot.local"
    const val ORIGINE = "https://$HOTE"
    const val SITE_PUBLIC = "plumedediderot.fr"
    const val CODE_FICHIER = 1
    const val CODE_ENREGISTRER = 2
    const val PAUSE_MS = 250L
    const val DOSSIER_COPIE = "Documents/Plume"
    const val CLE_COPIE = "copie"
  }
}
