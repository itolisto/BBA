# Sidenav

The rail's group headers and the side panel they open (ADR-0028: a non-modal disclosure, drill-in below md), with search, permission-filtered, one active entry (`aria-current`), the group of the page marked (`data-current`); the tenant's company name in the brand card.

**Wraps:** `MatSidenav`

**Replaces in the prototype:** three generations (`construirMenu`, `.v6-module`, `.v17-group`)

Angular component `bba-sidenav` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
