# SFTP

**Upstream:** sshj with `PromiscuousVerifier`.

**Here:** sshj 0.50 with host key trust on first use.

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | **Critical:** `SSHClient().apply { addHostKeyVerifier(PromiscuousVerifier()) }` accepts every host key. Anyone on the network path can impersonate the server and capture the password. | Host keys checked against keys the user accepted (Room, per host/port/key type, SHA-256). Unknown → `HostKeyUnknown` with fingerprint; different → `HostKeyChanged` with old and new fingerprint. The connection is aborted in both cases; only an explicit user decision stores a key. |

## Hardening here (independent of upstream behaviour)

- Writes split into 32 KiB SSH_FXP_WRITE requests (16 in flight); OpenSSH and MINA reject larger packets.
- Append writes at the current file size (SSH_FXF_APPEND is ignored by several servers).
- Replacing rename via `posix-rename@openssh.com`, v5 `RENAME_OVERWRITE`, or move-aside-and-restore.
- Keep-alive every 30 s; idempotent operations reconnect once after a dropped session.
- Symlink creation not offered: OpenSSH swaps the SSH_FXP_SYMLINK arguments relative to the spec.
- Private key and passphrase stored only encrypted (Keystore AES-GCM), never logged.

## Tests

`SftpContractTest` (embedded MINA SSHD): contract plus unknown host key, changed host key, wrong
password, unreachable host, reconnect after the server dropped the session. `OpenSshContractTest`
against OpenSSH in Docker, including public key login.
