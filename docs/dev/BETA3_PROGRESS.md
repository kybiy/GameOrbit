# Beta 3 — Universal Storage Manager (progress)

Branch `feat/universal-storage-manager` (from `origin/main` = `0a7e498`, tag `v0.1.0-beta.2`), plus the cherry-picked notes commit `c124bf9` (local commit `33b7615`). Version stays `0.1.0-beta.2`. Nothing else committed, nothing pushed.

## What was built
- `br.com.gameorbit.storage` (architecture in `docs/ARCHITECTURE.md` §6.2):
  - volumes: `StorageVolume`, `VolumeProbe`, `VolumeService`, `WindowsStorageApi`;
  - folders: `InstallPathResolver`, `DirectoryLister`, `DirectorySizer`;
  - sizes: `ManifestSizes`, `MeasurementCache`, `MeasurementScheduler`;
  - results: `StorageAggregator`, `StorageInsights`;
  - facade: `StorageService`.
- `StorageView` + `Page.STORAGE` + sidebar entry:
  - drive bars, a per-game list with filters and sorting, and unknown sizes kept apart from 0.
  - Minecraft Java is marked as user data (worlds/mods) and gets no free-space hints.
- Pause: walks are cancelled and requeued while the window is minimized or in the tray, or while a monitored game is running (`MainWindow.updateStoragePause`).
- Read only: there are no delete, uninstall or move actions. The cache is a disposable TSV, and the main database is not migrated.

## Manual validation round 1 (2026-12-04)
- Removed the "Large and rarely played" hint, together with its badge, filter, summary and strings. GameOrbit does not know the play history from before it was installed, so missing hours never mean little use.
- "Never played" is now "No recorded session".
- Kept: size, last recorded session, sorting and the 30/90-day filters (these use recorded sessions only).
- Investigated the report that "Deadlock played ~1 h, hours did not increase", read only.
  - Sources: a copy of the real `library.db`, `gameorbit.log`, Steam's `appmanifest_1422450.acf` and `localconfig.vdf`, and the game folder's write times.
  - Both Deadlock sessions of 2026-12-03 are in the database: 17:19:45–17:55:19 and 18:45:51–19:31:11 local time, totalling 4854 s (1 h 20 min 54 s). The game total equals the sum of its sessions.
  - Steam's `LastPlayed` (19:31:15) and the last writes in the game folder (19:31:11) match the recorded end.
  - Nothing in the game folder was written after that, so Deadlock was not run again and no session is missing or recoverable.
  - Every session in the log is in the database, Roblox included.
  - The official Beta 2 and the Beta 3 portable use the same data folder (`%LOCALAPPDATA%\GameOrbit`; the program location is irrelevant). The temporary profile of the earlier test applied only to that child process.
- Monitor code compared with tag `v0.1.0-beta.2`:
  - `Playtime`, `ProcessMatcher`, `JavaProcessRules`, `WindowsProcessApi`, `Library`, `GameDatabase` and `Session` are byte-identical.
  - The new regression tests also pass on a Beta 2 checkout: 25/25 (`PlaytimeRegressionTest`, `MonitoringPrecisionTest`, `WindowTest`).
- Storage services never touch the database. `setPaused` only flips flags under a short lock.
- Hardened: `updateStoragePause` catches any failure, so the monitor's 2 s task can never be stopped by storage.
- Fixed: the Storage page now re-renders its "last session" when a session starts or ends. Before, it stayed stale until the window regained focus.
- New tests:
  - `PlaytimeRegressionTest`: the Deadlock binary is matched, its session is created, checkpointed and survives a restart, and the installed and portable copies share one data folder.
  - `WindowTest.playtimeKeepsCountingWithStoragePageScanningMinimizedAndInTray`:
    - a real fixture process keeps being counted with the Storage page open and a walk running, then minimized, then in the tray;
    - the walk pauses without stopping the monitor and resumes;
    - the time persists across a library reopen;
    - the page shows the new last session immediately.
  - A mutation check confirmed that the last step fails without the fix.

## Manual validation round 2 (2026-12-04)
- Round 1 checks passed (maintainer). New finding: "há 1 dias".
- Count texts now use `.one`/`.other` pairs through `LocalizationService.plural`. Affected:
  - the last session on Storage: "hoje"/"today", "há 1 dia"/"1 day ago", "há N dias"/"N days ago";
  - the game count and the folders still to measure ("falta 1"/"faltam N"), and the games without a size;
  - the library update status and the experimental-platform count;
  - the cover lookup messages;
  - the backup counts in Settings, including cleanup and partial cleanup.
- The cover-lookup summary in Diagnostics now uses labels.
- Durations keep invariant abbreviations (h, min, s), so they need no plural.
- "Days ago" are now calendar days in the local zone: 23:00 yesterday is "1 day ago", not "today".
- Tests:
  - `PluralFormattingTest`: today, 1, 2 and 30 days in PT and EN, calendar days, and the count texts;
  - `I18nCompletenessTest`: keys passed to `plural(...)` need both forms; no "(s)"; no "%d dias/days/jogos/games…" without a singular form.
- Result: `-Full -Ui` **270 tests, 0 failures** (265 + 5). `WindowTest` backup expectation updated from "0 backup(s)" to "0 backups"/"1 outro arquivo" (intentional). Coverage 76.3% lines, 60.3% branches, no drops. Portable: `dist-beta3-storage-test-3` (`-2` was in use).

## Manual validation round 3 (2026-12-04) — release
- The maintainer validated `dist-beta3-storage-test-3` manually: everything works correctly (plurals, last session, Storage page, themes, PT/EN, playtime tracking).
- Approved as `v0.1.0-beta.3` (MSI `0.1.203`, same Upgrade UUID). The release keeps the Beta 2 data protection and adds lifecycle scenario 12 (official Beta 2 → Beta 3, with recovery copy, running app, startup setting and downgrade rejection).

## Tests
- Release (2026-12-04): `-Full -Ui` **271 tests, 0 failures, 0 errors, 0 skipped** (270 + `UpdateServiceTest.beta2IsOfferedBeta3OnTheExperimentalChannelOnly`). Coverage 76.1% lines (8927/11723), 60.2% branches; storage package + `StorageView` 85.7% lines (1222/1426), 72.4% branches. Baseline refreshed (`coverage.ps1 -UpdateBaseline`).
- After validation round 1 (2026-12-04): **265 tests, 0 failures, 0 skipped** with `-Full -Ui` (261 + 4 regression tests). Coverage: 76.3% of lines and 60.3% of branches; storage 85.7%. Portable: `dist-beta3-storage-test-2` (`dist-beta3-storage-test` was in use by a running copy, so it was left untouched).
- `.\scripts\test.ps1 -Full -Ui` (2026-12-04): **261 tests, 0 failures, 0 errors, 0 skipped**. That is the 233 from Beta 2 plus 28 new ones, in 42 s.
- The 28 new tests:

  | Test class | What it covers |
  |---|---|
  | `DirectorySizerTest` | Win32 and NIO walks agree; junction loop via `mklink /J`; hard-link dedupe; denied folder via `icacls`; cancel; vanished files |
  | `StoragePathsAndVolumesTest` | |
  | `StorageCacheAndSchedulerTest` | |
  | `StorageAggregationTest` | Shared and nested folders are not counted twice; clamp and estimate flags |
  | `StorageServiceTest` | |
  | `StorageViewLogicTest` | Units, filters and sorts, dynamic i18n keys, colour contrast |
  | `WindowTest.storagePageBarsListKeyboardThemesAndPause` | The Storage page end to end (see below) |

- The `WindowTest` case uses fake volumes and manifests. It checks:
  - keyboard use;
  - dark and light themes, in PT and EN;
  - a narrow window;
  - that a hidden window pauses the walks.
- Screenshots are in `target/ui-test/`:
  - `storage-dark-pt.png`
  - `storage-drive-pt.png`
  - `storage-light-pt.png`
  - `storage-light-en.png`
  - `storage-dark-en-narrow.png`
- Coverage (`.\scripts\coverage.ps1`, baseline not updated):
  - Project: 76.1% of lines, 59.8% of branches, with no relevant drop.
  - Storage package plus `StorageView`: 85.4% of lines (1220/1429). `DirectorySizer` and `StorageInsights` are at 100%, `StorageView` 94%, `StorageService` 92%.
  - Lowest: `WindowsStorageApi` 38% and `VolumeProbe.NioProbe` 7%. These are the native and fallback paths that only real drives reach. They are covered by the real check below.

## Real check, read only (2026-12-04, `scripts/storage-real-check.ps1`)
- Setup:
  - 23 installed games, found by the normal detectors without opening the GameOrbit database.
  - 3 drives, all NVMe/SATA SSDs on NTFS: `C:`, `D:` and `E:`.
- Measured sizes:

  | Platform | Games | Measured | Manifest |
  |---|---|---|---|
  | Steam | 15 | 667.1 GB | 667.0 GB; largest gap 1‰ |
  | Epic | 1 | 103.4 GB | 0‰ |
  | Loading Bay | 1 | 80.3 GB | — |
  | Riot | 3 | 65.9 GB | — |
  | Roblox | 1 | 1.5 GB | — |
  | Xbox / Store | 2 | 0.3 GB | — |

- Three independent measurements, compared:
  - Native Win32, NIO and PowerShell give the same bytes.
  - Earlier Riot gaps (+64 KB) came from a running Riot Client writing files. They vanished on a rerun.
  - One Store app showed native 79,401,298 B against NIO 79,548,653 B. The 147,355 B difference is exactly its 43 hard-linked duplicates, checked with `fsutil file queryfileid`. The native walk is correct: it counts each file once.
- No junction was followed, no folder was denied, and nothing was double counted. The drive bars kept every game inside its own drive, with "other files" between 0 and 100% and marked as an estimate.
- Timing (16 logical CPUs):

  | Step | Time |
  |---|---|
  | Detectors | 1.4 s |
  | Volume listing | 0.12 s |
  | Forced refresh, scheduler only | 0.74 s (7 walks, 31,907 files, 1.0 s of process CPU) |
  | Warm cache | 35 ms, 0 walks |

  The refresh's heap went from 2 MiB to a peak of 7 MiB. The file metadata was already warm from the comparison pass, so a truly cold disk will be slower.
- Packaged app (portable copy, `LOCALAPPDATA` pointed at a temporary profile, Library page, 300 s):

  | Point | Working set | Private | CPU |
  |---|---|---|---|
  | Start (1 s) | 147 MiB | 162 MiB | 2.2 s |
  | End (300 s) | 233 MiB | 251 MiB | 11.7 s total |

  Disk reads totalled 14 MB. No `storage-cache` folder was created: Storage does no work until its page is opened.

## Package
- Built with `.\scripts\build-portable-staged.ps1 -OutputDir dist-beta3-storage-test`.
- The zip's SHA-256 matches `SHA256SUMS.txt`: `ef107ef4…e40a0`.
- The jar contains `StorageView` and the 46 classes of the `storage` package.
- Executable: `dist-beta3-storage-test\app-image\GameOrbit\GameOrbit.exe`.

## Not verified / limitations
- The packaged Storage page was checked on screen by the maintainer (round 3), not by an automated desktop test; `WindowTest` covers it with fake drives.
- Only NTFS SSDs exist here. HDD, removable, exFAT/FAT, network drives and a real screen reader are untested.
- The NIO fallback does not deduplicate hard links, because Windows gives no `fileKey`. The native walk does.
- Rockstar is shown only via Steam or Epic, or as a manual game.
- "Open in the platform" works only for Steam and the Microsoft Store.
- Minecraft Java counts the whole `.minecraft` folder. It is shown as user data, not as removable game files.
- Bedrock under `WindowsApps` usually shows "No access".
- Hard links are deduplicated only within one game folder.
