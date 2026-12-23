# Personalization (Beta 6)

Settings › Appearance. Every change is a **preview** until **Apply**; **Cancel** (or leaving Settings) restores the
saved look; **Reset** previews the original GameOrbit appearance (then Apply). The original look — dark theme,
default accent, no wallpaper, opaque panels — is unchanged for anyone who never opens this section.

## What can be changed

| Option | Values | Notes |
|---|---|---|
| Theme | dark / light | as before Beta 6 |
| Accent | 10 presets, color picker, HEX field (`#rrggbb`) | a warning appears when the accent has contrast < 3:1 with the text on it |
| Wallpaper | PNG, JPG/JPEG, BMP, GIF (static or animated) | button or drag-and-drop onto the preview; video and Wallpaper Engine are out of scope |
| Position | Fill, Fit, Center, Stretch, Tile + focus X/Y | focus decides which part stays visible when Fill crops |
| Brightness | −80 … +60 | black/white overlay; nothing is re-decoded |
| Blur | 0 … 30 | baked once at 1/4 resolution, off the JavaFX thread |
| Sidebar opacity | 35 … 100 % | only the sidebar background; text and icons stay opaque |
| Frosted sidebar | on/off | a separately blurred 1/8-resolution copy of the wallpaper, clipped to the sidebar |
| Card opacity | 45 … 100 % | game rows, panels, metrics, empty states |
| Animation profile | Economy (15 fps) / Balanced (30 fps, default) / Quality (original timing, ≤ 50 fps) | lower profiles also decode at a lower resolution |
| Animation | play/pause, loop | "loop" overrides a GIF that asks to play a fixed number of times |
| Auto-pause | minimized, in tray, tracked game running, session locked | each one can be turned off |

Minimum opacities are enforced so text never sits on a fully transparent background. With a wallpaper and a sidebar
below 70 %, text in the sidebar gets a subtle shadow. Dialogs stay opaque.

## Wallpaper files

* The chosen file is **copied** into `<data>\wallpapers\` under a content-derived name (`wp-<hash>.<ext>`); the
  original can be moved or deleted. Unused copies are removed after Apply.
* Files are recognized by **content**, not by extension. Refused: unknown formats, files over 100 MB, still images
  over 16384 px on a side or 100 MP, GIFs over 4096 px on a side, over 3840×2160 or over 2000 frames, and damaged
  files. Errors are shown in the panel; the previous look stays.
* A missing or unreadable wallpaper at startup falls back to the plain theme (and logs one line); nothing is lost.

## Animated GIFs

* Frames are composed exactly as the GIF says: disposal (none / background / previous), transparency, partial
  frames, interlacing, loop count. Delays of 0–10 ms are read as 100 ms (what browsers do).
* Frame caps keep the **original speed**: when a profile allows fewer frames per second, frames are dropped and the
  kept ones get the dropped frames' time (a 3-second loop still takes 3 seconds).
* Decoding is bounded by a memory budget per profile (Economy 48 MB, Balanced 128 MB, Quality 256 MB). Over the
  budget the scale is reduced first (down to a 240 px short side), then more frames are dropped — never the speed.
  Decoding runs off the JavaFX thread and is cancelled when another file is chosen.
* One shared daemon thread schedules frames for the whole app; the JavaFX thread only shows the newest frame.
* **Memory:** each frame is turned into an off-heap `FrameBuffer` as soon as it is composed, so the Java heap holds one
  frame at a time, never the animation. Animated playback keeps **one** reusable GPU-backed `WritableImage` /
  `PixelBuffer` per surface (main and frosted backdrop) and copies the active frame into it on frame ticks, avoiding
  uploading N separate textures. Decode targets adapt to the current window size in device pixels (rounded to 128 px
  buckets, debounced 400 ms on resize and capped at monitor bounds).
* **Released while away:** when the animation has been paused for 20 s by minimizing, the tray, a tracked game or
  a locked session, `trimToShownFrame()` keeps only the frame on screen and releases the N−1 remaining buffers plus the
  upload scratch buffer so memory returns to Windows after GC. When it may play again it is decoded again (~0.9–1.6 s
  for a 1080p GIF; the still frame stays meanwhile). A pause by the user keeps the frames, so play resumes instantly.
* **Synchronized pruning:** `WallpaperStore` serializes `importFile`, `importBytes`, and `prune` so rapid wallpaper
  replacements cannot delete an in-flight import; theme-only `commit` changes skip unnecessary disk pruning.
* **Pause reasons overlap**: user pause, minimized, tray, tracked game, session locked, and "preview hidden". The
  animation runs only when none applies; removing one reason does not resume while another remains. While paused,
  no timer is scheduled (no CPU wake-ups). Session lock is checked from the existing 2-second monitor tick, and
  only while an animation is playing.

## Themes (`.gotheme`)

**Export theme…** writes a ZIP with `theme.properties` (format `gameorbit-theme`, version 1) and, if there is one,
the wallpaper image (`wallpaper.<ext>`). It contains **only** appearance values: theme, accent, position and focus,
brightness, blur, opacities, frosted sidebar, profile, loop, play. It never contains credentials, the library,
playtime, collections, paths, databases or logs, and the pause options (which describe the computer, not the look)
stay out.

The image is exported without metadata (`ImageSanitizer`): EXIF (location, date, camera), XMP, IPTC, comments, text,
embedded thumbnails, application data and anything after the end of the image. JPEG, PNG and GIF are rebuilt from an
allow list of the parts needed to show them, with the compressed pixels copied as they are, so there is no quality
loss and a GIF keeps its frames, timing and loop count. BMP is written again as PNG. Color profiles are kept. If the
image is damaged, the export fails and no file is written.

**Import theme…** reads the file in memory (nothing is extracted to disk) and refuses the whole file when:

* an entry has a folder, `..`, a drive letter or a backslash in its name, or is a folder;
* an entry is a program or script (`.exe`, `.dll`, `.bat`, `.cmd`, `.ps1`, `.vbs`, `.js`, `.msi`, `.lnk`, `.jar`, …);
* there is any entry other than the manifest and one declared image, a duplicate, or more than 4 entries;
* the file is over 110 MB, or any entry inflates past its limit (64 KB manifest, 100 MB image) — counted while
  inflating, so a small "zip bomb" is stopped early;
* the format is unknown or the version is newer than this GameOrbit understands.

Unknown keys in the manifest are ignored and values are clamped. A preview dialog shows the theme (accent, light or
dark, opacities, wallpaper thumbnail and size) before anything changes; accepting it only **previews** the theme
(Apply keeps it). The image goes through the same content checks as a chosen wallpaper.

## Implementation map

| Piece | Where |
|---|---|
| Settings record, limits, profiles | `appearance/AppearanceSettings` |
| Managed copies, validation, pruning | `appearance/WallpaperStore`, `GifMetadata` |
| Decoding, composition, budget, blur | `appearance/WallpaperDecoder`, `FrameTiming`, `BoxBlur` |
| Playback and pause reasons | `appearance/WallpaperPlayer` |
| Scene layer, positions, frosted copy | `appearance/WallpaperLayer`, `WallpaperGeometry` |
| CSS tokens (accent, glass, contrast) | `appearance/ThemeTokens`, `gameorbit.css` (`-orbit-page-bg`, `-orbit-side-bg`, `-orbit-card-bg`, …) |
| Theme files, metadata removal | `appearance/ThemePackage`, `ImageSanitizer` |
| Window integration (preview/apply/revert, pauses) | `AppearanceController`, `AppearancePanel`, `MainWindow` |

Tests: `WallpaperEngineTest`, `ThemePackageTest`, `ThemeImageMetadataTest`, `SettingsPersistenceTest`, and the UI tests
`PersonalizationWindowTest` (preview/cancel/apply with real clicks, restart, minimize/tray/game pauses, positions,
missing file) and `LocalizationAuditTest`. Measurements: `docs/BETA6-PERFORMANCE.md`.
