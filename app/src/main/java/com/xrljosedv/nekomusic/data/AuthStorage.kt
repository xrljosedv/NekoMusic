package com.xrljosedv.nekomusic.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

class AuthStorage(context: Context) {

    private val prefs = context.getSharedPreferences("nekomusic_storage", Context.MODE_PRIVATE)

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun getAccounts(): JSONArray {
        val raw = prefs.getString("accounts_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveAccounts(arr: JSONArray) {
        prefs.edit().putString("accounts_json", arr.toString()).apply()
    }

    fun registerEmail(name: String, email: String, password: String): JSONObject {
        val cleanEmail = email.trim().lowercase()
        val cleanName = name.trim().ifEmpty { cleanEmail.substringBefore("@") }
        if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
            return JSONObject().put("ok", false).put("error", "Ingresa un correo válido")
        }
        if (password.length < 4) {
            return JSONObject().put("ok", false).put("error", "La contraseña debe tener al menos 4 caracteres")
        }
        val accounts = getAccounts()
        for (i in 0 until accounts.length()) {
            val acc = accounts.optJSONObject(i) ?: continue
            if (acc.optString("email").equals(cleanEmail, ignoreCase = true)) {
                return JSONObject().put("ok", false).put("error", "Este correo ya está registrado")
            }
        }
        val user = JSONObject()
            .put("id", "nk_u_${UUID.randomUUID().toString().take(8)}")
            .put("name", cleanName)
            .put("email", cleanEmail)
            .put("passwordHash", sha256(password))
            .put("provider", "email")
            .put("avatar", "")
            .put("bio", "Miembro de NekoMusic")
            .put("createdAt", System.currentTimeMillis())

        accounts.put(user)
        saveAccounts(accounts)

        val publicUser = stripSecret(user)
        prefs.edit().putString("active_user", publicUser.toString()).apply()
        return JSONObject().put("ok", true).put("user", publicUser)
    }

    fun loginEmail(email: String, password: String): JSONObject {
        val cleanEmail = email.trim().lowercase()
        val hash = sha256(password)
        val accounts = getAccounts()
        for (i in 0 until accounts.length()) {
            val acc = accounts.optJSONObject(i) ?: continue
            if (acc.optString("email").equals(cleanEmail, ignoreCase = true)) {
                return if (acc.optString("passwordHash") == hash) {
                    val publicUser = stripSecret(acc)
                    prefs.edit().putString("active_user", publicUser.toString()).apply()
                    JSONObject().put("ok", true).put("user", publicUser)
                } else {
                    JSONObject().put("ok", false).put("error", "Contraseña incorrecta")
                }
            }
        }
        return JSONObject().put("ok", false).put("error", "Cuenta no encontrada. Crea una cuenta primero.")
    }

    fun saveExternalUser(user: JSONObject): JSONObject {
        val clean = stripSecret(user)
        prefs.edit().putString("active_user", clean.toString()).apply()
        return JSONObject().put("ok", true).put("user", clean)
    }

    fun getActiveUser(): JSONObject? {
        val raw = prefs.getString("active_user", null) ?: return null
        return try { JSONObject(raw) } catch (_: Exception) { null }
    }

    fun logout() {
        prefs.edit().remove("active_user").apply()
    }

    private fun stripSecret(obj: JSONObject): JSONObject {
        val copy = JSONObject(obj.toString())
        copy.remove("passwordHash")
        return copy
    }

    fun getFavorites(): JSONArray {
        val raw = prefs.getString("favorites_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    fun saveFavorites(raw: String) {
        prefs.edit().putString("favorites_json", raw).apply()
    }

    fun getSavedAlbums(): JSONArray {
        val raw = prefs.getString("saved_albums_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    fun saveSavedAlbums(raw: String) {
        prefs.edit().putString("saved_albums_json", raw).apply()
    }

    fun getPlaylists(): JSONArray {
        val raw = prefs.getString("playlists_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    fun savePlaylists(raw: String) {
        prefs.edit().putString("playlists_json", raw).apply()
    }

    fun getHistory(): JSONArray {
        val raw = prefs.getString("history_json", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    fun saveHistory(raw: String) {
        prefs.edit().putString("history_json", raw).apply()
    }

    fun getSettings(): JSONObject {
        val raw = prefs.getString("settings_json", null)
        if (raw != null) {
            try { return JSONObject(raw) } catch (_: Exception) {}
        }
        return JSONObject()
            .put("theme", "silver-purple")
            .put("glassOpacity", 42)
            .put("bgBlur", 14)
            .put("bgDim", 38)
            .put("customBg", "")
            .put("customApiUrl", "")
            .put("eqPreset", "normal")
    }

    fun saveSettings(raw: String) {
        prefs.edit().putString("settings_json", raw).apply()
    }
}
