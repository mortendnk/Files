# FTP / FTPS

**Upstream:** commons-net `FTPClient`/`FTPSClient`; explicit and implicit FTPS.

**Here:** commons-net 3.13 with strict certificate handling.

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | **Critical:** `createClient` configures no trust manager. commons-net's default trust manager for `FTPSClient` only checks the certificate's validity period, and endpoint checking is off by default: any certificate from anyone is accepted and the hostname is never verified, so FTPS gives no protection against an active attacker. | `TofuTrustManager`: system trust store with hostname verification first; otherwise only a certificate the user pinned (SHA-256) is accepted. Unknown or changed certificates abort the handshake with `CertificateUntrusted` (subject, issuer, expiry, fingerprint, previous fingerprint). |

## Hardening here (independent of upstream behaviour)

- Metadata commands serialized on one connection; each transfer uses its own connection, so browsing works during downloads.
- Reply text inspected to tell "not found" from "denied" (both are 550).
- Replacing rename via move-aside, rename, delete, with restore on failure.
- Plain FTP allowed (some devices only speak FTP) but the connection editor warns that the password is sent in clear text.
- MLSD preferred over LIST parsing; listing names validated through `FsPath.child`.

## Tests

`FtpContractTest` / `FtpsExplicitContractTest` (embedded Apache FtpServer with a certificate
generated at test time): contract, wrong password, untrusted certificate, changed certificate.
vsftpd in Docker for plain, explicit and implicit FTPS.
