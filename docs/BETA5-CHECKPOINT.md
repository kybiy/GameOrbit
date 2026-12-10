# Beta 5 development checkpoint

Branch `feat/beta5-storage-and-local-games`, cut from `develop` (its tree equals the published Beta 4 tag).
Nothing here is merged, tagged, released or pushed. All work and validation used isolated profiles; the
official installation, `library.db`, settings and credentials were not touched (the official `library.db` size
and modification time were identical before and after every run of the built app).

| Phase | State | Commit |
|---|---|---|
| 0. Deals project (separate repo `GameOrbit-Deals`) | done | `979b7a9` (Deals repo, local) |
| 1. Branch from develop | done | - |
| 2. Graphics caches | done | `ee15744`, `7961216` |
| 3. Detailed storage breakdown | done | `c3507d3` |
| 4-5. Local game detection, identity, review | done | `0ca7e4e` |
| 6. Administrator launch | done (real UAC not validated) | `a23b3a5` |
| 7. Artwork and metadata | NOT STARTED | - |
| 8. Deals reload | done | `7ba48b9` |
| 9. UI and localization | PT-BR/EN and min-size checks for new screens; no redesign | `e3cd179` |
| 10. Performance | measured, no regression found | - |
| 11. Tests | 446 tests, 0 failures, 1 skipped; 79.3% lines, 63.1% branches | - |
| 12. Dev build | built, smoke-tested isolated | `dist-beta5-dev` |

## Measurements (isolated profile, same harness, 2 runs each, 20 s settle + 60 s idle)
| | Beta 4 release | Beta 5 dev |
|---|---|---|
| Startup to "initialized" | 3.56 s / 3.31 s | 3.30 s / 3.25 s |
| Idle CPU (% of all 16 threads) | 0.067 / 0.057 | 0.056 / 0.045 |
| Working set | 239.9 / 237.6 MB | 243.0 / 242.9 MB |
| Private bytes | 260.3 / 256.0 MB | 254.3 / 253.9 MB |
| Threads | 92 | 92 |
| Disk I/O while idle | 0 KB/min | 0 KB/min |
Idle numbers do not exercise the new pages: caches, categories and local detection run only on request.
Real read-only timings on this computer: graphics cache discovery and measurement 17 ms (D3DSCache) to
147 ms (ComputeCache); "Analyze categories" over 28 known folders 24 s (Windows 16 s); local game scan 2.0-2.6 s.

## Open items
- Phase 7 (artwork for local games, manual correction, ambiguous-name protection) is not implemented.
- Real hardware validation: NVIDIA, DirectX and Steam caches only. AMD and Intel are synthetic fixtures.
- Administrator launch could not be exercised end to end (needs interactive UAC consent).
- Local detection has no unit coverage of the Windows sources (validated by a real read-only scan only).
