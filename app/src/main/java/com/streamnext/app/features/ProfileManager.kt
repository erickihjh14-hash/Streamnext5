package com.streamnext.app.features

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Perfiles locales con PIN opcional y modo niños (función 4).
 *
 * Cada perfil tiene su propio espacio de "continuar viendo" (el userId de
 * historial pasa a ser el id del perfil activo) y los perfiles niños filtran
 * el catálogo a géneros familiares. El PIN se guarda hasheado (SHA-256 con
 * sal fija de app: suficiente para un bloqueo local, no es seguridad bancaria
 * y así se documenta). Persistencia en SharedPreferences, JSON como el resto
 * de la app. Las funciones puras (hash/verificación/filtro) van en el
 * companion para testearlas sin Android.
 */
class ProfileManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class Profile(
        val id: String,
        val name: String,
        val pinHash: String = "",
        val kids: Boolean = false,
        val createdAtMs: Long = System.currentTimeMillis()
    ) {
        val hasPin: Boolean get() = pinHash.isNotBlank()
    }

    fun listProfiles(): List<Profile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        Profile(
                            id = o.optString("id"),
                            name = o.optString("name").ifBlank { "Perfil ${i + 1}" },
                            pinHash = o.optString("pinHash"),
                            kids = o.optBoolean("kids", false),
                            createdAtMs = o.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList()).filter { it.id.isNotBlank() }
    }

    fun createProfile(name: String, pin: String?, kids: Boolean): Profile {
        val profile = Profile(
            id = "profile_" + System.currentTimeMillis().toString(36),
            name = name.ifBlank { "Perfil" },
            pinHash = pin?.takeIf { it.isNotBlank() }?.let { hashPin(it) } ?: "",
            kids = kids
        )
        val all = listProfiles() + profile
        saveProfiles(all)
        if (activeProfileId() == null) setActiveProfile(profile.id)
        return profile
    }

    fun deleteProfile(id: String) {
        saveProfiles(listProfiles().filterNot { it.id == id })
        if (activeProfileId() == id) {
            prefs.edit().remove(KEY_ACTIVE).apply()
        }
    }

    fun verifyPin(profile: Profile, pin: String): Boolean =
        !profile.hasPin || profile.pinHash == hashPin(pin)

    fun activeProfileId(): String? =
        prefs.getString(KEY_ACTIVE, null)?.takeIf { id ->
            listProfiles().any { it.id == id }
        }

    fun activeProfile(): Profile? = listProfiles().firstOrNull { it.id == activeProfileId() }

    fun setActiveProfile(id: String?) {
        if (id == null) prefs.edit().remove(KEY_ACTIVE).apply()
        else prefs.edit().putString(KEY_ACTIVE, id).apply()
    }

    /** userId efectivo para historial/progreso: el perfil manda si existe. */
    fun effectiveUserId(fallbackUserId: String): String = activeProfileId() ?: fallbackUserId

    private fun saveProfiles(profiles: List<Profile>) {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("pinHash", p.pinHash)
                    .put("kids", p.kids)
                    .put("createdAtMs", p.createdAtMs)
            )
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    companion object {
        const val PREFS_NAME = "streamnext_profiles_v1"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE = "active_profile_id"

        @Volatile private var instance: ProfileManager? = null

        fun get(context: Context): ProfileManager =
            instance ?: synchronized(this) {
                instance ?: ProfileManager(context).also { instance = it }
            }

        /** SHA-256 hex con sal de app. Vacío = error (nunca guarda PIN plano). */
        fun hashPin(pin: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(("streamnext::" + pin).toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        /** Géneros familiares para el modo niños (comparación sin acentos). */
        private val KIDS_GENRES = setOf(
            "animacion", "animation", "infantil", "kids", "familia", "family",
            "comedia", "comedy", "aventura", "adventure", "fantasia", "fantasy"
        )

        fun normalizeGenre(raw: String): String = raw.lowercase()
            .replace("á", "a").replace("é", "e").replace("í", "i")
            .replace("ó", "o").replace("ú", "u").replace("ñ", "n")
            .trim()

        /** ¿Este título (por su género/categoría) es apto para perfil niño? */
        fun isKidsSafeGenre(genreOrCategory: String?): Boolean {
            val g = normalizeGenre(genreOrCategory.orEmpty())
            if (g.isBlank()) return false
            return KIDS_GENRES.any { g.contains(it) }
        }

        /** Filtro para listas: en modo niños solo pasa lo familiar. */
        fun <T> filterKidsSafe(items: List<T>, genreOf: (T) -> String?): List<T> =
            items.filter { isKidsSafeGenre(genreOf(it)) }
    }
}
