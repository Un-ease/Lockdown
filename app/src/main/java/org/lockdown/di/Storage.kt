package org.lockdown.di

import android.app.Application
import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import org.lockdown.data.FocusDb

@HiltAndroidApp
class Lockdown : Application()

@Module
@InstallIn(SingletonComponent::class)
object Storage {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): FocusDb =
        Room.databaseBuilder(context.createDeviceProtectedStorageContext(), FocusDb::class.java, "focus.db").build()

    @Provides fun clock(): Clock = Clock.systemUTC()
}
