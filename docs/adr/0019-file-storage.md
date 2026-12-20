# ADR-0019: File storage

- **Status:** Accepted (2026-12-04, with the use-case list of slice 12a-3: "Approved, start stage 1"; the local stand-in is the one ResidentialView runs, taken when the user asked what it uses)
- **Date:** 2026-12-04
- **Deciders:** Mauricio Flores

## Context

Slice 12a-3 stores the first files: an item's photo and its thumbnail (UC-INV-016..018; the user asked on 2026-12-04 for "thumbnails for previews and full size images when opening"). Later slices will store more (attachments of documents, scans, exports), so the mechanism is shared, not built for one use case.

Forces:

- **The wire contract is decided** (`backend/API_CONVENTIONS.md`, section 10, ADR-0009): the client asks the API for a presigned `PUT` with the type and the size declared up front, uploads to S3, then confirms; the confirm validates and attaches. Downloads are short-lived presigned `GET`s issued after the permission check. Object keys carry the tenant (ADR-0004).
- **The stack is AWS** (`docs/architecture/arquitectura-tecnica.md`): Amazon S3, encrypted with KMS, versioned, with lifecycle classes.
- **S3 is not in the database's transaction.** An upload never confirmed, a confirm that rolls back, a photo replaced or removed: each leaves an object no row needs.
- **A client can lie.** The declared type and size are the client's; the bytes are whatever was sent. A key or an upload id from another company must never be signed or attached.
- **The test clock is not the store's clock.** The API tests move the injected `Clock` (`backend/CLAUDE.md`, "Time"); S3 and its stand-in check a signature's date against the real time.
- **A local stand-in is needed** for development, the API tests and the e2e stack (ADR-0011 named MinIO; its images could not be pulled on 2026-11-13). On 2026-12-04 MinIO's own images are gone from Docker Hub (`minio/minio`: "repository does not exist"). ResidentialView runs MinIO through the community build `pgsty/silo` (`RELEASE.2026-09-16T00-00-00Z`, the same tag in its e2e stack). That tag resolves on the registry, and a spike in the session scratchpad passed every check the slice needs: a presigned `PUT` stores only the key, type and length it was signed for, and a tampered signature, another `Content-Type`, a longer body, an expired URL and another key in the path are each refused with nothing stored; `HEAD` returns the size and type; a ranged `GET` returns the first bytes; `DeleteObject` of a missing key is not an error; a bucket CORS rule answers the preflight of `http://localhost:4200` and `http://localhost:14200` and refuses another origin. Versity S3 Gateway (v1.11.0) and RustFS (v1.0.7) passed the same checks and are the fallbacks if the image stops being served.

## Options considered

1. **Presigned upload and download with the AWS SDK for Java v2, a stored-file register in `platform` and a nightly clean-up.** The bytes never cross the API; the register ties every object to a company, an owner and a state; what no row needs is deleted later. Cost: two calls per upload, CORS on the bucket, a table and a housekeeping step.
2. **Uploads through the API** (ResidentialView's way: a multipart `POST`, the server sniffs and stores, an upload token links it). One call, the server sees every byte. Cost: every byte of a 10 MB photo passes through an API instance and its memory; it contradicts the accepted convention of ADR-0009.
3. **Bytes in PostgreSQL (`bytea`).** No new service. Cost: the database grows with images, its backups and replicas with it, and the architecture document puts files in S3.
4. **Spring Cloud AWS instead of the SDK.** Less code for the client's setup. Cost: another framework layer and its release cycle for the three calls the slice needs.

## Decision

Option 1, with these rules:

- **Ownership.** `platform` owns the storage: the S3 client, the presigner, the table `stored_file` (tenant, RLS) and the API `platform.api.files.FileStorage`. A feature module owns what a file means (the product's photo is `inventory`'s), declares its policy (the allowed types and the size limit of each part) and serves the endpoints (`API_CONVENTIONS.md`, section 10: the confirm attaches the file, so it is the owner's resource). No feature code in `platform`: the purpose is a code the caller passes, the policy is the caller's.
- **Keys.** The server makes every key: `t/<tenant id>/<purpose>/<owner id>/<file id>`; the client never sends one. The storage refuses to sign, read or delete a key outside the bound tenant's prefix.
- **Upload.** The ask writes one `stored_file` row per part (`PENDING`, the declared type and size, the purpose, the owner, the person who asked, an expiry 15 minutes after the injected clock) and answers, per part, a presigned `PUT` that signs the `Content-Type` and the `Content-Length`, valid 15 minutes. One ask may carry several parts under one upload id (the photo and its thumbnail).
- **Confirm.** The owner's endpoint passes the upload id; the storage locks its rows, checks that they are this tenant's, this owner's and this purpose's, asked by this person, `PENDING` and not expired, then for each part reads the object's size back (`HEAD`) and its first bytes (a ranged `GET`) and checks the signature of the type (JPEG, PNG, WebP) against the declared type and the policy. Every part passes or none is attached; on a failure the objects are deleted at once and the rows stay `PENDING` until the clean-up. The parts become `ATTACHED` in the owner's transaction, with the owner's change and its audit event.
- **Release and clean-up.** A replaced or removed file becomes `RELEASED` in the owner's transaction. The nightly housekeeping (`auth.Housekeeping`, per tenant, in batches of 100) reads the rows due in one short transaction (every row `RELEASED` or `PENDING` an hour past its upload's expiry: an upload confirmed just before it expired has committed long before, and a released file's upload link, valid until that expiry, can no longer bring its object back), deletes their objects with no lock held, and deletes in another short transaction only the rows whose object went and that are still due: a crash, or an object the store would not delete, leaves a row to retry, never an object without one (db review of 2026-12-04). A company whose files cannot be purged one night does not stop the others. The purge writes no audit event (housekeeping, as the other purges). The database refuses to delete an `ATTACHED` row and to change anything of a row but its status, whatever the role.
- **Download.** A presigned `GET` of 15 minutes, signed after the owner's permission check, with its expiry in the answer; the client reads the owner again for a fresh one. Signing is local (no call to S3), so a list may carry one per row.
- **Timeouts.** A call to the store gives up after 3 s an attempt and 8 s in all, because the confirm makes its calls while it holds the owner's lock.
- **Clocks.** Expiries the application decides (`stored_file.expires_at`) come from the injected `Clock`; the presigner signs with the real time, because the store checks it.
- **Configuration.** `bba.storage.bucket`, `bba.storage.region`, and, outside AWS, `bba.storage.endpoint` (path-style) with static keys. Under `prod` the client uses the default AWS credentials chain and the application does not start without a bucket. Only `dev` and `test` create the bucket and its CORS rule at startup (from `bba.web.allowed-origins`); a deployment provisions both.
- **Local stand-in.** MinIO through `pgsty/silo:RELEASE.2026-09-16T00-00-00Z` (ADR-0011's choice, a community build of it): a `storage` service in `docker-compose.yml` (S3 on `127.0.0.1:19000` by default, moved by `BBA_S3_PORT` for the e2e project), and a Testcontainers instance shared by the API tests.
- **Library.** The AWS SDK for Java v2 (`software.amazon.awssdk:s3` with the URL-connection HTTP client), pinned in `gradle/libs.versions.toml`.

## Consequences

- New: `stored_file` and `platform.api.files.FileStorage`, the generic codes `FILE_UPLOAD_NOT_FOUND` and `FILE_NOT_UPLOADED` (`backend/ERROR_CODES.md`), a `storage` service in `docker-compose.yml` and in the e2e stack, a storage container in `test-support`, a purge step in the housekeeping, storage settings per profile.
- The bucket's CORS rule names the web's origins; a deployment adds its own. The bucket is private: every read is a presigned `GET`.
- A presigned `GET` changes on every read, so a browser does not cache an image across two reads of its owner. Accepted for the photo (a thumbnail is a few kilobytes); revisit with a stable signing time if a screen needs it.
- The read-back proves the bytes at the confirm only: a presigned `PUT` stays valid until its 15 minutes end, so the person who asked could send other bytes of the same type and length afterwards. The store serves them with the signed type (an image type, never HTML), so a browser does not run them. Accepted; a shorter upload link narrows it.
- A key the store refuses to delete every night stays first among the rows due and is logged each night; past 100 of them the purge makes no progress. An operator looks at the warning.
- The server cannot tell that a thumbnail depicts its photo; it checks each part's own type and size. Accepted: both come from one person with the right to change the owner.
- The full photo is stored as picked, with its metadata (a phone's photo may carry where it was taken). Recorded as a choice to confirm with the slice's report.
- `docs/adr/0011-dev-environment-and-tests.md`: amended with the stand-in's image. `docs/architecture/arquitectura-tecnica.md`: revision 1.20 in the same change as the implementation (the upload, the download and the clean-up, section 3.4).
- Before production: the bucket with KMS encryption, versioning, the CORS rule for the production origin, and the lifecycle classes of the architecture document; the API's role may `PutObject`, `GetObject` and `DeleteObject` on the bucket's objects and `ListBucket` on the bucket (without it S3 answers a `HEAD` of a missing key with 403, which the confirm would answer as a 503 instead of `FILE_NOT_UPLOADED`), and, with a KMS key of our own, `kms:Encrypt`, `kms:Decrypt` and `kms:GenerateDataKey` on that key; a presigned link carries the role's rights, so a browser's upload needs them too (added to the go-live list). The local stand-in cannot show either; check them on the first AWS environment.

## Amendment (2026-12-08)

Status stays Accepted. Accepted by the user on 2026-12-08 with the slice T-SUP list (answer N-14 a: a supplier's documents are PDF, JPEG, PNG or WebP up to 10 MB, and the confirm gains the `%PDF-` signature); written while designing the slice.

- **PDF.** The confirm also recognises `application/pdf`: its first bytes are `%PDF-` (`25 50 44 46 2D`), read with the 16 it already reads. As before, a type is accepted only when the owner's policy allows it for the part.
- **A PDF downloads, an image shows.** A presigned `GET` of a file whose stored type is `application/pdf` also signs `response-content-disposition=attachment`, decided by `platform` from the row's type, not by the caller; an image's link stays inline. A PDF can carry scripts and links, so the browser saves it rather than rendering it from the store's origin; the person opens it with their own reader.
- **New purposes, each declared by its owner.** `supplier-document` (a supplier's documents, UC-SUP-020..023) and `third-party-proof` (an authorised third party's proof, UC-SUP-027, UC-SUP-028), both `partners`', both PDF, JPEG, PNG or WebP up to 10 000 000 bytes (BR-SUP-020). The register's purpose code allows lower-case letters, digits and dashes only, so the slice list's `supplier_document` and `third_party_proof` are written with dashes.
- **A removed document keeps its row, not its file.** The owner's row is the record (who removed it, when and why); its file becomes `RELEASED` and the owner's reference to it is cleared in the same transaction, so the nightly clean-up deletes the object and its register row without a foreign key holding them.
- **The consequence on served bytes, restated.** The store serves an object with its signed type, an image type or PDF, never HTML, so a browser does not run it as a page; a PDF is served as an attachment.
- `docs/architecture/arquitectura-tecnica.md`, section 3.4.3, gains the PDF and the attachment disposition when the slice is merged (listed in the slice's report).

## Amendment 2 (2026-12-11)

Status stays Accepted. Taken with the 14-rest list (build stage 2 of slice 14b, gap G-14) under the user's standing decision of 2026-12-11 (the recommended option); numbered 2 at the merge of slice 14b (2026-12-11).

- **A new purpose, `invoice-support`, owned by `purchasing`.** A non-FEL document's support (UC-PAY-035..037, BR-PAY-041): PDF, JPEG, PNG or WebP up to 10 000 000 bytes, one part `file`, key `t/<tenant>/invoice-support/<supplierId>/<fileId>`. It is owned by the supplier until an invoice cites it, because an invoice posts at its insert and cannot take a file afterwards: the file is uploaded and confirmed first, then cited by the invoice's `support_file_id` (a foreign key to the register), and from then on frozen with the invoice (the invoice's guard refuses any change of the column).
- **A new purpose, `payroll-suspension-proof`, owned by `payroll` (V338 HR-1 stage 2, UC-PRL-102, 103, 108, BR-PRL-073).** An IGSS suspension's proof: PDF, JPEG or PNG up to 1 048 576 bytes (`FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED`, the type read from the stored bytes), one part `file`, key `t/<tenant>/payroll-suspension-proof/<userId>/<fileId>`. It belongs to the person who asked until the movement attaches it in its own transaction; the movement keeps the key in `proof_key` and never answers it, and the file stays attached with its movement, a withdrawn one and a replaced proof included (never released). Downloaded by `GET /api/v1/payroll/movements/{id}/proof` through `downloadLinks` (a PDF as an attachment).
- **An uncited support is released by the owner's nightly job.** A confirmed support no invoice cites, confirmed more than a day before, is released by `purchasing`'s nightly clean-up under its supplier's lock (the lock the invoice's record holds while it checks the support), and the store's purge deletes it; a cited one is never released (the foreign key would refuse its purge). The store itself still knows nothing of invoices.
- `docs/architecture/arquitectura-tecnica.md`, section 3.4.3, gains the purpose and the owner's release when the slice is merged (listed in the slice's report).

## Amendment 3 (2026-12-11)

Status stays Accepted. Slice 23d, ADR-0026 (Accepted, the user, 2026-12-12).

- **A server-side write: `FileStorage.put(tenant, purpose, ownerId, askedBy, name, contentType, path)` and `FileStorage.releaseOwned(purpose, ownerId)` (lets go of the attached files an earlier attempt of a job left)**, for a file the server builds (the company's export). Three steps with no connection held across the upload: a transaction commits the `PENDING` row (key `t/<tenant>/<purpose>/<owner>/<id>`, expiry an hour on), the object is written with the server's own client outside any transaction, a second transaction attaches the row. The register's checks and the guard are the same; a failed write deletes the row. The bytes never pass through the browser. A new purpose `company-export`, owned by `org`, type `application/zip`, read back by the presigned `GET` as an attachment.
- `docs/architecture/arquitectura-tecnica.md`, section 3.4.3, gains the server write now that ADR-0026 is accepted (2026-12-12).

## Amendment 4 (2026-12-20)

Status stays Accepted. T-ASOC S5 (the association's lot return, UC-ASO-065).

- **2026-12-20: XLSX joins the typed list.** The confirm recognises a ZIP's local header (`PK\x03\x04`) as `FileStorage.XLSX`, and, as always, only where the owner's policy lists the type: the association's lot return is the one policy that does (a ZIP sent under a JPEG, PNG, WebP or PDF policy is refused, its object deleted; a test holds it). The header proves only a ZIP, so `platform`'s `XlsxReader` is the gate before any byte is trusted as a workbook: at most 32 MiB in, 1 000 entries, a ratio of at most 100 times (a part past 1 MiB, and the whole) read from the central directory before anything is inflated, 64 MiB inflated as it streams (an archive that lies about its size stops there), no ZIP64, encryption or method but stored and deflate, no document type or entity, and both `[Content_Types].xml` and `xl/workbook.xml` present (a plain ZIP or a docx is not a workbook). Every refusal reaches the lot return as the cell code `NOT_XLSX` (or `NO_SHEET`, `TOO_MANY_ROWS`, `EXTRA_COLUMN`), inside `ASO_LOT_RETURN_INVALID`.
