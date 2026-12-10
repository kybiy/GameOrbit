# Beta 5 development checkpoint

Branch: `feat/beta5-storage-and-local-games` (from `develop` = published Beta 4 content). Nothing here is
released, tagged or merged. All work uses isolated test data; the official installation is untouched.

| Phase | State | Commit |
|---|---|---|
| 0. Deals project maintenance (separate repo `GameOrbit-Deals`) | done, committed locally | `979b7a9` (Deals repo) |
| 1. Branch from develop | done | - |
| 2. Graphics caches (NVIDIA, DirectX, Steam, AMD, Intel) | done | `ee15744`, `7961216` |
| 3. Detailed storage breakdown (read only, on demand) | done | see git log |
| 4-5. Universal local game detection and identity | done | see git log |
| 6. Administrator launch option | done | see git log |
| 7. Artwork | pending | |
| 8. Deals desktop reload | done | see git log |
| 9-12. UI polish, performance, final validation, dev build | pending | |

Tests after phase 3: 397 run, 0 failures, 1 skipped (baseline 371).

Real validation on this computer (Phase 2): D3DSCache 73 files, logical 1,858,568,192 B, allocated
1,806,389,248 B (NTFS-compressed; equals the sum of Windows' GetCompressedFileSize); NVIDIA ComputeCache
1,758 files, logical 159,159,394 B; DXCache 16 files, 2,646,016 B. Logical sizes and file counts equal an
independent PowerShell recursive count. NVIDIA GLCache is not present on this computer. AMD and Intel are
validated on synthetic folders only (no such hardware).

Phase 4-5 notes: detection is explicit (Settings > Library > "Find local games..."), never continuous. Real scan
of this computer (read only, empty library): 122 shortcuts, 85 uninstall entries, 2.0 s. A first calibration
offered 31 ordinary programs (AnyDesk, WinRAR, GameOrbit itself...) because shortcut, uninstall entry and
version information are true of every program; the model now requires a game-specific signal (engine
layout, game middleware, a folder named Games/Jogos) and caps the presence signals. After the fix the
real scan offers 1 candidate (an Unreal game that the Riot detector already tracks). Tests: 430.

Phase 6 notes: administrator launch is a per-game choice for manual games (context menu, with an explicit
confirmation), uses ShellExecuteEx "runas" (normal UAC), never elevates GameOrbit, launcher URIs or
shortcuts, and a declined prompt is reported without starting the game normally. The real UAC flow could
not be validated here: it needs interactive consent, and a first attempt at a test with a missing file
raised a real UAC prompt (about 4.8 minutes, then reported as cancelled); that test was removed. Monitoring of
an elevated game falls back to the executable name (Windows hides path and start time from a normal
program); covered with a synthetic name-only process list.
