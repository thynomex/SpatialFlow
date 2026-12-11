package com.lumen.audio.di

import android.content.Context
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistDao
import com.lumen.audio.data.db.PendingScrobbleDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideMusicDatabase(@ApplicationContext context: Context): MusicDatabase {
        return MusicDatabase.getDatabase(context)
    }

    @Provides
    fun providePlaylistDao(database: MusicDatabase): PlaylistDao {
        return database.playlistDao()
    }

    @Provides
    fun providePendingScrobbleDao(database: MusicDatabase): PendingScrobbleDao {
        return database.pendingScrobbleDao()
    }
}
