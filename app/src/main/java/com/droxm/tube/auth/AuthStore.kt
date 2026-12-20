// Adaptado de BitChord (https://github.com/kushagrasinghx/BitChord, commit 2135620), GPL-3.0.
package com.droxm.tube.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Sesión de YouTube Music capturada del navegador interno. */
data class Session(
    val cookie: String,
    /** `SESSION_INDEX`: cuál de las cuentas de Google de la cookie. */
    val authUser: String?,
    /** Identidad (canal) elegida; va como `context.user.onBehalfOfUser`. */
    val dataSyncId: String?,
    val name: String = "",
) {
    /** Identifica la cuenta: volver a entrar con la misma la reemplaza en vez de duplicarla. */
    val key: String get() = "${dataSyncId.orEmpty()}|$name"
}

/**
 * Guarda la sesión cifrada. Si el Keystore del equipo no funciona, la sesión dura
 * solo mientras la app esté abierta: nunca se escribe en texto plano.
 */
class AuthStore(context: Context) {
    private val prefs: SharedPreferences? = open(context.applicationContext)

    /** La cuenta en uso. */
    fun load(): Session? {
        val all = loadAll()
        val active = prefs?.getString("active", null)
        return all.firstOrNull { it.key == active } ?: all.firstOrNull()
    }

    fun loadAll(): List<Session> {
        val p = prefs ?: return emptyList()
        val raw = p.getString("accounts", null)
        if (raw == null) {
            // Versiones anteriores guardaban una sola cuenta suelta.
            val cookie = p.getString("cookie", null)?.takeIf(::hasApiSid) ?: return emptyList()
            return listOf(
                Session(
                    cookie, p.getString("authUser", null), p.getString("dataSyncId", null),
                    p.getString("name", null).orEmpty(),
                )
            )
        }
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                Session(
                    o.getString("cookie"),
                    o.optString("authUser").ifBlank { null },
                    o.optString("dataSyncId").ifBlank { null },
                    o.optString("name"),
                )
            }.filter { hasApiSid(it.cookie) }
        }.getOrDefault(emptyList())
    }

    /** Guarda la cuenta (reemplazando a la misma si ya estaba) y la deja como activa. */
    fun save(session: Session) {
        write(loadAll().filter { it.key != session.key } + session, session.key)
    }

    fun activate(key: String) {
        prefs?.edit()?.putString("active", key)?.apply()
    }

    fun remove(key: String) {
        val rest = loadAll().filter { it.key != key }
        val active = prefs?.getString("active", null)
        write(rest, if (active == key) rest.firstOrNull()?.key else active)
    }

    fun clear() {
        prefs?.edit()?.clear()?.apply()
    }

    private fun write(accounts: List<Session>, active: String?) {
        val array = JSONArray()
        accounts.forEach {
            array.put(
                JSONObject().put("cookie", it.cookie).put("authUser", it.authUser.orEmpty())
                    .put("dataSyncId", it.dataSyncId.orEmpty()).put("name", it.name)
            )
        }
        prefs?.edit()
            ?.remove("cookie")?.remove("authUser")?.remove("dataSyncId")?.remove("name")
            ?.putString("accounts", array.toString())
            ?.putString("active", active)
            ?.apply()
    }

    private fun open(context: Context): SharedPreferences? {
        fun create() = EncryptedSharedPreferences.create(
            context,
            FILE,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        // Si el archivo quedó ilegible para la clave actual, se recrea una vez.
        return runCatching { create() }
            .recoverCatching {
                context.deleteSharedPreferences(FILE)
                create()
            }
            .getOrNull()
    }

    companion object {
        private const val FILE = "youtube_session"
        private val API_SID_NAMES = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

        /** Cookie y nombre del esquema de firma que le corresponde. */
        private val API_SID_SCHEMES = listOf(
            "SAPISID" to "SAPISIDHASH",
            "__Secure-1PAPISID" to "SAPISID1PHASH",
            "__Secure-3PAPISID" to "SAPISID3PHASH",
        )

        private fun cookieValue(header: String, name: String): String? =
            header.split(';').firstNotNullOfOrNull { entry ->
                if (entry.substringBefore('=').trim() != name) null
                else entry.substringAfter('=', "").trim().ifEmpty { null }
            }

        private fun apiSid(header: String) = API_SID_NAMES.firstNotNullOfOrNull { cookieValue(header, it) }

        /** Compara el nombre exacto: sin ese secreto no se puede firmar ningún pedido. */
        fun hasApiSid(header: String): Boolean = apiSid(header) != null

        /** ¿Las dos cookies son de la misma cuenta? El secreto de API no cambia al rotar la sesión. */
        fun sameAccount(a: String, b: String): Boolean = apiSid(a)?.let { it == apiSid(b) } == true

        /**
         * Valor del encabezado Authorization que pide YouTube junto con la cookie: una firma por
         * cada cookie de API presente (SAPISID, 1P y 3P), igual que hace yt-dlp.
         */
        fun authorization(cookie: String, origin: String): String? {
            val timestamp = System.currentTimeMillis() / 1000
            val parts = API_SID_SCHEMES.mapNotNull { (name, scheme) ->
                val sid = cookieValue(cookie, name) ?: return@mapNotNull null
                val digest = MessageDigest.getInstance("SHA-1")
                    .digest("$timestamp $sid $origin".toByteArray())
                    .joinToString("") { "%02x".format(it) }
                "$scheme ${timestamp}_$digest"
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        /** `DATASYNC_ID` suele venir como `cuenta||identidad`; sirve la segunda si existe. */
        fun normalizeDataSyncId(raw: String?): String? {
            val value = raw?.takeIf { it.isNotBlank() } ?: return null
            if (!value.contains("||")) return value
            return value.substringAfter("||").ifBlank { value.substringBefore("||").ifBlank { null } }
        }
    }
}
