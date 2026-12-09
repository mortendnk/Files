/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import one.mortendnk.files.core.data.sharing.FileSharing

/** Access to singletons from places that are not injected (composables outside a ViewModel). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppEntryPoint {
    fun sharing(): FileSharing
}
