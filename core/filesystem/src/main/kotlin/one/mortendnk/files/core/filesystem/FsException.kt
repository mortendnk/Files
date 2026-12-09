/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import java.io.IOException

/**
 * Every provider maps its library specific errors onto these types, so that the UI can show one
 * clear message per failure kind ("authentication failed", "host not reachable", ...) without
 * knowing which provider was involved.
 */
sealed class FsException(message: String, cause: Throwable? = null) : IOException(message, cause) {

    class NotFound(val path: String, cause: Throwable? = null) : FsException("Not found: $path", cause)

    class AlreadyExists(val path: String, cause: Throwable? = null) :
        FsException("Already exists: $path", cause)

    class AccessDenied(val path: String?, cause: Throwable? = null) :
        FsException("Access denied: ${path ?: ""}", cause)

    class NotADirectory(val path: String) : FsException("Not a directory: $path")

    class IsADirectory(val path: String) : FsException("Is a directory: $path")

    class DirectoryNotEmpty(val path: String, cause: Throwable? = null) :
        FsException("Directory not empty: $path", cause)

    class InvalidName(val name: String) : FsException("Invalid file name: $name")

    /** A name or path from an untrusted source would leave its target directory (path traversal). */
    class UnsafePath(val path: String) : FsException("Unsafe path rejected: $path")

    class NoSpace(cause: Throwable? = null) : FsException("Not enough storage space", cause)

    class ReadOnly(val path: String?) : FsException("Read-only file system")

    class Unsupported(operation: String) : FsException("Not supported: $operation")

    class AuthenticationFailed(cause: Throwable? = null) : FsException("Authentication failed", cause)

    class HostUnreachable(val host: String, cause: Throwable? = null) :
        FsException("Host not reachable: $host", cause)

    class Timeout(cause: Throwable? = null) : FsException("Operation timed out", cause)

    /** Connection lost while an operation was running. Retrying after reconnect is safe. */
    class ConnectionLost(cause: Throwable? = null) : FsException("Connection lost", cause)

    /** SSH host key seen for the first time; the user must confirm the fingerprint. */
    class HostKeyUnknown(val host: String, val keyType: String, val fingerprint: String) :
        FsException("Unknown host key for $host")

    /** SSH host key differs from the stored one: possible man-in-the-middle attack. */
    class HostKeyChanged(val host: String, val keyType: String, val fingerprint: String, val storedFingerprint: String) :
        FsException("Host key changed for $host")

    /** TLS certificate not trusted by the system and not yet accepted by the user. */
    class CertificateUntrusted(
        val host: String,
        val sha256Fingerprint: String,
        val subject: String,
        val issuer: String,
        val notAfter: Long,
        /** Fingerprint stored earlier if the certificate changed, otherwise null. */
        val previousFingerprint: String?,
        cause: Throwable? = null,
    ) : FsException("Untrusted certificate for $host", cause)

    class PasswordRequired(val path: String) : FsException("Password required: $path")

    class WrongPassword(val path: String) : FsException("Wrong password: $path")

    /** Archive exceeds safety limits (compression ratio or size above free space). */
    class ArchiveBomb(val uncompressedSize: Long, val ratio: Double) :
        FsException("Archive expands to $uncompressedSize bytes (ratio ${"%.0f".format(ratio)})")

    class Corrupt(message: String, cause: Throwable? = null) : FsException(message, cause)

    class Generic(message: String, cause: Throwable? = null) : FsException(message, cause)
}
