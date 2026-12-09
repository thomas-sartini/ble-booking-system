package ch.hslu.blebooking.mobile.di

import android.content.Context
import android.os.Build
import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.api.main.MobileCoreFactory
import ch.hslu.blebooking.mobile.device.AndroidDeviceKeyProvider
import ch.hslu.blebooking.mobile.ble.connection.AndroidBleManager
import ch.hslu.blebooking.mobile.storage.AndroidSecureStorage
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
class MobileCoreModule {
    @Provides
    @Singleton
    fun provideBleManager(@ApplicationContext context: Context): BleManager = AndroidBleManager(context)

    @Provides
    @Singleton
    fun provideSecureStorage(
        @ApplicationContext context: Context
    ): AndroidSecureStorage {
        return AndroidSecureStorage(context)
    }

    @Provides
    @Singleton
    fun provideDeviceKeyProvider(@ApplicationContext context: Context): DeviceKeyProvider =
        AndroidDeviceKeyProvider(context)

    @Provides
    @Singleton
    fun provideMobileCoreApi(
        storage: AndroidSecureStorage,
        deviceKeyProvider: DeviceKeyProvider,
        bleManager: BleManager
    ): MobileCoreApi {
        return AndroidMobileCore(
            MobileCoreFactory.create(
                storage, deviceKeyProvider, "${Build.MANUFACTURER} ${Build.MODEL}", bleManager
            ),
            Dispatchers.IO
        )
    }
}
