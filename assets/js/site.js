/* GameOrbit website behaviour — vanilla JavaScript, no dependencies.
   Sections: preferences (theme/language), mobile menu, screenshot viewer,
   GitHub release loader, reveal-on-scroll. */
(function () {
  'use strict';

  var root = document.documentElement;
  var LANG = root.lang.indexOf('pt') === 0 ? 'pt' : 'en';
  var REPO = 'kybiy/GameOrbit';
  var RELEASES_PAGE = 'https://github.com/' + REPO + '/releases';

  var T = {
    pt: {
      themeToLight: 'Mudar para o tema claro', themeToDark: 'Mudar para o tema escuro',
      menuOpen: 'Abrir menu', menuClose: 'Fechar menu',
      prerelease: 'Pré-lançamento (Beta)', stable: 'Estável',
      published: 'Publicada em ', loading: 'Consultando o GitHub Releases…',
      live: 'Informações obtidas agora da API pública do GitHub.',
      cached: 'Informações da API pública do GitHub (consultada há poucos minutos).',
      failed: 'Não foi possível consultar o GitHub agora (sem conexão ou limite da API). Os links abaixo apontam para a versão oficial conhecida; a lista completa está sempre no ',
      releasesPage: 'GitHub Releases', notFound: 'Arquivo não encontrado nesta release — veja a página da release.',
      shotOf: ' de ', locale: 'pt-BR'
    },
    en: {
      themeToLight: 'Switch to light theme', themeToDark: 'Switch to dark theme',
      menuOpen: 'Open menu', menuClose: 'Close menu',
      prerelease: 'Pre-release (Beta)', stable: 'Stable',
      published: 'Published on ', loading: 'Checking GitHub Releases…',
      live: 'Information fetched just now from the public GitHub API.',
      cached: 'Information from the public GitHub API (fetched a few minutes ago).',
      failed: 'GitHub could not be reached right now (offline or API rate limit). The links below point to the last known official release; the full list is always on ',
      releasesPage: 'GitHub Releases', notFound: 'File not found in this release — see the release page.',
      shotOf: ' of ', locale: 'en-US'
    }
  }[LANG];

  function store(key, value) { try { localStorage.setItem(key, value); } catch (e) { /* ignore */ } }

  /* ---------- Theme ---------- */
  var themeBtn = document.getElementById('theme-toggle');
  function syncThemeLabel() {
    if (!themeBtn) return;
    var light = root.getAttribute('data-theme') === 'light';
    themeBtn.setAttribute('aria-label', light ? T.themeToDark : T.themeToLight);
    themeBtn.setAttribute('title', light ? T.themeToDark : T.themeToLight);
  }
  if (themeBtn) {
    themeBtn.addEventListener('click', function () {
      var next = root.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
      root.setAttribute('data-theme', next);
      store('gameorbit-theme', next);
      syncThemeLabel();
    });
    syncThemeLabel();
  }

  /* ---------- Language: remember an explicit choice ---------- */
  Array.prototype.forEach.call(document.querySelectorAll('[data-set-lang]'), function (a) {
    a.addEventListener('click', function () { store('gameorbit-lang', a.getAttribute('data-set-lang')); });
  });

  /* ---------- Mobile menu ---------- */
  var menuBtn = document.getElementById('menu-toggle');
  var menu = document.getElementById('nav-menu');
  function setMenu(open) {
    menu.classList.toggle('open', open);
    menuBtn.setAttribute('aria-expanded', String(open));
    menuBtn.setAttribute('aria-label', open ? T.menuClose : T.menuOpen);
  }
  if (menuBtn && menu) {
    setMenu(false);
    menuBtn.addEventListener('click', function () { setMenu(!menu.classList.contains('open')); });
    menu.addEventListener('click', function (e) { if (e.target.closest('a')) setMenu(false); });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape' && menu.classList.contains('open')) { setMenu(false); menuBtn.focus(); }
    });
  }

  /* ---------- Screenshot viewer (native <dialog>) ---------- */
  var dialog = document.getElementById('lightbox');
  var shots = Array.prototype.slice.call(document.querySelectorAll('.shot-btn'));
  var current = 0;
  function showShot(i) {
    current = (i + shots.length) % shots.length;
    var btn = shots[current];
    var img = dialog.querySelector('img');
    img.src = btn.getAttribute('data-full');
    img.alt = btn.querySelector('img').alt;
    dialog.querySelector('[data-caption]').textContent =
      btn.querySelector('strong').textContent + ' (' + (current + 1) + T.shotOf + shots.length + ')';
  }
  if (dialog && shots.length && typeof dialog.showModal === 'function') {
    shots.forEach(function (btn, i) {
      btn.addEventListener('click', function () { showShot(i); dialog.showModal(); });
    });
    dialog.querySelector('[data-prev]').addEventListener('click', function () { showShot(current - 1); });
    dialog.querySelector('[data-next]').addEventListener('click', function () { showShot(current + 1); });
    dialog.querySelector('[data-close]').addEventListener('click', function () { dialog.close(); });
    dialog.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowLeft') showShot(current - 1);
      if (e.key === 'ArrowRight') showShot(current + 1);
    });
    dialog.addEventListener('click', function (e) { if (e.target === dialog) dialog.close(); });
    dialog.addEventListener('close', function () { shots[current].focus(); });
  } else {
    // Very old browsers: the buttons simply open the image file.
    shots.forEach(function (btn) {
      btn.addEventListener('click', function () { location.href = btn.getAttribute('data-full'); });
    });
  }

  /* ---------- GitHub Releases ---------- */
  // Semantic version precedence (semver.org §11), tags like "v0.1.0-beta.3".
  function parseVersion(tag) {
    var m = /^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?/.exec(String(tag || ''));
    if (!m) return null;
    return { core: [+m[1], +m[2], +m[3]], pre: m[4] ? m[4].split('.') : [] };
  }
  function compareVersions(a, b) {
    for (var i = 0; i < 3; i++) if (a.core[i] !== b.core[i]) return a.core[i] - b.core[i];
    if (!a.pre.length || !b.pre.length) return b.pre.length - a.pre.length; // release > pre-release
    for (var j = 0; j < Math.max(a.pre.length, b.pre.length); j++) {
      var x = a.pre[j], y = b.pre[j];
      if (x === undefined) return -1;
      if (y === undefined) return 1;
      var nx = /^\d+$/.test(x), ny = /^\d+$/.test(y);
      if (nx && ny && +x !== +y) return +x - +y;
      if (nx !== ny) return nx ? -1 : 1;
      if (!nx && x !== y) return x < y ? -1 : 1;
    }
    return 0;
  }
  function pickLatest(list) {
    var best = null;
    list.forEach(function (r) {
      if (!r || r.draft) return;
      var v = parseVersion(r.tag_name);
      if (!v) return;
      if (!best || compareVersions(v, best.v) > 0) best = { r: r, v: v };
    });
    return best;
  }
  function formatSize(bytes) {
    if (!bytes) return '';
    var nf = new Intl.NumberFormat(T.locale, { maximumFractionDigits: 1 });
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return nf.format(bytes / 1024) + ' KB';
    return nf.format(bytes / (1024 * 1024)) + ' MB';
  }
  function formatDate(iso) {
    var d = new Date(iso);
    if (isNaN(d)) return '';
    return new Intl.DateTimeFormat(T.locale, { day: 'numeric', month: 'long', year: 'numeric' }).format(d);
  }
  function setText(sel, text) {
    Array.prototype.forEach.call(document.querySelectorAll(sel), function (el) { el.textContent = text; });
  }
  function setStatus(state, message, withLink) {
    var el = document.getElementById('release-status');
    if (!el) return;
    el.setAttribute('data-state', state);
    el.textContent = message;
    if (withLink) {
      var a = document.createElement('a');
      a.href = RELEASES_PAGE; a.textContent = T.releasesPage; a.rel = 'noopener';
      el.appendChild(a); el.appendChild(document.createTextNode('.'));
    }
  }

  function render(best, source) {
    var r = best.r;
    var isPre = r.prerelease || best.v.pre.length > 0;
    setText('[data-release-version]', r.tag_name);
    var status = document.querySelectorAll('[data-release-status]');
    Array.prototype.forEach.call(status, function (el) {
      el.textContent = isPre ? T.prerelease : T.stable;
      el.className = 'badge ' + (isPre ? 'badge-warn' : 'badge-ok');
    });
    var date = formatDate(r.published_at);
    setText('[data-release-date]', date ? T.published + date : '');
    Array.prototype.forEach.call(document.querySelectorAll('[data-release-notes]'), function (a) {
      // Only ever link to github.com pages of this repository.
      if (/^https:\/\/github\.com\/kybiy\/GameOrbit\/releases\//.test(r.html_url)) a.href = r.html_url;
    });

    var patterns = {
      installer: /-win-x64\.exe$/i,
      portable: /-portable-win-x64\.zip$/i,
      sums: /^SHA256SUMS\.txt$/i
    };
    Object.keys(patterns).forEach(function (kind) {
      var asset = (r.assets || []).filter(function (a) { return patterns[kind].test(a.name); })[0];
      Array.prototype.forEach.call(document.querySelectorAll('[data-asset="' + kind + '"]'), function (link) {
        var meta = link.querySelector('[data-asset-meta]');
        var url = asset && asset.browser_download_url;
        // Download buttons must point to official GitHub release assets only.
        if (url && url.indexOf('https://github.com/' + REPO + '/releases/download/') === 0) {
          link.href = url;
          if (meta) meta.textContent = asset.name + (asset.size ? ' · ' + formatSize(asset.size) : '');
        } else {
          link.href = r.html_url || RELEASES_PAGE;
          if (meta) meta.textContent = T.notFound;
        }
      });
    });
    setStatus('ok', source === 'cache' ? T.cached : T.live);
  }

  var CACHE_KEY = 'gameorbit-release-cache';
  var CACHE_MS = 10 * 60 * 1000;

  function loadRelease() {
    if (!document.querySelector('[data-release-version]')) return Promise.resolve();
    try {
      var cached = JSON.parse(sessionStorage.getItem(CACHE_KEY) || 'null');
      if (cached && Date.now() - cached.t < CACHE_MS && cached.list) {
        var c = pickLatest(cached.list);
        if (c) { render(c, 'cache'); return Promise.resolve(); }
      }
    } catch (e) { /* ignore broken cache */ }

    setStatus('loading', T.loading);
    var ctrl = 'AbortController' in window ? new AbortController() : null;
    var timer = setTimeout(function () { if (ctrl) ctrl.abort(); }, 8000);

    // Public, unauthenticated request: no token, cookie or personal data is sent.
    return fetch('https://api.github.com/repos/' + REPO + '/releases?per_page=30', {
      headers: { Accept: 'application/vnd.github+json' },
      credentials: 'omit',
      referrerPolicy: 'no-referrer',
      signal: ctrl ? ctrl.signal : undefined
    }).then(function (res) {
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }).then(function (list) {
      if (!Array.isArray(list)) throw new Error('Unexpected response');
      // Keep only the fields the page uses.
      var slim = list.filter(function (r) { return !r.draft; }).map(function (r) {
        return {
          tag_name: r.tag_name, prerelease: r.prerelease, draft: false, published_at: r.published_at, html_url: r.html_url,
          assets: (r.assets || []).map(function (a) { return { name: a.name, size: a.size, browser_download_url: a.browser_download_url }; })
        };
      });
      var best = pickLatest(slim);
      if (!best) throw new Error('No published release');
      try { sessionStorage.setItem(CACHE_KEY, JSON.stringify({ t: Date.now(), list: slim })); } catch (e) { /* ignore */ }
      render(best, 'live');
    }).catch(function () {
      // Static links already in the HTML stay in place as the fallback.
      setStatus('error', T.failed, true);
    }).then(function () { clearTimeout(timer); });
  }

  window.GameOrbitSite = { loadRelease: loadRelease, compareVersions: compareVersions, parseVersion: parseVersion };
  loadRelease();

  /* ---------- Reveal on scroll ---------- */
  var reduce = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  var items = document.querySelectorAll('.reveal');
  if (!reduce && 'IntersectionObserver' in window) {
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (en) { if (en.isIntersecting) { en.target.classList.add('in'); io.unobserve(en.target); } });
    }, { rootMargin: '0px 0px -8% 0px' });
    Array.prototype.forEach.call(items, function (el) { io.observe(el); });
  } else {
    Array.prototype.forEach.call(items, function (el) { el.classList.add('in'); });
  }

  setText('[data-year]', String(new Date().getFullYear()));
})();
