# PageHeader

Record and sub-pages pass `[back]`; top-level pages have none (`patterns.md`).

**Variants:** title, subtitle, actions, `[back]` (a `PageOrigin` from `OriginNav.back` of `@bba/core`: one link row "← Volver a …" above the title, UX-2), `meta` slot

**Replaces in the prototype:** `cab()`, ~15 `*-hero` banners, breadcrumbs

Angular component `bba-page-header` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
