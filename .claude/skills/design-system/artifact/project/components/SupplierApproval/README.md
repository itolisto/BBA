# SupplierApproval

A showcase page: how the catalogue composes into the «Approvals» pattern of the brand book. `bba-stepper` shows the plan's steps (capture → review → approval, `backend/rules/BR-APR.md`) with the actor and time of each step.

`bba-stepper` shows the plan's steps (capture → review → approval, `backend/rules/BR-APR.md`) with the actor and time of each step. The current user's available action is one filled button ("Aprobar") with "Rechazar" as `outlined warn`; a rejection asks for a reason in an `sm` dialog. Segregation of duties (BR-APR-002) is enforced by the API; the UI explains a refusal from the error code and never hides the reason. The record stays read-only while it is in a pending state.

Static markup styled by `components/bundle.css`; the screen is not built yet.
