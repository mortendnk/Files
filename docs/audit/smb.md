# SMB

**Upstream:** smbj 0.11.5 (newer versions avoided because of an anonymous-login regression) and
smbj-rpc for share listing; `SMBClient()` with default configuration.

**Here:** smbj 0.15.0, smbj-rpc 0.12.13 (with Android Guava and a current commons-lang3).

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | `SMBClient()` is created with the default `SmbConfig`: message signing is not required, so an active attacker can modify traffic. | Signing required by default; a per-connection option relaxes it to "enabled" for old NAS firmware (with a warning). Optional SMB3 encryption. |
| 2 | smbj pinned to 0.11.5 to avoid the anonymous-login regression of later versions. | smbj 0.15.0 with explicit `AuthenticationContext.guest()` / `anonymous()`, covered by `SambaContractTest.guestCanUsePublicShare`. |
| 3 | smbj-rpc requests commons-lang3 3.4 (CVE-2025-48924). | commons-lang3 3.22.0 required; Guava Android flavour. |

## Hardening here (independent of upstream behaviour)

- Dialects pinned to SMB 2.0.2 – 3.1.1 (smbj never speaks SMB 1); DFS referrals disabled so a share cannot redirect to another host.
- Share names and listing entries validated through `FsPath.child`; `$` shares and non-disk shares hidden.
- Server side copy within a share (FSCTL_SRV_COPYCHUNK).

## Tests

No embedded SMB server exists for the JVM, so SMB runs only against Samba in Docker
(`SambaContractTest`, CI job `contract`): full contract, share listing including a share with
non-ASCII name, guest access, wrong password.
