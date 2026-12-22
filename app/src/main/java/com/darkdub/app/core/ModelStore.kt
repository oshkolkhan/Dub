package com.darkdub.app.core

import android.content.Context
import com.darkdub.app.net.ModelDiscovery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

data class ModelCatalog(
    val discovered: List<String> = emptyList(),
    val fresh: List<String> = emptyList(),
    val checkedAt: Long = 0L,
    val checking: Boolean = false,
    val lastKind: ModelDiscovery.Kind? = null
)

class ModelStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("darkdub_models", Context.MODE_PRIVATE)
    private val lock = Any()
    @Volatile private var checking: Boolean = false
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ModelCatalog> = _state.asStateFlow()
    val value: ModelCatalog get() = _state.value

    private fun read(): ModelCatalog = ModelCatalog(
        discovered = split(prefs.getString("discovered", null)),
        fresh = split(prefs.getString("fresh", null)),
        checkedAt = prefs.getLong("checkedAt", 0L),
        checking = false,
        lastKind = null
    )

    fun acknowledge() {
        if (_state.value.fresh.isNotEmpty()) {
            prefs.edit().remove("fresh").apply()
            _state.value = _state.value.copy(fresh = emptyList())
        }
    }

    fun isStale(apiKey: String, now: Long = System.currentTimeMillis()): Boolean {
        val checkedAt = prefs.getLong("checkedAt", 0L)
        val storedTag = prefs.getString("keyTag", "") ?: ""
        val freshEnough = storedTag == keyTag(apiKey) && checkedAt > 0 &&
            now >= checkedAt && now - checkedAt < 21_600_000L
        return !freshEnough
    }

    fun refresh(apiKey: String, force: Boolean = false): ModelDiscovery.Kind? {
        if (apiKey.isBlank()) return ModelDiscovery.Kind.NO_KEY
        if (!force && !isStale(apiKey)) return null
        synchronized(lock) {
            if (checking) return null
            checking = true
        }
        _state.value = _state.value.copy(checking = true, lastKind = null)
        try {
            val result = ModelDiscovery.fetch(apiKey)
            if (result.kind == ModelDiscovery.Kind.OK) {
                val models = result.models.map { it.id }
                val tag = keyTag(apiKey)
                val sameTag = (prefs.getString("keyTag", "") ?: "") == tag
                val hadCheck = prefs.getLong("checkedAt", 0L) > 0L
                val known = split(prefs.getString("known", null))
                val priorFresh = if (sameTag) split(prefs.getString("fresh", null)) else emptyList()
                val freshNew = if (hadCheck) LiveModels.fresh(models, known) else emptyList()
                val retained = priorFresh.filter { it in models }
                val freshFinal = (retained + freshNew).distinct()
                val knownFinal = (known + models).distinct()
                val checkedNow = System.currentTimeMillis()
                prefs.edit()
                    .putString("discovered", models.joinToString("\n"))
                    .putString("known", knownFinal.joinToString("\n"))
                    .putLong("checkedAt", checkedNow)
                    .putString("keyTag", tag)
                    .apply()
                _state.value = ModelCatalog(
                    discovered = models,
                    fresh = freshFinal,
                    checkedAt = checkedNow,
                    checking = false,
                    lastKind = result.kind
                )
            } else {
                _state.value = _state.value.copy(checking = false, lastKind = result.kind)
            }
            synchronized(lock) { checking = false }
            if (_state.value.checking) {
                _state.value = _state.value.copy(checking = false, lastKind = null)
            }
            return result.kind
        } catch (e: Exception) {
            synchronized(lock) { checking = false }
            _state.value = _state.value.copy(checking = false)
            throw e
        }
    }

    companion object {
        @Volatile private var instance: ModelStore? = null

        fun get(context: Context): ModelStore =
            instance ?: synchronized(this) {
                instance ?: ModelStore(context.applicationContext).also { instance = it }
            }

        fun split(raw: String?): List<String> {
            val text = raw ?: ""
            return text.split("\n")
                .mapNotNull { LiveModels.normalize(it) }
                .distinct()
        }

        fun keyTag(apiKey: String): String {
            val key = apiKey.trim()
            if (key.isEmpty()) return ""
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(key.toByteArray(StandardCharsets.UTF_8))
            val builder = StringBuilder()
            for (i in 0 until minOf(8, digest.size)) {
                builder.append(String.format(Locale.US, "%02x", digest[i].toInt() and 0xff))
            }
            return builder.toString()
        }
    }
}
