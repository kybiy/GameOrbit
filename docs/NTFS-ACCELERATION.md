# Faster NTFS storage analysis: feasibility (Beta 5)

**Decision: not shipped in Beta 5. The existing non-elevated walker stays the only backend.** An accelerated
backend is feasible only through an elevated, read-only helper that parses `$MFT`; that is a separate, risky
piece of work that needs its own differential test harness. Nothing here was copied from or derived from
WizTree, whose executable was not inspected (it is not installed on the development computer either).

## Evidence gathered on this computer (Windows 11, NTFS, standard user, not elevated)
| Experiment | Result |
|---|---|
| `CreateFile("\\.\C:")` with `GENERIC_READ` | **fails, error 5 (access denied)** |
| Same with query-only access (0 or `FILE_READ_ATTRIBUTES`) | opens |
| `FSCTL_ENUM_USN_DATA` on a query-only handle | **fails, error 1 (invalid function)**: read access to the volume is required |
| Current walker, 28 known folders | 24 s in total; Windows folder 16.3 s (136,230 files, 52 unreadable directories) |

So both documented enumeration routes (USN and raw `$MFT`) need administrator rights. A standard user cannot use them.

## What each route gives
- **`FSCTL_ENUM_USN_DATA`**: file reference number, parent reference, attributes, name and USN per file record.
  It returns **no file size, no allocated size and no data-run information**, and one name per record, so hard
  links are not enumerated per link. Directory totals cannot be computed from it. Sizes would need one open per
  file, which removes the speed advantage. It is a fast *namespace* listing only.
- **Raw `$MFT` read** (what fast analyzers do): the only route to sizes without opening each file. It needs a
  read-only raw volume handle (administrator) and a parser for: record fix-ups, a non-resident `$MFT` with data
  runs, `$ATTRIBUTE_LIST` for fragmented records, base/extension records, every `$FILE_NAME` (hard links with
  different parents, DOS 8.3 duplicates), `$DATA` sizes and allocated size, compressed and sparse flags, named
  streams, reparse points (junctions and symlinks must be skipped like the walker does) and WOF/CompactOS files.
  An error in any of these silently produces wrong totals, which is exactly what the accounting must never do.
- **Documented file APIs** (what the walker uses): `FindFirstFileEx`/`GetFileInformationByHandleEx` give real
  allocation and file ids without elevation, one directory at a time. Throughput is the limit, not correctness.

## Semantics that must match before any comparison
Allocated size (cluster-rounded or compressed), not logical size; hard links counted once per file id; reparse
points skipped; sparse files by allocated bytes; denied directories reported as partial, not guessed.
`GetCompressedFileSize` agrees with the walker's allocation (verified on this computer for D3DSCache).

## Requirements for a future accelerated backend
1. Optional and off by default; the walker remains the fallback and the default.
2. Elevation only through the normal UAC prompt, with a text explaining why; **GameOrbit itself is never elevated**.
3. A narrowly scoped helper process (same signed executable with a dedicated read-only mode), started with `runas`
   for one scan and exiting afterwards; no persistent service. Results come back over a pipe whose ACL only
   allows the launching user, so another process cannot feed it numbers.
4. Strictly read-only: no write access, no raw writes, no NTFS metadata changes, no `FSCTL_*` that mutates.
5. NTFS only (ReFS, FAT and exFAT fall back to the walker); Windows 10 and 11 behave the same.
6. Streaming aggregation per directory (not a full in-memory tree) and a cancellation flag checked per record.
7. A differential test harness: walker versus helper on identical synthetic NTFS volumes (VHD) containing hard
   links, junctions, sparse, compressed and fragmented files, plus the user's real folders; any mismatch beyond
   a documented tolerance blocks the release.

## Why it was not built now
It cannot be validated without administrator consent (an interactive UAC decision), the parser risk is high, and
an unreliable accelerated total is worse than a slower correct one. Cheaper, safe speedups are possible within
the current model (for example measuring two folders of an SSD in parallel) and should be measured first.
