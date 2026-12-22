# Field

Outline appearance; label is `mat-label`, never a placeholder; placeholder only for a format example ("1234567-8").

Inputs added 2026-12-21: `required` (true / false forces the asterisk; unset follows `Validators.required`) and `infoTip` (a translation key: a `bba-info-tip` as the field's end icon, outside the label because a label takes no pointer events). `bba-money-input`, `bba-date-input`, `bba-select` and `bba-combobox` take `required` the same way; `bba-money-input` takes `infoTip` too

**Wraps:** `MatFormField`

**Replaces in the prototype:** 14 field wrappers

Angular component `bba-field` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
