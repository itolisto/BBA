# BR-AUTH: Authentication and sessions

Session mechanics (cookies, 15 min access token, 4 h idle and 8 h absolute limits, CSRF) are decided in ADR-0006 and are not repeated here. Profiles and permissions are BR-APR-005 and BR-APR-006.

Words used here: a **person** is whoever holds an email and a password; a **user** is that person inside one company (tenant), with a profile and an active flag (glossary: `identity`, `user`).

Not adopted yet, from ADR-0006's list of candidates: TOTP MFA for sensitive profiles, a 5-minute re-authentication proof for sensitive operations, global sign-out on termination. The user left MFA for a later slice (2026-11-11).

### BR-AUTH-001: Sign-in by a platform-wide unique email
| Field | Value |
|---|---|
| Statement | A person signs in with an email address that is unique across the whole platform, compared after trimming and lower-casing; the email and its password identify the person, not a company. |
| Source | User decision (Mauricio, 2026-11-11), revised by the user on 2026-11-12: the first answer also took the company from the email, which BR-AUTH-005 replaces. The prototype differs: `findUser28` L6897 matches the typed value against the user's code, name or email |
| Status | Confirmed |
| Enforced by | UC-AUTH-001 (steps 4 and 6; E1). The uniqueness half has no use case yet: nothing creates a person in the first slice, so only the database constraint holds it (gap until user management is written) |
| Related / Conflicts | BR-AUTH-005, BR-AUTH-004. ADR-0004 (amended 2026-11-12: the person and the password live outside tenant RLS) |
| Last reviewed | 2026-11-12 |

### BR-AUTH-002: Password policy
| Field | Value |
|---|---|
| Statement | A password has at least 10 characters and is different from the person's last 5 passwords. |
| Source | User decision (Mauricio, 2026-11-11), from ADR-0006's candidates. The prototype asks 4 characters for a temporary password (`bba29SaveUser` L7012); not ported |
| Status | Confirmed |
| Enforced by | none yet (gap accepted by the user, 2026-11-12: no use case in the first slice sets a password, and seeds generate compliant ones). To be enforced by the change-password and reset-password use cases of UC-AUTH |
| Related / Conflicts | BR-AUTH-006 (who may change it), BR-AUTH-005. UC-AUTH-001 bounds the password input at 128 characters; the policy must not allow more |
| Last reviewed | 2026-11-13 |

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
| Source | Prototype: one message for all failures (L6900); `findUser28` L6897 skips inactive users. The message also names an "inactive profile", which no prototype code checks; not ported. The company case follows from BR-AUTH-005 |
| Status | Draft |
| Enforced by | UC-AUTH-001 (E1) |
| Related / Conflicts | BR-AUTH-001, BR-AUTH-003, BR-AUTH-005 |
| Last reviewed | 2026-11-12 |

### BR-AUTH-005: One person, several companies
| Field | Value |
|---|---|
| Statement | A person can be a user of more than one company, with a separate profile and active flag in each; a session belongs to exactly one company, which the person chooses at sign-in among the companies where they are an active user. |
| Source | User decision (Mauricio, 2026-11-12): "it won't be the standard but it can happen" (for example an outside accountant serving two tenants) |
| Status | Confirmed |
| Enforced by | UC-AUTH-001 (step 8, A1, E1). Adding a person to a second company and switching company inside a session have no use case yet |
| Related / Conflicts | BR-AUTH-001, BR-APR-005 (the profile is per company). ADR-0004: the company of every request still comes only from the token; the choice at sign-in is checked against the person's active users (amended 2026-11-12) |
| Last reviewed | 2026-11-12 |

### BR-AUTH-006: Only the person changes their password
| Field | Value |
|---|---|
| Statement | A password is set or changed only by the person it belongs to, either through a reset link that person requests or by changing it while signed in; no company administrator and no other user can set or reset it. |
| Source | User decision (Mauricio, 2026-11-13): "only the user can reset his password now by requesting a link or changing it once inside the app". It follows from BR-AUTH-005: the password belongs to the person, not to a company, so an administrator of one company who could reset it would get into that person's user in another company. The prototype differs: an administrator types a temporary password for the user (`bba29SaveUser` L7012); not ported |
| Status | Confirmed |
| Enforced by | none yet (gap: neither flow is in the first slice; passwords come only from `db/seeds`). To be enforced by the change-password and reset-password use cases of UC-AUTH. The reset link needs outgoing email, which is not designed |
| Related / Conflicts | BR-AUTH-002 (the policy the new password must meet), BR-AUTH-005, BR-AUTH-004 (asking for a link must not reveal whether an email is registered) |
| Last reviewed | 2026-11-13 |
