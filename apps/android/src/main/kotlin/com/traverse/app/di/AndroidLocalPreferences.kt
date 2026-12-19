package com.traverse.app.di

import android.annotation.SuppressLint
import android.content.Context
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator

interface LocalPreferencesBackingStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

class SharedPreferencesLocalStore(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME,
) : LocalPreferencesBackingStore {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    @SuppressLint("ApplySharedPref")
    override fun putString(key: String, value: String) {
        // WHY: synchronous commit ensures rider_id_v1 / active pack survive immediate process kill (SIGKILL / am force-stop).
        prefs.edit().putString(key, value).commit()
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    @SuppressLint("ApplySharedPref")
    override fun putBoolean(key: String, value: Boolean) {
        // WHY: synchronous commit ensures onboarding_completed_v1 survives immediate process kill (SIGKILL / am force-stop).
        prefs.edit().putBoolean(key, value).commit()
    }

    companion object {
        const val DEFAULT_PREFS_NAME: String = "traverse_local_preferences"
    }
}

class InMemoryLocalPreferencesStore : LocalPreferencesBackingStore {
    private val strings = HashMap<String, String>()
    private val booleans = HashMap<String, Boolean>()

    @Synchronized
    override fun getString(key: String): String? = strings[key]

    @Synchronized
    override fun putString(key: String, value: String) {
        strings[key] = value
    }

    @Synchronized
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        booleans[key] ?: defaultValue

    @Synchronized
    override fun putBoolean(key: String, value: Boolean) {
        booleans[key] = value
    }
}

class AndroidLocalPreferences(
    private val store: LocalPreferencesBackingStore,
) {
    constructor(context: Context) : this(SharedPreferencesLocalStore(context))

    @Synchronized
    fun getOrCreateRiderId(idGenerator: UuidV7Generator): UuidV7 {
        val raw = store.getString(KEY_RIDER_ID)?.trim()
        if (!raw.isNullOrEmpty()) {
            val parsed = runCatching { UuidV7(raw) }.getOrNull()
            if (parsed != null) {
                return parsed
            }
        }
        val created = idGenerator.next()
        store.putString(KEY_RIDER_ID, created.value)
        return created
    }

    var isOnboardingCompleted: Boolean
        @Synchronized
        get() = store.getBoolean(KEY_ONBOARDING_COMPLETED, defaultValue = false)
        @Synchronized
        set(value) {
            store.putBoolean(KEY_ONBOARDING_COMPLETED, value)
        }

    var activeRegionPackId: String
        @Synchronized
        get() {
            val stored = store.getString(KEY_ACTIVE_REGION_PACK_ID)?.trim()
            return if (stored != null && RegionPackPathValidator.isValidPackId(stored)) {
                stored
            } else {
                DEFAULT_REGION_PACK_ID
            }
        }
        @Synchronized
        set(value) {
            val trimmed = value.trim()
            if (RegionPackPathValidator.isValidPackId(trimmed)) {
                store.putString(KEY_ACTIVE_REGION_PACK_ID, trimmed)
            }
        }

    override fun toString(): String = "AndroidLocalPreferences(<redacted>)"

    companion object {
        const val KEY_RIDER_ID: String = "traverse.local.rider_id.v1"
        const val KEY_ONBOARDING_COMPLETED: String = "traverse.onboarding.completed.v1"
        const val KEY_ACTIVE_REGION_PACK_ID: String = "traverse.active.region_pack_id.v1"
        const val DEFAULT_REGION_PACK_ID: String = "ru-mow-moscow-center"

        fun inMemory(): AndroidLocalPreferences = AndroidLocalPreferences(InMemoryLocalPreferencesStore())
    }
}
