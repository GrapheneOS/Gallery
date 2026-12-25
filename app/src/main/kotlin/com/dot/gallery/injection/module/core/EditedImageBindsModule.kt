package com.dot.gallery.injection.module.core

import com.dot.gallery.feature_node.data.repository.EditedImageRepository
import com.dot.gallery.feature_node.data.repository.EditedImageRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.Reusable
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class EditedImageBindsModule {

    @Binds
    @Reusable
    abstract fun bindEditedImageRepository(
        implementation: EditedImageRepositoryImpl,
    ): EditedImageRepository
}
