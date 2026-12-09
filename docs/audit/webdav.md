# WebDAV

**Upstream:** dav4jvm pinned to a commit (no published release), OkHttp.

**Here:** OkHttp 5 with a small, explicit WebDAV client (PROPFIND, GET with Range, PUT, MKCOL,
DELETE, MOVE, COPY). Decision recorded in `docs/DECISIONS.md`: dav4jvm has no stable published
release; the subset needed here is small and fully under test.

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | dav4jvm is used from a pinned commit without a published release. | Own client on OkHttp for the small subset needed (see `docs/DECISIONS.md`). |
| 2 | `BasicDigestAuthHandler` answers Basic challenges regardless of scheme, so the password is sent readable over plain HTTP. | Basic only over HTTPS unless the user explicitly allowed it for this connection after a warning; Digest (MD5, SHA-256, `-sess`, qop=auth) preferred; wrong credentials fail after one attempt. |

## Hardening here (independent of upstream behaviour)

- TOFU certificate pinning as for FTPS (self-signed NAS certificates usable without disabling checks).
- PROPFIND XML parsed with DTDs disallowed, external entities off, secure processing on (no XXE).
- Non-empty folders are not deleted (WebDAV DELETE would be recursive); recursion is explicit in `FileOperations`.
- Uploads streamed with chunked transfer encoding and pre-emptive credentials (a streamed body cannot be replayed after a 401); `If-None-Match: *` for create-only.
- Servers ignoring `Range` (200 instead of 206) are handled by skipping client side.
- `href` values must lie below the base path; decoded segments validated through `FsPath.child`.

## Tests

`WebDavContractTest`, `WebDavBasicAuthTest`, `WebDavHttpsTest` against an in-test WebDAV server
(Digest/Basic, HTTPS with generated certificate). rclone and Apache mod_dav (Basic and Digest,
HTTP and HTTPS) in Docker.
