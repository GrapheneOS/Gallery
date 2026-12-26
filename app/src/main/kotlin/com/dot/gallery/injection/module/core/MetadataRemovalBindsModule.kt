package com.dot.gallery.injection.module.core

import com.dot.gallery.feature_node.data.repository.MetadataRemovalRepository
import com.dot.gallery.feature_node.data.repository.MetadataRemovalRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class MetadataRemovalBindsModule {

    @Binds
    @Singleton
    abstract fun bindMetadataRemovalRepository(
        implementation: MetadataRemovalRepositoryImpl,
    ): MetadataRemovalRepository
}
