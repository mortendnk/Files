/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import one.mortendnk.files.core.database.FilesDatabase
import one.mortendnk.files.core.security.KeystoreSecretCipher
import one.mortendnk.files.core.security.SecretCipher
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): FilesDatabase = FilesDatabase.create(context)

    @Provides fun bookmarkDao(db: FilesDatabase) = db.bookmarks()
    @Provides fun connectionDao(db: FilesDatabase) = db.connections()
    @Provides fun trustDao(db: FilesDatabase) = db.trust()
    @Provides fun photoHashDao(db: FilesDatabase) = db.photoHashes()

    @Provides
    @Singleton
    fun secretCipher(): SecretCipher = KeystoreSecretCipher()

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
