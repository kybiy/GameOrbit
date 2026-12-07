/* Runs in <head> before the page paints: applies the saved theme and,
   if the visitor chose another language, opens the same page in that language.
   Only two preferences are stored, in this browser's localStorage:
   "gameorbit-theme" (dark|light) and "gameorbit-lang" (pt|en). Nothing is sent anywhere. */
(function () {
  var root = document.documentElement;
  root.className += ' js';

  var theme = null;
  try { theme = localStorage.getItem('gameorbit-theme'); } catch (e) { /* storage blocked */ }
  root.setAttribute('data-theme', theme === 'light' ? 'light' : 'dark');

  var pageLang = root.lang.indexOf('pt') === 0 ? 'pt' : 'en';
  var wanted = null;
  try { wanted = localStorage.getItem('gameorbit-lang'); } catch (e) { /* storage blocked */ }

  // First visit with no saved choice: follow the browser language once.
  if (!wanted) {
    var langs = navigator.languages || [navigator.language || ''];
    var prefersPt = false;
    for (var i = 0; i < langs.length; i++) {
      if (String(langs[i]).toLowerCase().indexOf('pt') === 0) { prefersPt = true; break; }
    }
    wanted = prefersPt ? 'pt' : 'en';
    // Store the automatic guess only in this tab, so an explicit choice always wins later.
    try { if (sessionStorage.getItem('gameorbit-lang-auto')) return; sessionStorage.setItem('gameorbit-lang-auto', '1'); } catch (e) { return; }
  }

  if (wanted !== pageLang) {
    var alt = document.querySelector('link[rel="alternate"][hreflang="' + (wanted === 'pt' ? 'pt-BR' : 'en-US') + '"]');
    if (alt && alt.getAttribute('data-local')) {
      location.replace(alt.getAttribute('data-local') + location.hash);
    }
  }
})();
