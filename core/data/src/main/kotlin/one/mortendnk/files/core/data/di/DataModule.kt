/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.di

import dagger.Binds
import dagger.multibindings.IntoSet
import one.mortendnk.files.core.data.connections.RoomTrustStore
import one.mortendnk.files.core.data.files.ArchiveFileSystemFactory
import one.mortendnk.files.core.data.files.DocumentFileSystemFactory
import one.mortendnk.files.core.data.files.RemoteFileSystemFactory
import one.mortendnk.files.core.data.files.RootFileSystemFactory
import one.mortendnk.files.core.security.TrustStore

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import one.mortendnk.files.core.common.AppDispatchers
import one.mortendnk.files.core.data.files.FileSystemFactory
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.filesystem.FileOperations
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindings {
    /** Factories are contributed by the remote/archive/root/document modules via @IntoSet. */
    @Multibinds
    abstract fun fileSystemFactories(): Set<FileSystemFactory>

    @Binds @IntoSet
    abstract fun remoteFactory(f: RemoteFileSystemFactory): FileSystemFactory

    @Binds @IntoSet
    abstract fun archiveFactory(f: ArchiveFileSystemFactory): FileSystemFactory

    @Binds @IntoSet
    abstract fun rootFactory(f: RootFileSystemFactory): FileSystemFactory

    @Binds @IntoSet
    abstract fun documentFactory(f: DocumentFileSystemFactory): FileSystemFactory

    @Binds
    abstract fun trustStore(store: RoomTrustStore): TrustStore
}

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun dispatchers(): AppDispatchers = AppDispatchers()

    @Provides
    @Singleton
    fun fileOperations(registry: FileSystemRegistry): FileOperations = FileOperations(registry)
}
