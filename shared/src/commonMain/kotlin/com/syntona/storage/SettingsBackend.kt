package com.syntona.storage

/**
 * Platform storage for small named documents of text, such as an application's settings.
 *
 * This is deliberately the smallest surface that every platform can support: the browser has no
 * file system, so anything richer than "read and write a named blob" would not map onto it. All
 * of the key/value handling lives above this, in [SettingsStore], so it is written and tested
 * once rather than per platform.
 *
 * Implementations are expected to be small and synchronous. Documents are on the order of a few
 * hundred bytes, so this is intended for settings and similar, never for patch or audio data.
 */
interface SettingsBackend {

    /** Returns the contents of [name], or null if it has never been written. */
    fun read(name: String): String?

    /** Replaces the contents of [name], creating it if needed. */
    fun write(name: String, text: String)

    /** Removes [name]. Does nothing if it does not exist. */
    fun delete(name: String)
}

private val VALID_SETTINGS_NAME = Regex("^[A-Za-z0-9._-]+$")

internal fun validateSettingsName(name: String): String {
    require(
        name.isNotEmpty() &&
            name != "." &&
            name != ".." &&
            !name.contains("..") &&
            VALID_SETTINGS_NAME.matches(name)
    ) {
        "Invalid settings document name: '$name'"
    }
    return name
}

/** The [SettingsBackend] for the platform the app is running on. */
expect fun platformSettingsBackend(): SettingsBackend

/**
 * A [SettingsBackend] that keeps everything in memory. Useful in tests, and as a fallback on a
 * platform where persistent storage is unavailable, so that settings still work for the run.
 */
class InMemorySettingsBackend : SettingsBackend {
    private val documents = mutableMapOf<String, String>()

    override fun read(name: String): String? = documents[name]

    override fun write(name: String, text: String) {
        documents[name] = text
    }

    override fun delete(name: String) {
        documents.remove(name)
    }
}

/**
 * Wraps a primary key/value storage backend (such as browser `localStorage`) with an in-memory
 * fallback so failed writes or deletes still take precedence over stale primary entries.
 */
internal class FallbackSettingsBackend(
    private val keyFor: (String) -> String,
    private val primaryGet: (String) -> String?,
    private val primarySet: (String, String) -> Boolean,
    private val primaryRemove: (String) -> Boolean,
    private val onWriteFallback: () -> Unit = {},
) : SettingsBackend {
    private val fallback = InMemorySettingsBackend()
    private val deletedInMemory = mutableSetOf<String>()

    override fun read(name: String): String? {
        if (name in deletedInMemory) return null
        return fallback.read(name) ?: primaryGet(keyFor(name))
    }

    override fun write(name: String, text: String) {
        deletedInMemory.remove(name)
        if (primarySet(keyFor(name), text)) {
            fallback.delete(name)
        } else {
            onWriteFallback()
            fallback.write(name, text)
        }
    }

    override fun delete(name: String) {
        fallback.delete(name)
        if (primaryRemove(keyFor(name))) {
            deletedInMemory.remove(name)
        } else {
            deletedInMemory.add(name)
        }
    }
}
