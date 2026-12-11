# Storage accounting audit (Beta 5)

What the Storage page adds up, what it can and cannot guarantee, and the tests that pin each rule. Everything is read only.

## Identity of the bar
For a volume: `used (reported by Windows) = games + graphics caches + classified folders + unclassified`, with every
term measured as **allocated bytes** (what the file system really holds). The unclassified part is the remainder and is
never negative; if the measured parts exceed `used` (compressed or shared files) the volume is flagged *overflow* and
the page says the numbers are approximate. Test: `StorageAccountingAuditTest.theNestedCategories...` (real NTFS, native walker).

## Rules and where they are tested
| Rule | Test |
|---|---|
| A folder keeps only what is not inside a measured folder within it (AppData minus Temp, browsers, caches) | `StorageBreakdownTest`, `StorageAccountingAuditTest` |
| A game installed inside Program Files is not counted in Program Files too | same |
| A graphics cache inside AppData or a game folder is counted once | `GraphicsCacheAccountingTest` |
| Games sharing or nesting a folder count once | `StorageAggregationTest` |
| Compressed files report real allocation (less than logical) | `StorageAccountingAuditTest` (NTFS `compact`) and `GetCompressedFileSize` on the real D3DSCache |
| Sparse files report only allocated ranges | `StorageAccountingAuditTest` |
| Hard links count once **inside one walk** | `DirectorySizerTest`, `StorageAccountingAuditTest` |
| Junctions and symbolic links are never followed | `DirectorySizerTest`, `FolderListingTest` cases |
| Unreadable folders make the result *partial* (a lower bound), never a total | `DirectorySizerTest`, `StorageBreakdownTest` |
| A cancelled or interrupted scan has no size (never 0 B, never a partial total) | `StorageAccountingAuditTest`, `FolderScanServiceTest` |
| A folder never measured has no size and no timestamp | `StorageBreakdownTest`, `StorageSizeTextTest` |
| Removed or disconnected drives: their games are not counted as installed; history is kept | `InstallReconciliationTest`, `RemovedGameVisibilityTest` |

## What a card shows
Allocated and logical size always refer to the same files, the whole folder as walked ("gross"). When part of it is
already counted elsewhere the card says *Exclusive: X (Y already counted elsewhere) · whole folder: A on disk · L logical*.
A partial walk is written *at least*. (`StorageSizeText`, `StorageSizeTextTest`.)

## Known limitations (not hidden)
- **Hard links shared by two separate folders** are counted in both (each walk is independent). The sum of categories can then
  exceed reality by the size of such files; the *overflow* flag and the "approximate" notice cover the extreme case. Pinned by
  `aHardLinkSharedByTwoSeparateFoldersIsCountedInBothAKnownLimitation`.
- **Unclassified** includes what Windows will not let a normal program read (System Volume Information, protected folders),
  the page file, hibernation file, shadow copies and anything not analyzed yet. It is a remainder, not a measurement.
- **Estimates**: Steam and Epic game sizes come from their manifests (logical bytes) until the folder is measured.
- **Changes during a scan**: files that vanish or grow while a folder is walked are skipped or counted as found; a rescan corrects it.
- Measurements are cached for 7 days and show their age; nothing is rescanned continuously.
- Real validation on this computer: NVIDIA, DirectX and Steam caches (logical size and file counts equal an independent PowerShell
  count; allocation equals Windows' own `GetCompressedFileSize`). AMD and Intel use synthetic folders only. WizTree was not
  available for a comparison.

## Disclosure of the hard-link overcount
Because each folder is walked independently, a file hard-linked from two measured folders (typical of Windows system
folders such as WinSxS) is counted in both. This can only make sums larger than reality, never smaller. The Detailed
analysis page states it permanently ("sums can be overcounted and are not exact totals"), every card that is partial says
"at least", and the unclassified remainder is clamped at zero with the *overflow* notice when measured parts exceed the
space Windows reports as used. No total on that page is presented as an exact figure.
