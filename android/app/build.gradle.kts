import javax.inject.Inject

plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
}

android {
  namespace = "fr.plumedediderot"
  compileSdk = 35

  defaultConfig {
    applicationId = "fr.plumedediderot"
    minSdk = 26
    targetSdk = 35
    versionCode = 1
    versionName = "0.1.0"
  }

  // Signature de la version publiée : la clé et ses mots de passe viennent de variables
  // d'environnement (voir android/README.md) et ne sont jamais dans le dépôt.
  val fichierCle = System.getenv("PLUME_CLE_FICHIER")
  signingConfigs {
    // Clé des APK automatiques, publique et toujours la même : un nouvel APK s'installe
    // par-dessus l'ancien et garde la progression. Elle ne signe jamais la version publiée.
    getByName("debug") {
      storeFile = file("essai.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
    if (!fichierCle.isNullOrEmpty()) create("publication") {
      storeFile = file(fichierCle)
      storePassword = System.getenv("PLUME_CLE_MOT_DE_PASSE")
      keyAlias = System.getenv("PLUME_CLE_ALIAS")
      keyPassword = System.getenv("PLUME_CLE_MOT_DE_PASSE")
    }
  }

  buildTypes {
    debug {
      // Identifiant à part : la version signée du projet pourra s'installer sans conflit de clé.
      applicationIdSuffix = ".essai"
      // Le numéro de construction de GitHub, visible dans les réglages du téléphone.
      versionNameSuffix = System.getenv("GITHUB_RUN_NUMBER")?.let { ".$it" } ?: "-local"
    }
    release {
      signingConfig = signingConfigs.findByName("publication")
      isMinifyEnabled = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  kotlinOptions { jvmTarget = "17" }
}

// Le site construit (../publication, produit par « python -I outils/construire.py »)
// est copié dans les assets de l'APK : l'application fonctionne entièrement hors ligne.
abstract class CopierSite : DefaultTask() {
  @get:InputDirectory abstract val source: DirectoryProperty
  @get:OutputDirectory abstract val sortie: DirectoryProperty
  @get:Inject abstract val fichiers: FileSystemOperations

  @TaskAction
  fun copier() {
    check(source.file("index.html").get().asFile.isFile) {
      "Site absent : lancer d'abord « python -I outils/construire.py » à la racine du projet."
    }
    fichiers.sync {
      from(source) {
        // Inutiles dans l'application (hébergement web, référencement, service worker).
        exclude("sw.js", "_redirects", "sitemap.xml", "robots.txt")
      }
      into(sortie.dir("site"))
    }
  }
}

val copierSite = tasks.register<CopierSite>("copierSite") {
  source.set(rootProject.layout.projectDirectory.dir("../publication"))
}

androidComponents {
  onVariants { variante ->
    variante.sources.assets?.addGeneratedSourceDirectory(copierSite, CopierSite::sortie)
  }
}
