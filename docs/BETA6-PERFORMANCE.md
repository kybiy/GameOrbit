# Beta 6 performance (measured)

Beta 5 (official, `v0.1.0-beta.5` portable build) against the Beta 6 development build, on one computer, with
isolated data. **Nothing here is a claimed improvement**; differences are reported as measured and small ones are
within run-to-run noise.

## Method

* Harness: `docs/performance/beta6-measure.ps1` (+ `PerfProbe.java`, `beta6-summarize.ps1`). Each run launches a copy of
  the packaged app-image with a measurement-only preloader, an isolated `GAMEORBIT_DATA_DIR` and a redirected
  `LOCALAPPDATA`; nothing touches the installed GameOrbit, its data, the startup registry entry or real games.
* **3 runs per configuration, Beta 5 and Beta 6 alternating**, medians reported (45 runs, all completed, 0 failures).
* Library: 200 synthetic games with covers (`large`: 2000 games; Beta 6 adds 40 manual collections of 50–300 games and
  the 13 smart presets). Wallpapers: generated 1080p/4K JPEG and a 1080p, 48-frame, 20 ms GIF.
* Phases per run: window shown → 10 s settle → state change (minimize / tray / game) + 25 s for "away" states (past the
  20 s after which Beta 6 releases paused frames) → **45 s idle sampling** → scrolling (240 frames, 30 px each) →
  20 page switches (+20 collection switches) → wallpaper changes (6) → forced GC.
* "Beta 5 equivalent" runs exist only for configurations Beta 5 has (no wallpaper): none, minimized, tray, game, large.
* Computer: AMD Ryzen 7 5800X3D (16 logical processors), NVIDIA RTX 5070, Windows 11 Pro.
* Columns: CPU % = JVM CPU time / (wall time × logical processors), as Task Manager; "% of 1 core" is the same without
  dividing. Working set / private bytes from Windows; heap, threads from the JVM; GPU = sum of the process' GPU engine
  utilization (Windows counters); disk = process I/O counters. Scroll = frame interval while scrolling (p95/max); a
  page switch = click to the end of the second rendered frame.

## Results
Máquina e parâmetros: baseline=gameorbit-0.1.0-beta.5.jar; candidate=gameorbit-0.1.0-beta.5.jar; runs=3; idleSeconds=45; cpu=AMD Ryzen 7 5800X3D 8-Core Processor; logicalProcessors=16; gpu=NVIDIA GeForce RTX 5070; os=Microsoft Windows 11 Pro; date=2026-12-14T11:02:10

| versão | cenário | execuções | início (ms) | CPU ociosa % | % de 1 núcleo | working set MB | privada MB | heap usado MB | heap commit MB | threads | GPU % | disco ocioso L/E KB | início L MB / E KB |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| beta5 | none | 3 | 3800 | 0.07 | 1.1 | 262.2 | 280.4 | 69.8 | 77.4 | 26 | 0.0 | 0 / 2 | 40.1 / 1237 |
| beta6 | none | 3 | 3787 | 0.08 | 1.2 | 251.4 | 273.1 | 58.0 | 68.1 | 26 | 0.0 | 0 / 2 | 30.1 / 1237 |
| beta6 | static1080 | 3 | 3866 | 0.06 | 1.0 | 262.2 | 291.9 | 54.2 | 62.1 | 27 | 0.0 | 0 / 2 | 30.3 / 1237 |
| beta6 | static4k | 3 | 3873 | 0.06 | 0.9 | 304.5 | 339.5 | 60.4 | 89.9 | 27 | 0.0 | 0 / 2 | 30.5 / 1237 |
| beta6 | gifEconomy | 3 | 3906 | 0.33 | 5.3 | 329.9 | 393.4 | 76.9 | 90.8 | 28 | 0.0 | 0 / 3 | 31.4 / 1237 |
| beta6 | gifBalanced | 3 | 3822 | 0.40 | 6.5 | 410.9 | 558.2 | 74.4 | 90.8 | 28 | 0.0 | 1 / 3 | 31.3 / 1237 |
| beta6 | gifQuality | 3 | 3815 | 0.61 | 9.8 | 537.2 | 813.3 | 76.0 | 92.0 | 28 | 1.0 | 0 / 3 | 31.1 / 1237 |
| beta5 | minimized | 3 | 3902 | 0.06 | 1.0 | 261.6 | 283.3 | 65.2 | 80.4 | 26 | 0.0 | 0 / 2 | 40.1 / 1237 |
| beta6 | gifMinimized | 3 | 3827 | 0.08 | 1.3 | 298.3 | 451.7 | 46.4 | 97.8 | 27 | 0.0 | 0 / 3 | 31.4 / 1237 |
| beta5 | tray | 3 | 3814 | 0.06 | 0.9 | 269.5 | 288.7 | 77.6 | 84.9 | 26 | 0.0 | 0 / 2 | 40.1 / 1237 |
| beta6 | gifTray | 3 | 3814 | 0.05 | 0.8 | 292.3 | 441.7 | 45.6 | 94.9 | 27 | 0.0 | 0 / 3 | 31.5 / 1237 |
| beta5 | game | 3 | 3798 | 0.10 | 1.7 | 258.4 | 279.6 | 63.2 | 77.2 | 26 | 0.0 | 225 / 391 | 40.1 / 1237 |
| beta6 | gifGame | 3 | 3836 | 0.08 | 1.3 | 291.9 | 448.9 | 46.6 | 94.1 | 27 | 0.0 | 289 / 368 | 31.4 / 1237 |
| beta5 | large | 3 | 3870 | 0.05 | 0.9 | 271.2 | 289.8 | 76.5 | 85.0 | 26 | 0.0 | 0 / 2 | 40.8 / 1237 |
| beta6 | large | 3 | 4003 | 0.05 | 0.8 | 310.6 | 332.5 | 110.2 | 124.6 | 26 | 0.0 | 0 / 3 | 54.1 / 1236 |

| versão | cenário | rolagem p95 / máx (ms/quadro) | troca de plataforma (ms) | troca de coleção (ms) | papel de parede visível (ms após a janela) | troca de papel de parede (ms) | heap após 6 trocas (MB) | quadros/s ociosos | heap após GC no fim (MB) | pausas no ocioso |
|---|---|---|---|---|---|---|---|---|---|---|
| beta5 | none | 16.8 / 17.8 | 16.8 | — | — | — | — | — | 98.1 |  |
| beta6 | none | 16.8 / 17.6 | 15.8 | — | — | — | — | 0.0 | 100.5 | [] |
| beta6 | static1080 | 16.8 / 17.5 | 15.9 | — | 6 | 39 | -14.2 | 0.0 | 82.2 | [] |
| beta6 | static4k | 16.8 / 17.4 | 15.4 | — | 5 | — | — | 0.0 | 98.9 | [] |
| beta6 | gifEconomy | 16.7 / 17.7 | 15.2 | — | 968 | — | — | 12.4 | 96.4 | [] |
| beta6 | gifBalanced | 16.5 / 17.3 | 14.7 | — | 1202 | 1374 | -9.9 | 24.6 | 83.3 | [] |
| beta6 | gifQuality | 16.3 / 16.9 | 14.9 | — | 1621 | — | — | 48.5 | 96.3 | [] |
| beta5 | minimized | 16.8 / 17.4 | 14.9 | — | — | — | — | — | 99.8 |  |
| beta6 | gifMinimized | 16.6 / 17.5 | 15.7 | — | 1214 | — | — | 0.0 | 95.2 | [] |
| beta5 | tray | 16.8 / 17.3 | 15.7 | — | — | — | — | — | 98.1 |  |
| beta6 | gifTray | 16.6 / 17.4 | 14.8 | — | 1198 | — | — | 0.0 | 94.7 | [TRAY] |
| beta5 | game | 16.8 / 17.7 | 14.7 | — | — | — | — | — | 99.0 |  |
| beta6 | gifGame | 16.6 / 17.4 | 13.9 | — | 1233 | — | — | 0.0 | 94.9 | [GAME] |
| beta5 | large | 16.8 / 17.3 | 15.8 | — | — | — | — | — | 99.5 |  |
| beta6 | large | 16.8 / 17.6 | 30.6 | 25.2 | — | — | — | 0.0 | 370.7 | [] |

## Reading the numbers

**Default mode (no wallpaper) is the same as Beta 5 within noise.** Startup 3787 vs 3800 ms, idle CPU 0.08 vs 0.07 %,
threads 26 vs 26, scrolling p95 16.8 vs 16.8 ms, page switch 15.8 vs 16.8 ms. Working set / private bytes were 11 / 7 MB
*lower* in this sample; with 3 runs on a desktop that is not enough to call it a gain, and none is claimed.

**Static wallpaper:** about +0 MB working set and +12 MB private for 1080p, +43 / +59 MB for 4K; idle CPU 0.06 %
(nothing runs per frame); wallpaper visible 5–6 ms after the window.

**Animated GIF (1080p, 48 frames) costs memory and CPU roughly in proportion to the profile**:

| Profile | idle CPU (% of 1 core) | working set | private | frame rate delivered |
|---|---|---|---|---|
| Economy | 5.3 | 330 MB | 393 MB | 12.4 fps |
| Balanced (default) | 6.5 | 411 MB | 558 MB | 24.6 fps |
| Quality | 9.8 | 537 MB | 813 MB | 48.5 fps (GPU about 1 %) |

Beta 5 idles at 1.1 % of one core and 262 / 280 MB. An always-visible animated wallpaper therefore adds about 5–9 % of
one core and 150–550 MB depending on the profile. That is the cost of the feature; it is not hidden.

**Away states are the cheap case.** Minimized, in the tray, or with a tracked game running, the animation is paused
(0 frames/s, CPU 0.05–0.08 % of all cores, same as Beta 5), and after 20 s only the visible frame is kept:
working set 292–298 MB (+30 MB over Beta 5), private 442–452 MB (+160 MB), Java heap 46 MB. A bigger private figure than
working set remains after releasing the frames (memory the process still has committed but does not touch);
returning to the window decodes again (about 1.2 s) while the still frame stays on screen.

**Wallpaper loading:** static wallpapers appear within 6 ms of the window (decoded before it), the 1080p GIF in 0.97 s
(Economy) to 1.6 s (Quality) after the window. Switching to another GIF takes 1.4 s, to another static image 39 ms.

**Disk I/O:** idle 0–1 KB read / 2–3 KB written in 45 s for every configuration (as Beta 5); with a game running
225/391 KB (Beta 5) vs 289/368 KB (Beta 6), the monitor's own session writes. Startup reads 30 MB (Beta 5: 40 MB).

**Large library (2000 games, 40 collections, 13 smart presets):** idle unchanged (0.05 %), working set +39 MB, startup
+133 ms, collection switch 25 ms median, **but platform switches took 30.6 ms vs 15.8 ms on Beta 5 and the Java heap after a
forced GC was 371 MB vs 100 MB**. These two are open findings (see below). Scrolling is unchanged (16.8 ms p95).

## What was investigated and fixed because of these measurements

* **Frames held twice:** the first GIF run showed a 320 MB Java heap: decoded `int[]` pixels were kept next to the JavaFX
  images. Frames now become images as they are composed (the heap holds one frame at a time) and live in direct buffers
  shared with JavaFX; regression tests `WallpaperMemoryTest`. In an early single-run comparison, GIF heap fell from 321 to
  70 MB.
* **Frames released while away:** see above; tested in `PersonalizationWindowTest` (release, re-decode, user pause keeps frames).
* **No leaks seen:** thread count is flat (26–28); repeated wallpaper changes left the heap 10–14 MB *below* the starting
  point after GC; the player closes its task on every clear (`WallpaperEngineTest`); the decode task is cancelled when a
  newer file is chosen.

## Open findings (not fixed in this round)

1. **Large library platform switch 2× slower** (30.6 vs 15.8 ms) — still under two frames, but a regression to find
   (likely per-game title/metadata lookups on each refresh).
2. **Heap after GC 371 MB after visiting 20 collection pages of the large library**, against 100 MB on Beta 5 that
   visited only platforms. Most likely cover images of the many extra games shown; the cover cache bound has to be
   checked. Not verified, so no cause is claimed.
3. **Private bytes stay 150–280 MB above working set** for animated wallpapers; where JavaFX/Prism keeps it was not traced.
4. `gifMinimized` run 1: Windows delivered the minimize late (6.9 fps during idle); runs 2–3 show 0 fps. Medians are
   not affected for the pause scenarios; the probe's "pauses" column shows the first run's value.
5. GPU: only the process' own GPU engine counters were sampled; Quality GIF showed about 1 % on an RTX 5070. Other
   GPUs were not tested (AMD and Intel graphics cache validation limitations stay documented).
6. One desktop, 3 runs, medians only: no confidence intervals. Raw per-run files are in
   `dist-beta6-dev-r1/performance` (ignored by Git).

---

## R3 Root-Cause Investigation, Optimizations, and 3-Way Results (Beta 5 × Beta 6 R2 × Beta 6 R3)

### Confirmed Root Causes (from NMT, `jcmd` class histograms, and code inspection on R2)

1. **Large-library (2,000 games, 40 manual + 13 smart collections) heap & platform-switch overhead:**
   - **Heap spike (370.9 MB post-GC on R2):** during rapid 40-page switches in `PerfProbe`, `Artwork.pool` accumulated queued cover decode runnables without queue removal on cancel (`ThreadPoolExecutor.remove` requires storing the `Runnable` rather than lambdas behind `Future.cancel`) and decoded local files via `readNBytes`/`readBoundedImageFile` into temporary full-file `byte[]` without deduplicating identical local file paths (`jcmd GC.class_histogram` measured 113.3 MB in `[B` right after page switching).
   - **Platform switch 2× slower (34.3 ms vs 16.6 ms):** `LibraryView.refresh()` chained multiple intermediate lists/streams, acquired `Library`'s `synchronized` monitor ~44,000× per refresh in `title(g)` / `played(g)` / `listed(g)` during sorting, scanned session histories per zero-second game, and evaluated smart collection helpers even for manual collections; `SmartRules.parse(...)` re-parsed rules strings repeatedly.
   - *(Note on synthetic fixture transparency: `PerfProbe`'s 2,000-game fixture references a single shared `cover.png`; local-path deduplication avoids re-decoding the same file, while real libraries with distinct covers remain bounded by the 16 MiB decoded-pixel LRU cap, task queue cancellation/removal, and streaming `ImageInputStream` decoding without full-file `byte[]` buffering.)*
2. **Animated GIF native & Direct3D Private Bytes (815.6 MB Quality, 433.8–447.3 MB paused away on R2):**
   - `jcmd VM.native_memory summary` on R2 `gifQuality` (`Private=715.6 MB, WS=586.2 MB`) showed only ~101.5 MB Java heap and 312.6 MB native `malloc` (`48 × DirectByteBuffer`), leaving ~240 MB outside NMT tracking from JavaFX Prism uploading 48 separate `WritableImage`s as 48 Direct3D9 textures that remained committed even after `trimToShownFrame()` released `N-1` `FrameBuffer`s.
   - `AppearanceController.target()` always decoded against the full monitor resolution rather than the actual window size.
3. **Settings UI listener & prune concurrency:**
   - Navigating away from `Page.SETTINGS` left `AppearanceController.onLoaded` referencing the outgoing `AppearancePanel` tree.
   - `AppearanceController.commit()` scheduled `WallpaperStore.prune()` unsynchronized against `importFile`/`importBytes` and unconditionally on theme/accent-only commits.

### R3 Optimizations Implemented

* **Lock-free read snapshots & caches (`Library`, `SmartRules`, `CollectionsUi`, `LibraryView`):** volatile read snapshots (`gamesListSnapshot`, `gamesMapSnapshot`, `displayTitles`, `playedSessionGameIds`, `addedTimestamps`, `memberSets`, per-minute `smartEvalCache`), 128-entry `SmartRules.parseCached`, single-pass `LibraryView.refresh()`, O(1) `manualCollectionGames()` and `collectionsOf()`, conditional order map only when collection sort is selected, and fast title comparator when no custom titles exist.
* **Streaming artwork & real queue removal (`ui/Artwork`, `ui/Poster`):** `ThreadPoolExecutor` cancels and removes unstarted tasks (`remove`), `Poster` checks synchronous `Artwork.cached(...)` before scheduling, local paths deduplicate via `"file/" + kind + "/" + width + "/" + path`, and decoding streams via `ImageIO.createImageInputStream` + `BufferedInputStream`.
* **Single-texture GIF playback & adaptive decode sizing (`WallpaperLayer`, `AppearanceController`, `WallpaperStore`):** stores frames off-heap as `FrameBuffer`s and copies the active frame into **one** reusable `WritableImage`/`PixelBuffer` per surface (main + frosted backdrop), releasing `N-1` buffers plus scratch upload buffer on `trimToShownFrame()` and all buffers on `clear()`; window-sized `target()` rounded to 128 px buckets (400 ms debounced resize, closed cleanly); clears `onLoaded` when leaving Settings; synchronizes `WallpaperStore` `importFile`/`importBytes`/`prune`.

### JVM Configuration Review (Phase 7)

Tested 1 run each (`IdleSeconds=15`, `none`, `gifBalanced`, `large`) on identical builds before choosing the packaged configuration:

| JVM Options | `none` Private (MB) | `large` Private / Commit / Post-GC Heap (MB) | `gifBalanced` Private (MB) | Notes |
|---|---|---|---|---|
| `-Xms16m -XX:+UseSerialGC` (kept) | 233.1–237.2 | 261.7–263.7 / 59.1–277.8 end / 65.2 | 365.4 | 85–86 GCs, best balance of low Private Bytes & smooth latency |
| `-Xms16m -XX:+UseSerialGC -XX:MinHeapFreeRatio=15 -XX:MaxHeapFreeRatio=35` | 222.2 | 242.4 / 43.3 / 64.3 | 367.7 | Saves ~15–20 MB Private in idle, but raises GC frequency (108 vs 85–86) & switch time (`40.0` vs `35.7 ms`) |
| `-Xms16m -XX:+UseG1GC -XX:+UseStringDeduplication -XX:MinHeapFreeRatio=15 -XX:MaxHeapFreeRatio=35` | 302.9 | 320.1 / 52.0 / 34.9 | 448.6 | Shrinks Java heap (`34.9 MB`), but G1 native metadata adds **+56–83 MB OS Private Bytes** and higher `large` idle CPU |

Decision: keep `-Xms16m -XX:+UseSerialGC` in `build-windows.ps1` (preserving total OS Private Bytes over G1GC's hidden native footprint).

### Controlled 3-Way Results (3 runs each, 30 s idle, alternating Beta 5 × R3 + identical R2 runs)

Raw CSV/summary files in `dist-beta6-dev-r3/performance/`.

| Scenario | Private B5 / R2 / R3 (MB) | Δ Private R3 vs R2 (vs B5) | WS B5 / R2 / R3 (MB) | Heap Post-GC B5 / R2 / R3 (MB) | Δ Heap GC R3 vs R2 | Startup B5 / R2 / R3 (ms) | Plat Switch B5 / R2 / R3 (ms) | CPU % B5 / R2 / R3 | FPS R2 / R3 |
|---|---|---|---|---|---|---|---|---|---|
| `none` | 276.3 / 268.7 / **232.6** | -13.4% (-15.8%) | 255.3 / 247.2 / **206.3** | 97.9 / 102.5 / **33.0** | -67.8% | 3885 / 3844 / 3811 | 15.9 / 15.5 / 16.0 | 0.06 / 0.07 / 0.07 | 0.0 / 0.0 |
| `static1080` | — / 290.9 / **256.2** | -11.9% | — / 263.9 / **230.6** | — / 82.2 / **17.4** | -78.8% | — / 3916 / 3898 | — / 15.8 / 16.0 | — / 0.06 / 0.07 | 0.0 / 0.0 |
| `static4k` | — / 337.8 / **290.7** | -14.0% | — / 304.3 / **264.1** | — / 98.6 / **32.2** | -67.3% | — / 3982 / 3941 | — / 15.9 / 16.4 | — / 0.07 / 0.07 | 0.0 / 0.0 |
| `gifEconomy` | — / 394.9 / **294.9** | -25.3% | — / 328.3 / **269.9** | — / 95.7 / **32.2** | -66.4% | — / 3887 / 3939 | — / 16.0 / 14.9 | — / 0.36 / 0.40 | 12.4 / 12.4 |
| `gifBalanced` | — / 560.3 / **358.5** | -36.0% | — / 415.9 / **332.1** | — / 83.3 / **18.8** | -77.4% | — / 3882 / 3941 | — / 15.1 / 16.8 | — / 0.40 / 0.54 | 24.6 / 24.6 |
| `gifQuality` | — / 815.6 / **544.7** | -33.2% | — / 537.5 / **520.7** | — / 96.7 / **31.5** | -67.4% | — / 3904 / 3950 | — / 15.3 / 16.1 | — / 0.59 / 0.89 | 48.5 / 48.5 |
| `gifMinimized` | 282.5 / 433.8 / **284.1** | -34.5% (+0.6%) | 262.4 / 287.0 / **257.4** | 97.8 / 94.5 / **30.8** | -67.4% | 3871 / 3913 / 3951 | 15.8 / 14.7 / 15.6 | 0.07 / 0.06 / 0.07 | 0.0 / 0.0 |
| `gifTray` | 279.6 / 447.3 / **281.1** | -37.2% (+0.6%) | 261.4 / 292.6 / **256.5** | 100.2 / 95.2 / **30.4** | -68.1% | 3894 / 3878 / 3862 | 14.4 / 21.7 / 16.0 | 0.07 / 0.06 / 0.07 | 0.0 / 0.0 |
| `gifGame` | 286.0 / 433.4 / **290.6** | -32.9% (+1.6%) | 267.6 / 283.5 / **258.8** | 98.6 / 95.0 / **31.5** | -66.8% | 3896 / 3912 / 3853 | 16.2 / 14.3 / 15.4 | 0.07 / 0.07 / 0.06 | 0.0 / 0.0 |
| `large` | 289.3 / 328.9 / **261.8** | -20.4% (-9.5%) | 266.5 / 306.2 / **239.2** | 101.0 / 370.9 / **65.2** | -82.4% (-35.4% vs B5) | 3890 / 4105 / 4010 | 16.6 / 34.3 / 27.1 | 0.06 / 0.07 / 0.06 | 0.0 / 0.0 |

Run-to-run variation (R3 min–max across 3 runs): `none` Private `231.7–233.5 MB`; `gifQuality` Private `543.9–556.0 MB`; `gifBalanced` Private `358.3–358.6 MB`; `gifMinimized` Private `281.2–285.5 MB`; `large` Private `261.2–262.6 MB`, post-GC heap `65.1–66.0 MB`, platform switch `26.7–27.8 ms`, collection switch `24.3–25.1 ms`. Scroll p95 stayed `16.0–16.8 ms` across every scenario; R3 threads were `25–28`.

### Tradeoffs & Remaining Limitations

* **Single-texture CPU/GPU upload (`gifQuality`):** copying decoded frames into one reusable `PixelBuffer` raises idle `gifQuality` CPU from `0.59%` (R2) to `0.89%` (`14.2%` of 1 core, ~2.0% RTX 5070 GPU) in exchange for eliminating 47 D3D9 textures (~271 MB Private Bytes). Minimized/tray/game CPU remains `0.06–0.07%` (0.0 FPS).
* **Large-library platform switching:** improved from `34.3 ms` (R2) to `27.1 ms` (R3, < 2 frames), still above Beta 5 (`16.6 ms`) because Beta 6 maintains frosted/card CSS layers and collection/install-state UI across 2,000 games.
* **Synthetic benchmark vs manual observation:** real-world memory still varies with source GIF dimensions, frame count, and Windows scaling; user manual tests on custom GIFs complement rather than replace controlled synthetic runs.