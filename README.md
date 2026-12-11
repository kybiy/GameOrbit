# GameOrbit website

Official website for [GameOrbit](https://github.com/kybiy/GameOrbit): landing page, download center,
installation guide and legal pages, in Portuguese (default) and English.

- Planned public URL: <https://kybiy.github.io/GameOrbit/>
- Plain HTML, CSS and JavaScript. There is no build step, no framework and no dependencies.
- Independent from the Java application. Nothing here changes the app, its installer or its releases.

## Structure

```
index.html            Home page (pt-BR). Sections: #inicio #funcionalidades #capturas #plataformas #downloads #instalacao #sobre
privacidade.html      Privacy policy (pt-BR)
termos.html           Terms of use (pt-BR)
en/index.html         Home page (en-US). Sections: #home #features #screenshots #platforms #downloads #installation #about
en/privacy.html       Privacy policy (en-US)
en/terms.html         Terms of use (en-US)
404.html              GitHub Pages "not found" page (absolute /GameOrbit/ links)
riot.txt              Riot Developer Portal verification string (36 bytes, no newline, no BOM)
robots.txt            Crawler rules and sitemap link
sitemap.xml           All pages, with pt-BR/en-US alternates
favicon.ico           App icon (copied from packaging/gameorbit.ico)
.nojekyll             Tells GitHub Pages to serve the files as they are
assets/css/site.css   The only stylesheet. Colours come from the app's JavaFX theme
assets/js/boot.js     Runs in <head>: applies the saved theme and language before the page paints
assets/js/site.js     Theme/language buttons, mobile menu, screenshot viewer, GitHub release loader
assets/img/logo.svg   Original logo (packaging/gameorbit.svg)
assets/img/og-image.jpg       Social preview image (1200x630, full library screenshot)
assets/img/screens/*         Real app screenshots from real use: Library, Favorites, Recent, Statistics, Settings,
                              Storage (dark + light; game install paths painted over). *-thumb / *-1000 = gallery
                              sizes. splash.png comes from the UI tests
```

Not published: `_review-screenshots/` (review screenshots of the site itself), `_notes/` (private notes) and `.claude/`
(local preview config). All three are in `.gitignore`.

## How it works

- **Languages**: each language has its own HTML file, so the text works without JavaScript and search
  engines see both versions (`hreflang`). Every page links to its counterpart through
  `<link rel="alternate" ... data-local="...">`; `boot.js` uses that relative path to open the
  saved language. On a first visit with no saved choice, the browser language is used once.
- **Theme**: dark by default; the choice is kept in `localStorage` (`gameorbit-theme`).
- **Releases**: `site.js` calls `https://api.github.com/repos/kybiy/GameOrbit/releases` without a
  token, ignores drafts, picks the highest version by semantic-version rules (pre-releases included)
  and fills in the version, status, date, file sizes and download links. Only links that start with
  `https://github.com/kybiy/GameOrbit/releases/download/` are used. The result is cached in
  `sessionStorage` for 10 minutes to respect the API rate limit (60 requests/hour per IP).
  If the API fails, the links already written in the HTML (v0.1.0-beta.5) stay in place and a
  message points to the Releases page. **After a new release, update those fallback links** in
  `index.html` and `en/index.html` (search for `v0.1.0-beta.5`).
- **Screenshot viewer**: native `<dialog>`, keyboard arrows to navigate, Esc to close.
- **Motion**: a slow orbit animation and fade-in on scroll, both turned off by `prefers-reduced-motion`.

## Local preview

The site is tested under `/GameOrbit/`, like GitHub Pages, through a folder junction:

```powershell
# Run from the website folder
$site = (Get-Location).Path
$www = "$env:TEMP\gameorbit-www"
New-Item -ItemType Directory -Force $www | Out-Null
if (-not (Test-Path "$www\GameOrbit")) { cmd /c mklink /J "$www\GameOrbit" "$site" }
jwebserver -b 127.0.0.1 -p 8640 -d $www
```

Then open <http://localhost:8640/GameOrbit/>. `jwebserver` ships with the JDK (18+). Stop it with Ctrl+C.
Note: `jwebserver` shows its own 404 page; GitHub Pages will show `404.html`.

## Adding the future Promotions / Deals page

The page is not implemented. When GameOrbit Deals exists:

1. Copy `privacidade.html` to `promocoes.html` and `en/privacy.html` to `en/deals.html`, then
   replace the `<main>` content. Update the `<title>`, description, canonical URL and the
   `alternate` links (both pages must point to each other).
2. Enable the commented `Promoções` / `Deals` item in the navigation of every page
   (search for `Futuro:` / `Future:`).
3. Add both URLs to `sitemap.xml`.
4. If the page loads data, add a new file such as `assets/js/deals.js` and include it only on those
   pages. Read the data from a public source of the Deals service. Never put tokens in the
   browser, and show only real, current offers.
5. Add any new external request to the privacy pages (section 3).

## Deployment

The site is published from the **orphan `gh-pages` branch** of `kybiy/GameOrbit`. That branch
shares no history with `main`, so the Java code, other branches and release workflows are untouched.
First publication:

```powershell
git init -b gh-pages
git remote add origin https://github.com/kybiy/GameOrbit.git
git add .
git status          # check: no _review-screenshots/, _notes/ or .claude/
git commit -m "Add GameOrbit website"
git push -u origin gh-pages
```

GitHub Pages is set to **Settings → Pages → Build and deployment → Source: Deploy from a branch →
`gh-pages` / `(root)`**. To update the site later, commit to `gh-pages` and push. After a minute or two the site is available at
<https://kybiy.github.io/GameOrbit/>, and `riot.txt` at <https://kybiy.github.io/GameOrbit/riot.txt>.

Check after publishing:

```powershell
curl.exe -s https://kybiy.github.io/GameOrbit/riot.txt
```

The output must be exactly `fc2f64ed-92db-4cc4-91c7-4bd9639b13ad`.

### Riot verification and the project path

Riot's site-verification guide asks for `riot.txt` in the **root directory** of the website, and
the FAQ says verification proves you own the domain. `https://kybiy.github.io/GameOrbit/riot.txt`
is a sub-path, so it may not be accepted. Free option, if it is not: create the GitHub repository
`kybiy/kybiy.github.io` with only `riot.txt` (plus an optional `index.html` that links to
`/GameOrbit/`). That serves the file at `https://kybiy.github.io/riot.txt`, the root of your
GitHub Pages domain, and you would register `https://kybiy.github.io` in the Riot portal.
A custom domain is the other option, but it is paid.
