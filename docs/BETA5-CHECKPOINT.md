# Beta 5 development checkpoint (round 2)

Branch `feat/beta5-storage-and-local-games`. Nothing is pushed, merged, tagged or released. Isolated profiles only.

| Item | State | Commit |
|---|---|---|
| Storage page scrolling (root cause: no scroll container) | fixed, regression test written first | `f9357fe` |
| Detailed analysis UI: sort, size bars, progress, frozen order, allocated/logical | done | `764b580` |
| NTFS/MFT acceleration | investigated, NOT shipped (needs elevation); see `docs/NTFS-ACCELERATION.md` | `30953d1` |
| Elevated process identity (no name-only credit without proof, PID reuse) | done | `2465dbd` |
| Detector: shareable redacted report, stale/unavailable/unreadable tests | done | `764b580` |
| Accounting audit (Phase 4) | existing netting/overflow tests kept; no new audit beyond them | - |
| Artwork and metadata (Phase 7) | NOT IMPLEMENTED | - |
| Performance harness | rewritten (one JSON line per run); 3 runs x 2 builds | - |

Tests: 458 run, 0 failures, 0 errors, 1 skipped (optional Deals screenshot test). Coverage 79.4% lines, 63.2% branches.

## Idle measurements (isolated profile, 20 s settle + 60 s sampling, 3 alternating runs each)
Raw: see the final report. Averages: startup 3.46 s (Beta 4) vs 3.39 s (r2); idle CPU 0.062% vs 0.067% of all cores;
working set 240.6 vs 243.5 MB; private bytes 260.0 vs 253.6 MB; heap in use 28.2 vs 36.4 MB; threads 92 vs 92;
idle disk I/O 0 vs 0 KB/min; graceful shutdown 3/3 each. Differences in CPU and startup are within run-to-run noise.
Heap in use is about 8 MB higher (one snapshot per run, so GC timing adds noise). No improvement is claimed.
Real read-only scan timings on this computer (3 runs): graphics caches about 1 s including JVM start, category analysis
17.1-17.6 s (earlier run 24 s, file cache warmth), local detection scan 2.56-2.63 s.

## Open items
- Phase 7 artwork not implemented. Phase 4 accounting audit was not extended in this round.
- Not validated: real UAC approval; AMD and Intel hardware; WizTree comparison (not installed); detection on a second computer.
- The packaged build was verified to start, use the isolated profile, close gracefully and keep a valid SQLite database.
  The new pages were exercised by in-process JavaFX tests, not by driving the packaged window.

## Round 3: Storage scrolling (R3)
- Reported failure: the running development instance was `dist-beta5-dev` (R1, JAR built 15:30), which predates the
  scroll container (`f9357fe`, 16:02). R2's JAR contains it, and the packaged R2 window does scroll with real mouse
  input, at 40 px per wheel notch.
- `2719c55`: page wheel about 100 px per notch; regression test uses the JavaFX Robot (real OS input), fails at 40 px.
  Dev build id (`build-windows.ps1 -DevBuildId`) shown in the title and banner.
- `333b955`: Page Up/Down, Home and End work while a closed combo box has focus and after a click on the page
  background (found while driving the real R3 window).
- Real packaged R3 validated with OS-level input (SendInput wheel, clicks, keys, thumb drag): restored, maximized
  and minimum size; bottom with installed games reached; scrolling during an active scan. PT-BR dark theme only in
  the packaged window; both languages and themes are covered by the Robot test.
- Tests: 460 run, 0 failures, 1 skipped.
- Found, not fixed (out of scope): pending rows of the detailed analysis show a "Medido HH:MM" time although never
  measured; the logical size shown next to a netted allocated size is the whole folder's (e.g. Program Files (x86)
  "8.7 GiB on disk · 135 GiB logical"), which reads as inconsistent.
