/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.errors

import android.content.Context
import one.mortendnk.files.core.data.R
import one.mortendnk.files.core.filesystem.FsException

/** One clear, translated sentence per failure kind. Technical details go to "details" only. */
fun FsException.userMessage(context: Context): String = when (this) {
    is FsException.NotFound -> context.getString(R.string.error_not_found)
    is FsException.AlreadyExists -> context.getString(R.string.error_already_exists, path.substringAfterLast('/'))
    is FsException.AccessDenied -> context.getString(R.string.error_access_denied)
    is FsException.NotADirectory -> context.getString(R.string.error_not_a_directory)
    is FsException.IsADirectory -> context.getString(R.string.error_is_a_directory)
    is FsException.DirectoryNotEmpty -> context.getString(R.string.error_not_empty)
    is FsException.InvalidName -> context.getString(R.string.error_invalid_name)
    is FsException.UnsafePath -> context.getString(R.string.error_unsafe_path)
    is FsException.NoSpace -> context.getString(R.string.error_no_space)
    is FsException.ReadOnly -> context.getString(R.string.error_read_only)
    is FsException.Unsupported -> context.getString(R.string.error_unsupported)
    is FsException.AuthenticationFailed -> context.getString(R.string.error_auth_failed)
    is FsException.HostUnreachable -> context.getString(R.string.error_host_unreachable, host)
    is FsException.Timeout -> context.getString(R.string.error_timeout)
    is FsException.ConnectionLost -> context.getString(R.string.error_connection_lost)
    is FsException.HostKeyUnknown -> context.getString(R.string.error_host_key_unknown)
    is FsException.HostKeyChanged -> context.getString(R.string.error_host_key_changed)
    is FsException.CertificateUntrusted -> context.getString(R.string.error_certificate)
    is FsException.PasswordRequired -> context.getString(R.string.error_password_required)
    is FsException.WrongPassword -> context.getString(R.string.error_wrong_password)
    is FsException.ArchiveBomb -> context.getString(R.string.error_archive_bomb)
    is FsException.Corrupt -> context.getString(R.string.error_corrupt)
    is FsException.Generic -> context.getString(R.string.error_generic, message ?: "")
}
