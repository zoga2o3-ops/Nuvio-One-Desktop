package com.nuvio.app.features.wetrakr

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object PlatformWeTrakrAuthPersistence : WeTrakrAuthPersistence {
    private val store = DesktopStorage.store("nuvio_wetrakr_auth")

    actual override fun read(profileId: Int): String? =
        store.getString(ProfileScopedKey.of("wetrakr_auth", profileId))

    actual override fun write(profileId: Int, value: String?) =
        store.putString(ProfileScopedKey.of("wetrakr_auth", profileId), value)

    actual override fun clear() {
        store.clear()
    }
}

internal actual object PlatformWeTrakrSyncStorage : WeTrakrSyncStorage {
    private val store = DesktopStorage.store("nuvio_wetrakr_sync")
    private const val payloadKey = "wetrakr_sync"

    actual override suspend fun load(profileId: Int): String? =
        store.getString(ProfileScopedKey.of(payloadKey, profileId))

    actual override suspend fun save(profileId: Int, payload: String, checkScope: () -> Unit) {
        checkScope()
        store.putString(ProfileScopedKey.of(payloadKey, profileId), payload)
    }

    actual override suspend fun remove(profileId: Int, checkScope: () -> Unit) {
        checkScope()
        store.remove(ProfileScopedKey.of(payloadKey, profileId))
    }

    actual fun clearAll() {
        store.clear()
    }
}
