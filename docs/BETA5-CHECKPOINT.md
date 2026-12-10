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
