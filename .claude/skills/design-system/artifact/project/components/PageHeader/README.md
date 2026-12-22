# PageHeader

Nested pages show the trail from the nav root; top-level pages have neither (`patterns.md`).

**Variants:** title, subtitle, actions, `[back]` (an `Origin` from `backTarget`, `ui/src/lib/origin.ts`: one link row "← Volver a …" above the title, UX-2), breadcrumbs, `meta` slot

**Replaces in the prototype:** `cab()`, ~15 `*-hero` banners, breadcrumbs

Angular component `bba-page-header` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
