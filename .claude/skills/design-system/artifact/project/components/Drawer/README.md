# Drawer

Slide-over for detail or edit, from the right, same a11y as the dialog.

Built as `drawerSize(width)` (`dialog.ts`) over `MatDialog`: a full-height pane `bba-drawer` pinned right, square-cornered at xs, slides in with `motion-slow`; the content is the screen's own component (title, scrolling body, a close icon button)

**Wraps:** `MatDialog`

**Replaces in the prototype:** detail panels

Angular component `bba-drawer` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
