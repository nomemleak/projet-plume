# Plume pour Android

Variante Android de La Plume de Diderot : une application native minimale (Kotlin, une seule
`WebView`, **aucune dépendance** hors Kotlin) qui embarque le site construit dans l'APK.

- **Entièrement hors ligne**, **aucune permission** (même pas Internet).
- La progression reste dans l'application (localStorage de la WebView), comme sur le site. Une
  mise à jour la garde.
- Si on désinstalle l'application, Android propose de garder ses données (Android 10 et plus) :
  cochée, cette case permet de reprendre directement après une réinstallation.
- Sinon, une copie automatique reste dans `Documents/Plume/progression-plume.json` (Android 10 et
  plus, toujours sans permission). Android interdit à une application réinstallée de relire seule
  cette copie : il faut toucher « Importer » et la choisir.
- Export / import de la progression : sélecteurs de fichiers du système (pont `PlumeAndroid`
  utilisé par `js/app.js`).
- Dictée et bouton « Écouter » : la WebView n'a pas de synthèse vocale, le même pont utilise donc
  celle du téléphone. S'il n'a pas de voix française, l'application indique que la dictée n'est
  pas disponible.
- Les liens externes s'ouvrent dans le navigateur ; les liens vers plumedediderot.fr restent
  dans la version embarquée.
- Thème clair/sombre selon le réglage du téléphone (Android 10 et plus). Android 8 minimum.

## Construire

Il faut le SDK Android et un **JDK 17 ou 21** (le JDK 25 fourni avec les dernières versions
d'Android Studio n'est pas encore pris en charge par Kotlin 2.1).

```bash
# à la racine du projet : construire le site
python -I outils/construire.py

# puis l'APK
cd android
./gradlew assembleDebug          # Windows : gradlew.bat assembleDebug
```

L'APK est dans `android/app/build/outputs/apk/debug/app-debug.apk`. La tâche `copierSite`
copie `publication/` dans les assets à chaque compilation (sans `sw.js`, `_redirects`,
`sitemap.xml` ni `robots.txt`) : il suffit de relancer `construire.py` puis Gradle après
toute modification du contenu.

On peut aussi ouvrir le dossier `android/` dans Android Studio.

## Construire sur GitHub

Le workflow `.github/workflows/android.yml` construit l'APK sans rien installer :

- **À chaque push** : un APK d'essai, publié dans les *Releases* sous un lien fixe :
  `…/releases/download/essai/plume-essai.apk` pour la branche principale, et
  `…/releases/download/essai-<branche>/plume-essai.apk` pour une branche `android-…`. Pour une
  *pull request*, il est seulement en bas de la page de l'exécution (onglet *Actions*). Il s'appelle « Plume essai », s'installe à côté de la version publiée et se
  met à jour par-dessus le précédent. Sa clé (`app/essai.keystore`) est publique : n'installer que
  les APK d'essai qui viennent de ce dépôt.
- **Quand on pousse une étiquette `android-…`** : un APK signé, joint à une *release* GitHub.
  Augmenter d'abord `versionCode` et `versionName` dans `app/build.gradle.kts`, puis
  `git tag android-0.1.0 && git push origin android-0.1.0`.

### Clé de signature (une seule fois)

```bash
keytool -genkeypair -keystore plume.jks -alias plume -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 plume.jks      # macOS : base64 -i plume.jks
```

Dans *Settings → Secrets and variables → Actions* du dépôt, créer `PLUME_CLE_BASE64` (le résultat
de `base64`), `PLUME_CLE_MOT_DE_PASSE` et `PLUME_CLE_ALIAS` (`plume`).

**Garder une copie de `plume.jks` et du mot de passe en lieu sûr** : sans cette clé, plus aucune
mise à jour ne pourra s'installer par-dessus l'application.

## Fonctionnement

`MainActivity.kt` sert les fichiers des assets sous l'adresse fictive
`https://app.plumedediderot.local/`, avec la même logique que `outils/servir.py` :
`/regles/a-a` → `regles/a-a.html`, adresse inconnue → `index.html`.

## Reste à faire

- Créer la clé de signature et publier la première version (voir plus haut).
- Fiche F-Droid (métadonnées, captures) et/ou publication sur d'autres magasins.
- Écran de démarrage, raccourcis d'application, partage d'une règle.
