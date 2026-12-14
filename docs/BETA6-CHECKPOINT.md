# Beta 6 development checkpoint (R1)

Branch `feat/beta6-personalization-and-collections` (from tag `v0.1.0-beta.5`, 194098a). **Nothing is pushed, merged,
tagged or released.** Version strings are still `0.1.0-beta.5` on purpose (the release commit bumps them; update tests pin
the version). Package: `dist-beta6-dev-r1` (dev build id `beta6-dev-r1-<commit>`), isolated data only.

| Phase | State |
|---|---|
| 0 Baseline | Beta 5 built and measured from the tag (`GameOrbit-beta5-baseline`, 472 tests, 0 failures, 36 skipped) |
| 1 Appearance settings, live preview, Apply/Cancel/Reset | done, real-click UI test |
| 2 Static wallpapers (PNG/JPG/BMP), 5 positions + focus, drag-and-drop, bounded async decode | done |
| 3 Animated GIF (composition, disposal, transparency, loops, profiles, speed-preserving cap, overlapping pauses, cleanup) | done |
| 4 Glass sidebar, frosted blur, contrast protection | done |
| 5 Accent presets/picker/HEX, card transparency, CSS tokens | done |
| 6-7 Manual collections, context menu, drag to sidebar, multi-select, reorder, undo, keyboard | done, real mouse/keyboard test |
| 8 Smart collections (presets, AND/OR rules, sort, limit, periods, no polling) | done, editor UI test |
| 9 SQLite v3 migration | done, tested on a synthetic Beta 5 database, idempotent, backup before migrating |
| 10 Artwork/metadata: edited name/genre/developer/publisher/year/description survive rescans; restore detected; title matching | done |
| 11 Theme export/import (`.gotheme`) with unsafe-archive rejection and preview | done |
| 12 Polish: pt/en texts for everything new (plural forms, audited dynamic keys), scrollable sidebar | done; Storage scrolling untouched |
| 13 Performance vs Beta 5, 10 configurations | measured, `docs/BETA6-PERFORMANCE.md` (45 runs) |
| 14 Tests | 520 run, 0 failures, 2 skipped; coverage 80.1 % lines / 63.3 % branches (Beta 5: no relevant drop) |
| 15 Build | `dist-beta6-dev-r1`: app-image, `GameOrbit.exe`, portable ZIP, `SHA256SUMS.txt`, 14 real screenshots |
| 16 Docs | `PERSONALIZATION.md`, `COLLECTIONS.md`, `BETA6-PERFORMANCE.md`, this file, `NOTES.md` |

Out of scope, as asked: video/MP4 wallpapers and Wallpaper Engine.

## Found and fixed by tests/measurements during this round
* Animated wallpaper kept every frame twice (320 MB Java heap) → streaming off-heap frames, released after 20 s away.
* New-collection and rename dialogs did not block a blank name (it became a collection named "?") → fixed.
* The smart rules editor's "match all/any" control did not update the live count → fixed.
* Drag test could hang the UI thread with JavaFX Robot calls → real OS input from the test thread.

## Verification limits (kept as documented)
* Administrator/elevated-game launch is still pending external validation with a real game.
* AMD and Intel graphics caches: synthetic folders only.
* Performance: one computer, 3 runs, medians; GPU measured on an NVIDIA RTX 5070 only.
* `WindowTest#storagePageScrollsToTheBottomWithEverySectionExpanded` (real wheel input) is intermittently flaky on this
  desktop; it fails the same way on the official Beta 5. It passed in the final full run.
* Screenshots are of the packaged exe with synthetic demo games; the dev banner shows the build id.
* The ZIP was not run through the installer path (portable only); no installer was built.

## Open items
* Large library (2000 games, 40 collections): platform switch 30.6 ms vs 15.8 ms on Beta 5, and Java heap after GC
  371 MB vs 100 MB — cause not yet found (see the performance report).
* Animated wallpapers hold 150–550 MB more than Beta 5 while visible (profile dependent); away states +30 MB working set.
* Private bytes for animated wallpapers stay above working set; not traced.
* A first-run Windows-delayed minimize was seen once in the probe.

## R2 Refinement (Collections UI)
* Package: `dist-beta6-dev-r2` (dev build id `beta6-dev-r2-d84edc9`, isolated data only; `dist-beta6-dev-r1` kept intact).
* **Normal collection dialogs** (new, rename, duplicate): replaced generic JavaFX `TextInputDialog` / question-mark styling with reusable themed `GameOrbitDialog.promptText(...)` cards using GameOrbit icons (`folder`, `edit`, `copy`), initial field focus, blank-name validation, and Enter/Escape support.
* **Smart collection editor (`SmartRulesDialog`)**: rebuilt on `GameOrbitDialog.showCustom(...)` with themed header (`filter` icon + explanation + close button), compact 2-column General Settings card, conditional Time period selector (visible only when `Sort.PERIOD` or `Field.PERIOD_HOURS` is active), individual rule cards with trash remove icon, dynamic rule-list height with bounded scrolling and always-visible footer (live count + auto-update note + Cancel/Create or Save).
* **Smart rules cleanup & clarity**: removed redundant `Already played` (`Field.PLAYED`) from selectable UI options and presets (`MOST_PLAYED` / `UNINSTALLED_HISTORY` now use `HOURS > 0`), while preserving internal `PLAYED` parsing and evaluation for backward compatibility with saved collections. Clarified PT-BR / EN-US labels and added field tooltips.
* **Tests & coverage (R2)**: `test.ps1 -Full -Ui` → **524 run, 0 failures, 2 skipped** (4 new tests); JaCoCo coverage **80.6% lines (14,315 / 17,765) / 63.5% branches**.
* **Focused dialog regression check**: 15× smart collection dialog open/close cycles completed in **906 ms (60.4 ms/cycle)**, `heapDelta=0 MB`, `showingWindows=1` (no leaked modal stages).
* **Real R2 verification**: 7 real screenshots captured from `dist-beta6-dev-r2\app-image\GameOrbit\GameOrbit.exe` with isolated `GAMEORBIT_DATA_DIR` and real OS mouse/keyboard input across dark, light, and custom accent (`#e05d8c`) profiles.
* **Note on GIF memory**: user manual observation of lower memory in Maximum Quality mode does not invalidate the earlier synthetic 45-run benchmark (GIF memory depends on frame dimensions, count, disposal, and memory accounting); all GIF optimizations remain active and the large-library memory item remains open.

## Commits
`git log v0.1.0-beta.5..HEAD` (R1 built from `548c97a`, checkpoint `e218cfb`; R2 built from `d84edc9` after `312f75f`).