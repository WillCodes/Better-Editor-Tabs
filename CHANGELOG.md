<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# Better Editor Tabs Changelog

## Unreleased

## 1.1.0 - 2026-12-14

### Added

- Tab groups follow the IDE's working contexts: they are saved and restored with a context, on a branch switch (with *Restore
  workspace on branch switching* on) and with *Save Context* / *Load Context*, detached windows included.
- *Apply Auto-Group Rules* (**Window ▸ Editor Tabs ▸ Tab Groups**) and an *Apply to Open Tabs* button in the group popup's rule
  editor run the rules over tabs that are already open.

### Changed

- In Left and Right tab placements, a dragged group leaves a placeholder the size of its header instead of a whole row.
- With alphabetical sorting on, a tab that joins a group takes the group's last place when sorting is turned off, and an empty
  group's header goes back to its own place.
- In a scrolled strip, the group stays in view after you add a tab to it, while its popup is open, and after ungroup, stash or
  delete, instead of the strip scrolling back to the selected tab.

### Fixed

- A tab released on its own editor left its group and could be put into another one; a tab dropped onto another split's editor no
  longer triggers auto-group rules or linked groups.
- A tab could not be dropped into a group between other collapsed or empty groups when pinned tabs have a row of their own or the
  strip wraps.
- A partly expanded group stays partly expanded when dragged to another place, split or window; a group or tab from another split
  can be dropped between two group headers.
- Left and Right placements: the strip no longer shrinks, and a long group name no longer overhangs the editor, while a drag hides
  every tab; group headers no longer cover a pixel of the neighbouring tab or the strip's border.

## 1.0.0 - 2026-11-17

### Added

- Tab groups: named, coloured groups of editor tabs, created from the tab context menu or a right click on the free tab strip.
- Collapse and expand groups by clicking their header, with an animation; a hover list of a collapsed group's tabs; a partial
  expand that shows only the file you navigate to.
- Drag tabs into and out of groups, and drag whole groups by their header, within a split, to another split, onto an editor edge
  (new split) or out of the window (new window); hold Ctrl to copy.
- Linked groups across splits and detached windows, sharing name, colour and rule.
- Stash groups and restore them later with *Restore Tab Group…*; *Reopen Closed Tab* brings back a deleted or stashed group.
- Auto-group rules by module, directory or regex, with a live preview.
- Group-aware close actions, tab limit, alphabetical sorting and tab list; every tab placement; single-row and multi-row tabs.
- Actions under **Window ▸ Editor Tabs ▸ Tab Groups** (no default shortcuts) and a settings page at
  **Settings ▸ Editor ▸ General ▸ Editor Tabs - Groups**.
- Groups are saved per project in the workspace file.
- Requires IntelliJ Platform 2026.2 or later with the New UI; with the Classic UI the plugin stays inactive and says so once.
