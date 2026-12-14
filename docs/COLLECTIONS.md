# Collections and game details (Beta 6)

## Sidebar

The **Collections** section sits in the sidebar between the fixed pages and the platforms. It can be collapsed
(remembered) and scrolls with the rest of the sidebar. **+** opens a menu: *New collection…*, *New smart
collection…* and the ready-made smart collections. Each entry shows its icon, color dot, game count and, when
pinned, comes first (bold). Right-click (or the context-menu key) on an entry: rename, icon, color, pin/unpin,
duplicate, edit rules (smart), delete (with confirmation; games, sessions and files are never touched).

Reordering: drag an entry onto another, or **Alt+↑/↓** on the focused entry.

## Manual collections

* A game can be in **any number** of collections; membership is by the game's stable id, so renaming a game or a
  rescan never loses it. Adding a game that is already there does nothing (no duplicates).
* Add games:
  * the game's context menu › **Add to collection** (a check per collection; unchecking removes, with undo), or
    *New collection with this game…*;
  * **drag** a cover (or a multi-selection) onto a collection in the sidebar;
  * the selection bar's **Add to collection** button.
* Multi-select on the library: **Ctrl+click** toggles, **Shift+click** selects a range, **Ctrl+Space** toggles the
  focused tile, **Ctrl+A** selects everything shown, **Esc** clears. A plain click still opens the game.
* On a collection page:
  * the sort list gets **Collection order** (the default there, with "any installation" so nothing is hidden);
  * drag a cover onto another to move it, or **Alt+←/→** on the focused cover;
  * **Delete** (or the context menu / selection bar) removes from the collection, and an **Undo** bar stays for
    10 seconds and restores both membership and position.
* Empty collections explain how to add games.

## Smart collections

Rules are evaluated from what GameOrbit already has in memory (library, sessions, install state, edited details) —
no polling and no database query per rule. They refresh when the library or sessions change, and once an hour for
date-relative rules ("played in the last 7 days").

* **Match** all rules (AND) or any rule (OR); up to 20 rules.
* Fields and operators (in the redesigned themed editor `SmartRulesDialog`):

  | Field | Operators |
  |---|---|
  | platform, installation state, favorite | is, is not |
  | total playtime (hours), playtime in period (hours) | more than, less than |
  | last played | within N days, before N days, never |
  | date added | within N days |
  | game name, genre | contains, does not contain (case ignored; the edited and the detected name both count) |

* The redundant *Already played* (`PLAYED`) rule was removed from selectable UI options and presets (replaced by `HOURS > 0` in presets) while remaining supported internally for backward compatibility with previously saved collections.
* **Sort** by name, total playtime, playtime in the period, last played or date added; **period** 7 days, 30 days
  or this month (the period selector is shown only when period sorting or a period-playtime rule is selected); **limit** 0 (none) to 500.
* Normal collection dialogs (create, rename, duplicate) and the smart collection editor share `GameOrbitDialog`'s themed modal card shell (dark, light, and custom accent colors, keyboard Enter/Escape, initial focus, and blank-name validation).
* Presets: recently played, played in the last 7 / 30 days, most played (top 20), never played, not played for
  30 days, installed, uninstalled with history, Steam, Epic Games, Riot Games, Xbox, local games.
* Games can't be added to a smart collection by hand; trying shows a short explanation.

## Game details

Game menu › **Edit details…**: display name, genre, developer, publisher, release year (1950–2100) and description
(up to 2000 characters). The detected name is kept and shown as "detected as …" on the details page; **Restore
detected details** clears the edits. Edited details are stored apart from the detected game, so **rescans never
overwrite them**. The display name is used on covers, search, sorting and artwork searches (it is tried first, the
detected name second). Custom artwork and **Restore original artwork** work as before.

Artwork matching also accepts the same title written differently — `&`/`and`, a leading "The", roman numerals
(II–XVI; "X" is left alone) — and store editions ("Game of the Year", "Deluxe", "Definitive", "- PC", …). Add-ons,
soundtracks, upgrades and spin-offs are still rejected.

## Storage (SQLite schema v3)

Migration v2 → v3 only **adds** tables; nothing existing changes, it is idempotent (`IF NOT EXISTS`), and a backup
of the database is taken before migrating a database that has data.

```sql
collection(id PK, name, kind CHECK IN ('manual','smart'), icon, color, position, pinned, rules, created)
collection_game(collection_id → collection ON DELETE CASCADE, game_id → game ON DELETE CASCADE,
                added, ord, PRIMARY KEY(collection_id, game_id))       -- unique membership
game_meta(game_id PK → game ON DELETE CASCADE, display_name, genre, description, developer, publisher, release_year)
```

Foreign keys are enforced. Deleting a collection removes only its membership rows; removing a game from the library
removes its memberships and details. Restoring an older (Beta 5) backup brings no collections, and a database from
a newer GameOrbit is refused instead of being downgraded.

Tests: `CollectionsTest` (migration of a synthetic Beta 5 database keeping every row, persistence across restarts,
rescans, renames and missing drives, deleting a collection never touches games or playtime, removing a game,
reorder/rename/duplicate/style, undo, backup restore, a large library with many collections), `SmartRulesTest`, `TitleMatchingTest`,
`CollectionTextsTest`, and the UI test `CollectionsWindowTest` (real Ctrl+click and a real mouse drag to the
sidebar, reorder by keyboard, remove + undo, edited name on cover and details page, smart collection, pin,
duplicate, delete, restart).
