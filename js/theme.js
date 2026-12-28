/* Projet Plume — applique le choix clair ou sombre, et l'habillage « application », avant
 * l'affichage de la page (GPL-3.0-or-later) */
(function () {
  "use strict";
  try {
    var t = localStorage.getItem("plume.theme");
    if (t === "dark" || t === "light") document.documentElement.setAttribute("data-theme", t);
  } catch (e) { /* stockage indisponible : thème de l'appareil */ }
  // Application Android, ou site installé sur l'écran d'accueil : pas de présentation ni de pied de page.
  if (window.PlumeAndroid || (window.matchMedia && window.matchMedia("(display-mode: standalone)").matches)) {
    document.documentElement.classList.add("appli");
  }
})();
