# ADR 0016: First-name display in git annotations

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/editor/GitAnnotationsFirstName`, `ui/editor/ShowAnnotationsAction`,
  NetBeans `AnnotationBar`

## Context

NetBeans' own blame annotations render the author column as
`AnnotationBar` decides: commit id, date and author. Users asked for the
author's first name only, which is easier to scan in a narrow editor and less
exposing on a shared screen.

`AnnotationBar` is final and has no formatter SPI or extra display field. It
also fetches blame asynchronously after the action runs, so the annotation bar
may not exist yet when the user toggles annotations.

## Decision

`GitAnnotationsFirstName` rewrites each line's private `authorShort` field when
the **Show first name in git annotations** option (IDE Extensions › Features) is
on.

The trigger is `ShowAnnotationsAction` (Toggle Annotations), after the git
action runs. Because blame is asynchronous, a bounded EDT poll waits for
`AnnotationBar.elementAnnotations`, rewrites each line, then stops. Lines are
processed in document order and the name alternates between title case and
lower case per author block as a visual hint that something changed.

Supporting rules:

- A bar's applied map is recorded, so toggling again does not redo the work.
- `ShowAnnotationsAction` sets `NAME` in its constructor. The Keymap dialog
  drops actions whose `NAME` is empty, so without it the action cannot be bound.
- Toggle Annotations has no default shortcut. It stays discoverable in
  Tools › Options › Keymap; a user shortcut belongs on this action, not on the
  IDE's own Show Annotations action, which has no listener seam.

Known limits, not to be "fixed" with machinery:

- `AnnotationBar` renders exactly `COMMIT_ID`, `DATE` and `AUTHOR`. There is no
  extra display field or formatter SPI. The Author column must be displayed;
  when it is hidden the name cannot render. Do not force
  `DisplayField.AUTHOR.visible` or write the display-field mask.
- Do not add a popup or menu item to the annotation bar, and do not install a
  global `RepaintManager`. Both were rejected as too intrusive.
- Annotations shown through the IDE's own versioning menus, or re-fetched for a
  revision, keep NetBeans formatting until Toggle Annotations is used again.
  Turning the option off leaves names on screen until the next toggle. Both are
  accepted.

## Alternatives considered

- **A formatter SPI or a new display field.** Rejected: `AnnotationBar` is final
  and offers neither; the change would be an upstream NetBeans patch.
- **Force the Author column visible.** Rejected: overrides the user's display
  settings and still does not give a first-name-only format.
- **A global `RepaintManager` or an annotation-bar popup.** Rejected: too
  intrusive for a display preference.
- **Apply on every repaint.** Rejected: blame is asynchronous and repeated work
  is wasted; the applied map makes the rewrite idempotent.

## Consequences

- The option changes the rendered name only after Toggle Annotations; other
  annotation paths keep NetBeans formatting until the user toggles again.
- Hiding the Author column disables the feature for that bar; this is accepted.
- The bounded poll must stop on its own, or toggling would leave an EDT task
  running after the bar is gone.
- The action must keep its `NAME`, or users cannot bind a shortcut at all.
