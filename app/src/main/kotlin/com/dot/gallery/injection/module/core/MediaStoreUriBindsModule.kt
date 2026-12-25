package com.dot.gallery.injection.module.core

import com.dot.gallery.feature_node.data.repository.MediaStoreUriRepository
import com.dot.gallery.feature_node.data.repository.MediaStoreUriRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.Reusable
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class MediaStoreUriBindsModule {

    @Binds
    @Reusable
    abstract fun bindMediaStoreUriRepository(
        implementation: MediaStoreUriRepositoryImpl,
    ): MediaStoreUriRepository
}
