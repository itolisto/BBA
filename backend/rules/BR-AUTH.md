# BR-AUTH: Authentication and sessions

Session mechanics (cookies, 15 min access token, 4 h idle and 8 h absolute limits, CSRF) are decided in ADR-0006 and are not repeated here. Profiles and permissions are BR-APR-005 and BR-APR-006.

Words used here: a **person** is whoever holds an email and a password; a **user** is that person inside one company (tenant), with a profile and an active flag (glossary: `identity`, `user`).

Not adopted yet, from ADR-0006's list of candidates: TOTP MFA for sensitive profiles, a 5-minute re-authentication proof for one's own sensitive operations (adopted in part on 2026-12-07 for another user's authorisation: BR-AUTH-010, BR-AUTH-011), global sign-out on termination. The user left MFA for a later slice (2026-11-11).

### BR-AUTH-001: Sign-in by a platform-wide unique email
| Field | Value |
|---|---|
| Statement | A person signs in with an email address that is unique across the whole platform, compared after trimming and lower-casing; the email and its password identify the person, not a company. |
| Source | User decision (Mauricio, 2026-11-11), revised by the user on 2026-11-12: the first answer also took the company from the email, which BR-AUTH-014 (BR-AUTH-014's successor) replaces. The prototype differs: `findUser28` L6897 matches the typed value against the user's code, name or email |
| Status | Confirmed |
| Enforced by | UC-AUTH-001 (steps 4 and 6; E1), UC-AUTH-007 (step 6: an invited email that is already a person's is that person, never a second one) |
| Related / Conflicts | BR-AUTH-014, BR-AUTH-004. ADR-0004 (amended 2026-11-12: the person and the password live outside tenant RLS) |
| Last reviewed | 2026-11-20 |

### BR-AUTH-002: Password policy
| Field | Value |
|---|---|
| Statement | A password has at least 10 characters and is different from the person's last 5 passwords. |
| Source | User decision (Mauricio, 2026-11-11), from ADR-0006's candidates. The prototype asks 4 characters for a temporary password (`bba29SaveUser` L7012); not ported |
| Status | Confirmed |
| Enforced by | UC-AUTH-010 (E2), UC-AUTH-012 (E2), UC-AUTH-013 (E3). The last 5 include the current password |
| Related / Conflicts | BR-AUTH-006 (who may change it), BR-AUTH-014. UC-AUTH-001 bounds the password input at 128 characters; the policy must not allow more |
| Last reviewed | 2026-11-20 |

### BR-AUTH-003: Lockout after failed sign-ins
| Field | Value |
|---|---|
| Statement | After 5 failed sign-in attempts from the same network address, each less than 15 minutes after the one before, sign-in from that address is refused for 15 minutes, whoever tries and whether or not the email belongs to a person. A successful sign-in does not reset the count. The attempt is claimed atomically before the password is checked, so attempts that are all in flight at the same moment cannot exceed the limit; a correct password gives its own attempt back and nothing else. |
| Source | User decision (Mauricio, 2026-11-11), from ADR-0006's candidates. Revised by the user on 2026-11-13 ("Do it by IP") and again on 2026-11-16 ("Limit by IP addresses, not by email attemps"): the count was per email alone, which let anyone who knew an email keep its owner locked out, then per email and address; it is now per address alone. The prototype has no lockout |
| Status | Confirmed |
| Enforced by | UC-AUTH-001 (E1, E2, E3) |
| Related / Conflicts | BR-AUTH-004 (counting unknown emails too keeps a lock from revealing which emails are registered). Known costs, accepted by the user: everyone behind one address (an office behind one router) shares the count, so five mistyped passwords by anyone lock all of them for 15 minutes; guessing one email's password from many addresses is not stopped by the lock, since each address gets its own 5 attempts. A success does not reset the count because the key is shared by every email: a person holding any valid account could otherwise reset it between guesses at another person's password. The address is the one the connection comes from; a forwarded header counts only when it comes from a configured proxy, otherwise each attempt could claim a new address. The reverse also holds: behind a load balancer with `bba.http.trusted-proxies` left empty, every caller shares the balancer's address and five failures by anyone lock everybody, so the setting has no default: the application does not start until a deployment names its balancers' addresses or says `none`, and the first forwarded request from an untrusted private address is logged once as a warning. Naming the wrong range is not caught by either; the go-live check is in `backend/README.md`. An IPv6 address counts by its /64 network. The limits (5, 15 and 15 minutes) are constants in the backend (`AuthPolicy`) |
| Last reviewed | 2026-11-16 |

### BR-AUTH-004: One answer for every refused sign-in
| Field | Value |
|---|---|
| Statement | Sign-in is refused for an unknown email, a wrong password, a person with no active user in any company and a company the person has no active user in, and these refusals are indistinguishable to the caller. |
| Source | Prototype: one message for all failures (L6900); `findUser28` L6897 skips inactive users. The message also names an "inactive profile", which no prototype code checks; not ported. The company case follows from BR-AUTH-014 |
| Status | Draft |
| Enforced by | UC-AUTH-001 (E1; a person invited who never set a password is refused like the others), UC-AUTH-005 (a pending user looks the same either way), UC-AUTH-007 (A1), UC-AUTH-011 (A1), UC-AUTH-015 (E4, E5: a co-signature refused gives one answer, and an unknown email is counted on its limit like a known one) |
| Related / Conflicts | BR-AUTH-001, BR-AUTH-003, BR-AUTH-014. The same idea outside sign-in: asking for a reset link answers the same whether or not the email is registered (UC-AUTH-011), and inviting an email answers an administrator the same whether or not it belongs to a person already (UC-AUTH-007, A1; ADR-0014) |
| Last reviewed | 2026-11-20 |

### BR-AUTH-005: One person, several companies
| Field | Value |
|---|---|
| Statement | A person can be a user of more than one company, with a separate profile and active flag in each; a session belongs to exactly one company, which the person chooses at sign-in among the companies where they are an active user. |
| Source | User decision (Mauricio, 2026-11-12): "it won't be the standard but it can happen" (for example an outside accountant serving two tenants) |
| Status | Superseded by BR-AUTH-014 (conflict #60, V338:Q6, 2026-12-19) |
| Enforced by | UC-AUTH-001 (step 8, A1, E1), UC-AUTH-007 (A1: a person who exists is invited to a second company), UC-AUTH-010 (A2). Switching company inside a session is UC-AUTH-020 (BR-AUTH-014) |
| Related / Conflicts | BR-AUTH-001, BR-APR-005 (the profile is per company). ADR-0004: the company of every request still comes only from the token; the choice at sign-in is checked against the person's active users (amended 2026-11-12) |
| Last reviewed | 2026-12-19 (superseded, T-UI U2) |

### BR-AUTH-006: Only the person changes their password
| Field | Value |
|---|---|
| Statement | A password is set or changed only by the person it belongs to, in one of three ways: through a reset link that person requests, by changing it while signed in, or, for a person who has never had one, through the link of an invitation to a company; no company administrator and no other user can set or reset it. |
| Source | User decision (Mauricio, 2026-11-13): "only the user can reset his password now by requesting a link or changing it once inside the app". Amended by the user's approval of the roadmap (2026-11-20): the invitation link is the third way, so an invited person does not have to know to ask for a reset before the first sign-in. It follows from BR-AUTH-014: the password belongs to the person, not to a company, so an administrator of one company who could reset it would get into that person's user in another company. The prototype differs: an administrator types a temporary password for the user (`bba29SaveUser` L7012); not ported |
| Status | Confirmed |
| Enforced by | UC-AUTH-007 (the invitation sets no password), UC-AUTH-010 (A1, A2: an invitation never touches a password that exists), UC-AUTH-012, UC-AUTH-013 |
| Related / Conflicts | BR-AUTH-002 (the policy the new password must meet), BR-AUTH-014, BR-AUTH-004 (asking for a link must not reveal whether an email is registered), BR-AUTH-007 (how long a link works) |
| Last reviewed | 2026-11-20 |

### BR-AUTH-007: A link works once, and not for long
| Field | Value |
|---|---|
| Statement | A link sent by email to set a password works once and only for a limited time: 72 hours for an invitation, 60 minutes for a reset. A new link of the same kind for the same person (and, for an invitation, the same company) replaces the one before, a password set by any way ends every live reset link of the person, and an invitation whose user was deactivated no longer works. |
| Source | Proposed with increment 1 of the roadmap and approved by the user (2026-11-20, "go with recommendation"). ADR-0014: only a hash of the link's token is stored. The prototype sends no email |
| Status | Draft |
| Enforced by | UC-AUTH-007, UC-AUTH-008 (A1: a deactivation ends the invitation's link), UC-AUTH-009 (a new invitation replaces the old), UC-AUTH-010 (E1), UC-AUTH-011 (step 6), UC-AUTH-012 (E1), UC-AUTH-013 (a change ends live reset links) |
| Related / Conflicts | BR-AUTH-006, BR-AUTH-008 |
| Last reviewed | 2026-11-20 |

### BR-AUTH-008: Limits on reset requests and password checks
| Field | Value |
|---|---|
| Statement | A network address may ask for at most 5 reset links in 15 minutes; past that, its requests are refused for 15 minutes. A person is sent at most 3 reset links in 60 minutes; further requests answer as usual and send nothing. A password typed outside sign-in (to accept an invitation with an existing password, as the current password when changing it, or again to switch company, V338:Q12) counts against a limit of the network address of its own, 5 failures in 15 minutes, separate from the sign-in lock. |
| Source | Proposed with increment 1 of the roadmap and approved by the user (2026-11-20). ADR-0014: a public endpoint that sends email can flood an inbox and spend the sender's reputation. Kept apart from BR-AUTH-003 (Confirmed, sign-in only) so a signed-in user mistyping a password cannot lock everyone behind the same address out of sign-in |
| Status | Draft |
| Enforced by | UC-AUTH-010 (E3, E4), UC-AUTH-011 (E1, A2), UC-AUTH-013 (E2), UC-AUTH-020 (E1b), designed 2026-12-19 (V338 build, T-UI U2) |
| Related / Conflicts | BR-AUTH-003 (the same counting by address, a separate count), BR-AUTH-004 (the per-person limit answers like every other request, so it reveals nothing). The figures are constants in the backend (`AuthPolicy`) |
| Last reviewed | 2026-11-20 |

### BR-AUTH-009: A company never loses its last user administrator
| Field | Value |
|---|---|
| Statement | A user cannot deactivate their own user or change their own profile, and no change may leave a company without at least one active user, who has accepted the invitation, whose profile grants `user.update`. |
| Source | Proposed with increment 1 of the roadmap and approved by the user (2026-11-20). With profiles assigned and not edited (user decision 2026-11-20), a company with no one able to manage users could not recover without platform staff, who have no tools yet |
| Status | Draft |
| Enforced by | UC-AUTH-008 (E4, E5), UC-AUTH-017 (E7, since slice 23b: an edit of a custom profile) |
| Related / Conflicts | BR-APR-005, BR-APR-006, BR-AUTH-012 |
| Last reviewed | 2026-12-11 (slice 23b: Enforced by, UC-AUTH-017); 2026-11-20 |

### BR-AUTH-010: A supervisor's co-signature, and its limits
| Field | Value |
|---|---|
| Statement | Inside a signed-in user's session (the requester), another user of the same company (the co-signer) may authorise one operation by typing their own email and password and a reason. The checks run in this order: the request and the subject, and the requester's permission for the purpose, uncounted; an email that is the requester's own, or names the requester's own person, is refused, uncounted; one attempt is claimed on each of two limits, the requester's (5 failed co-signatures by one requester, each less than 15 minutes after the one before, stop that requester's co-signature requests for 15 minutes) and the pair's (3 failed co-signatures by one requester naming one email, each less than 15 minutes after the one before, stop that requester's requests naming that email for 15 minutes; other requesters naming it are not affected); both count on the requester's person, never on the company or the session's user, so a person who works in several companies has one budget in all of them; the email counts on the person it names, so every spelling of it shares one count, and as typed when it names nobody, which stops after the same 3; the password is checked, with the same work for an unknown email; the co-signer must be an active user of the company who has accepted the invitation and whose profile grants the purpose's permission now. An unknown email, a wrong password, a person with no active, accepted user in the company and a missing permission all give one identical refusal, never the answer that ends a session. Only a co-signature that succeeds gives its attempts back. An alert, which stops nothing: 10 failed co-signatures naming one email (counted as above) by requesters of one company, each less than an hour after the one before, write one WARNING audit event in that company for its administrator, and no other for that email there in the hour that follows; each company counts only the failures made in it (user decision 2026-12-07), unlike the two limits, which follow the requester's person in every company; a stop does not count toward it, and a success does not take a failure back from it. A co-signature never counts on the sign-in lock, creates no session and touches no session. Every failure, a limit's stop included, is audited in the requester's company with the requester as actor; the typed email is never recorded. |
| Source | User decision (Mauricio, 2026-12-07) on list 12d: c-66 a (the supervisor types their credentials on the seller's screen) with its limit changed ("Conflict 1 is not approved": co-signatures stay off the sign-in lock; a limit per supervisor plus a cap per till), and ADR text C, accepted the same day. Revised by the user the same day ("C revised", after the lockout note): the limit per email is replaced by the pair's limit and the alert, and every key names the requester's person, not the company. V136's till cannot change a price (L11464) |
| Status | Draft |
| Enforced by | UC-AUTH-015 (steps 2 to 7; E2 to E6) |
| Related / Conflicts | BR-AUTH-003 (unchanged: the sign-in lock counts sign-ins only), BR-AUTH-004 (the same single answer, and unknown emails counted the same, so neither the answer nor the limit tells whether an email is registered), BR-AUTH-008 (a separate limit for one's own password), BR-AUTH-011 (the proof a success gives), BR-APR-002 and BR-APR-007 (nobody authorises their own request, the administrator included). The lockout the first text allowed (a requester who knew a supervisor's email stopped that supervisor's co-signatures for everyone with three wrong passwords, the reason BR-AUTH-003 left a per-email count on 2026-11-16) is gone with the revision: a requester stops only themselves. Guessing one supervisor's password from many tills is bounded by 3 per requester and 15 minutes, and the alert tells a company's administrator once 10 failures in that company name one email. The figures are constants in the backend (`AuthPolicy`) |
| Last reviewed | 2026-12-07 |

### BR-AUTH-011: A co-signature's proof
| Field | Value |
|---|---|
| Statement | A co-signature that succeeds leaves a proof the server holds: a random identifier that works once, for 5 minutes, only in a request of the user who asked for it, and only for the purpose and the exact values it was given (the purpose's owner states them). The operation that uses it consumes it in its own transaction, so a rolled-back operation leaves it unused; a used or expired proof, one of another purpose or other values, and one of another user or company are refused. A proof is never a session or a credential. |
| Source | User decision (Mauricio, 2026-12-07): list 12d (c-66 a) and ADR text C, accepted the same day |
| Status | Draft |
| Enforced by | UC-AUTH-015 (step 8); its consumption by UC-SAL-003 (step 8, E22, E23; TC-SAL-003-36), and who authorised a sale shown by UC-SAL-002 and UC-SAL-013 and the database (`sale_cosignature_tg` reads each proof through `co_signature_use`), slice 12d stage 3 |
| Related / Conflicts | BR-AUTH-010, BR-SAL-023. ADR-0006 as amended 2026-12-07 (the re-authentication candidate adopted in part) |
| Last reviewed | 2026-12-07 |

### BR-AUTH-012: A company's own profiles
| Field | Value |
|---|---|
| Statement | A company's profiles are the seeded ones, which never change, and the custom profiles it copies from a seeded or a custom one under a code of its own (3 to 30 characters: A-Z, digits and `_`, starting with a letter; never a code already in the company, never changed). A custom profile grants only codes the backend declares, and holds with each code the codes it needs (`receipt.create` and `receipt.void` need `sale.read` and `receipt.read`; `purchase_order.approve_unlimited` needs `purchase_order.approve`). It is renamed, edited and deactivated by its company's administrator, deactivated only while no active user (active or pending) holds it, never deleted; an inactive profile is assigned to nobody, and no user is reactivated onto one. A code the backend declares later, and a stored code it does not declare, never reach a custom profile by themselves: a copy takes the declared codes of its source at the moment of the copy. Every change is audited CRITICAL and reaches the profile's users at once. |
| Source | User, 2026-12-07 (c-137 b: the administrator copies a seeded profile and edits the copy; seeded profiles never change). The list's decisions 1 to 5 of slice 23b, taken under the standing decision of 2026-12-11: one code `profile.update` for ADMIN only; a copy of a custom profile is allowed; the dependency table of codes; new codes never reach copies; custom codes chosen by the administrator. Claude's choices (Draft): the table of needs is only the three pairs the registry already assumes, kept in `auth` (`NeededPermissions`); no `permission_code` table in the database (the registry of declared codes is checked by the service in the transaction), so that a code another module declares the same day is not refused by the database |
| Status | Draft |
| Enforced by | UC-AUTH-016 (E3), UC-AUTH-017 (E3, E5, E6), UC-AUTH-018 (E2, E3), UC-AUTH-019, UC-AUTH-007 and UC-AUTH-008 as revised (`AUTH_PROFILE_INACTIVE`); database: `profile_guard` (only custom profiles inserted, a seeded one never written by the application, no delete, id, tenant, code, origin and base never change, version up by one, no deactivation while an active user holds it), `profile_permission_guard` (a seeded profile's codes never written by the application, a permission row never updated), `app_user_profile_active_guard` (an active user never on an inactive profile), `V20261212060100__auth_custom_profiles`. The owner role (migrations, seeds, fixtures) may write a seeded profile and its codes |
| Related / Conflicts | BR-APR-005 (revised by the user's decision c-137 b), BR-APR-006 (a profile with no codes grants nothing), BR-AUTH-009 (an edit that removes `user.update` from the last administrators is refused), BR-AUTH-013 |
| Last reviewed | 2026-12-11 (slice 23b) |

### BR-AUTH-013: No escalation through a profile
| Field | Value |
|---|---|
| Statement | Whoever copies or edits a profile grants only codes they hold themselves, read inside the transaction after the locks: a copy needs every code it copies, an edit every code it adds (a code the profile already holds stays whoever edits it, and removing is always allowed). Holding `profile.update` does not by itself let anyone give a profile a code they lack. A profile never changes who may segregate what: segregation of duties stays per person (BR-APR-002, BR-APR-007), whatever a profile holds. No authorization keys on a profile's code. |
| Source | User, 2026-12-07 (c-137 b: a custom profile is a copy, never holding a code its creator lacks); the 23b list's rule BR-AUTH-013, taken under the standing decision of 2026-12-11. Claude's choice (Draft): the check on codes added rather than on the whole set, so that a restricted editor may still rename or trim a profile |
| Status | Draft |
| Enforced by | UC-AUTH-016 (E4, TC-AUTH-016-03), UC-AUTH-017 (E4, TC-AUTH-017-03); the service reads the editor's codes again after the company's user-change lock and the profile's row lock |
| Related / Conflicts | BR-AUTH-012, BR-APR-002, BR-APR-005, BR-APR-007 |
| Last reviewed | 2026-12-11 (slice 23b) |

### BR-AUTH-014: One person, several companies, and the switch
| Field | Value |
|---|---|
| Statement | A person can be a user of more than one company, with a separate profile and active flag in each; a session belongs to exactly one company. The person chooses that company at sign-in among the companies where they are an active user, or later by a switch: a signed-in person may move their session to another company where they are an active user by typing their password again. The switch starts a session in the chosen company and revokes the current one; the new session's limits start as a sign-in's. The company is taken only from the person's own active users, and every later request's tenant only from the new token (ADR-0004). A company that is not one of them is refused with one answer. Each company's log records only its own side. Whether the switch is offered depends on the person's memberships, never on a profile or a user code. |
| Source | BR-AUTH-005's part: user decision (Mauricio, 2026-11-12): "it won't be the standard but it can happen". The switch: V338 switches company inside a session (ASTRA338 L40187-40235; V338:Q6, V338 wins except invariants); its password again: user decision V338:Q12 (2026-12-19), for a session left open on a shared computer |
| Status | Confirmed: BR-AUTH-005's part by the user on 2026-11-12, the switch under V338:Q6 and its password under V338:Q12 (user, 2026-12-19) |
| Enforced by | UC-AUTH-001, UC-AUTH-004 (`companies`), UC-AUTH-007 (A1), UC-AUTH-010 (A2), UC-AUTH-020, designed 2026-12-19 (V338 build, T-UI U2) |
| Related / Conflicts | Supersedes BR-AUTH-005 (conflict #60). BR-AUTH-001, BR-AUTH-004 (the company is chosen after the password), BR-AUTH-008 (the switch's password counts against the address's password-check limit), BR-APR-005 (the profile is per company). ADR-0004: the platform read of memberships is also made inside a session, for the session's own person only |
| Last reviewed | 2026-12-19 (T-UI U2, designed and built) |

### BR-AUTH-017: A form's pickers read the lookups, not the chart or the dimension screens
| Field | Value |
|---|---|
| Statement | The accounts and dimension values a form offers in a picker or a filter are read from two lookups, never from the chart's or the dimension screens' own lists. `GET /api/v1/account-lookup` and `GET /api/v1/dimension-lookup/{kind}` are open to a session that holds the lookup code (`account.lookup`, `dimension.lookup`) **or** the screen's read code (`account.read`, `dimension.read`); without either they answer `403 AUTH_FORBIDDEN` with `params.permission` the lookup code. Holding a lookup code opens no screen and no other endpoint: the chart, an account's card, the system accounts, the account families and the dimension screens stay behind `account.read` and `dimension.read`, and a holder of the lookup code alone gets `403 AUTH_FORBIDDEN` there with the read code. **The account lookup is strict.** It answers only active posting accounts, with the fields a form needs (id, code, name, family, system roles, the three "require" flags and the three default dimensions: no balance, no movement count, no budget, no status history). A holder of `account.lookup` without `account.read` must ask a targeted question: by system role (`systemRole`), by id (`id`, one or several) or by purpose (`purpose=CONSUMPTION`, the accounts BR-INV-032's test allows); `family` and `q` only narrow a targeted question. A bare list, `family` alone or `q` alone is refused with `403 AUTH_FORBIDDEN` and `params.permission` `account.read` (the same request succeeds for a holder of `account.read`, so it is a matter of permission, not of a malformed query). A holder of `account.read` may use any filter, the bare list included. **The dimension lookup is not strict**: a company holds a handful of values of each kind and a picker needs the whole active list, so a holder of `dimension.lookup` alone may list a kind whole. It answers active values only (id, code, name) of four kinds: branches, cost centres, business lines and projects (never regions). Both lookups are read under the company's row-level security: another company's id is simply absent from the answer. A lookup serves the picker; the posting or the document that uses the value still checks it (BR-JRN-011, BR-JRN-013, BR-DIM-002, BR-INV-032). A custom profile (BR-AUTH-012) holds the lookup codes only if its copy took them, and no code needs another. |
| Source | User, 2026-12-21 (register GEN-8): the cashier and the store supervisor lose the chart and the dimension screens they held only so their forms' pickers loaded, and the lookups are the proper fix, enforced on the server; "strict" decided for the account lookup over a free list. Claude's choices (Draft): the refusal of an untargeted question is `AUTH_FORBIDDEN` (no new code; the answer depends on the user's permission, not on the shape of the request), at most 100 ids per request, and the dimension lookup left open to a list of active values |
| Status | Draft |
| Enforced by | UC-COA-010 (E1, E2), UC-DIM-005 (E1); the two refusals of the read endpoints by a lookup-only holder, UC-COA-002 (TC-COA-002-13) and UC-DIM-001 (TC-DIM-001-14). The pickers of UC-SAL-003, UC-SAL-022, UC-POS-003, UC-POS-005, UC-POS-010, UC-POS-017 and UC-INV-032 read the lookups (their amended lines); UC-CLI-001's tray opening codes are a screen decision, not this rule's |
| Related / Conflicts | BR-APR-005 (the server decides by code; a lookup code is a code), BR-AUTH-012 (a custom profile grants only declared codes; no needed pair is added for the lookups), BR-INV-032 (the test behind `purpose=CONSUMPTION`; its own checks at the request and the approval stand), BR-COA-007 (a lookup-only holder can read which account a system role names: the price of forms that post by role), BR-DIM-002 (the account's default dimensions travel with the account), BR-POS-006 and BR-POS-013 (a close's difference account and its defaults are read through the lookup), BR-PRL-055 (a precedent: a narrow lookup beside a screen's read code). No conflict found (registry searched 2026-12-21: BR-APR-005, BR-AUTH-012, BR-DIM-002, BR-INV-032, BR-COA-007 and the BR-POS rules that name a form's accounts; none grants or refuses a picker's read) |
| Last reviewed | 2026-12-21 |
