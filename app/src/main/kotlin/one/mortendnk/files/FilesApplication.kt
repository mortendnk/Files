/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import dagger.hilt.android.HiltAndroidApp
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.data.thumbnails.ThumbnailFetcher
import one.mortendnk.files.core.data.thumbnails.ThumbnailKeyer
import javax.inject.Inject

@HiltAndroidApp
class FilesApplication : Application(), SingletonImageLoader.Factory {

    @Inject lateinit var registry: FileSystemRegistry

    override fun onCreate() {
        super.onCreate()
        one.mortendnk.files.core.filesystem.remote.CryptoProviders.install()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(ThumbnailKeyer())
                add(one.mortendnk.files.feature.viewer.ViewerSourceKeyer())
                add(one.mortendnk.files.feature.viewer.ViewerSourceFetcher.Factory())
                add(ThumbnailFetcher.Factory(this@FilesApplication, registry))
                if (android.os.Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
                add(SvgDecoder.Factory())
            }
            .crossfade(true)
            .build()
}
