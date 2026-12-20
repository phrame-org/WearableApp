package org.phrame.promop

import android.content.Context
import android.content.SharedPreferences

/** What the app remembers between launches. An interface so tests can use memory. */
interface Store {
    var host: String
    var email: String?
    var personId: Int?
    var userId: String?
    var accessToken: String?
    var refreshToken: String?
    var onboarded: Boolean
    var cookies: String?
    /** Whether the optional Distance and Heart rate permissions have been asked for once (kept across sign-outs: it is about this phone). */
    var askedOptionalPermissions: Boolean
    fun clearAccount()
}

class MemoryStore : Store {
    override var host = PromopApi.DEFAULT_HOST
    override var email: String? = null
    override var personId: Int? = null
    override var userId: String? = null
    override var accessToken: String? = null
    override var refreshToken: String? = null
    override var onboarded = false
    override var cookies: String? = null
    override var askedOptionalPermissions = false
    override fun clearAccount() {
        email = null; personId = null; userId = null; accessToken = null; refreshToken = null
        cookies = null; onboarded = false
    }
}

/** Private app storage; Android encrypts it with the device's file-based encryption. */
class PrefsStore(context: Context) : Store {
    private val p: SharedPreferences = context.getSharedPreferences("promop", Context.MODE_PRIVATE)
    private fun str(k: String) = p.getString(k, null)
    private fun put(k: String, v: String?) = p.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply()

    override var host: String
        get() = str("host") ?: PromopApi.DEFAULT_HOST
        set(v) = put("host", v)
    override var email get() = str("email"); set(v) = put("email", v)
    override var personId: Int?
        get() = if (p.contains("personId")) p.getInt("personId", 0) else null
        set(v) = p.edit().apply { if (v == null) remove("personId") else putInt("personId", v) }.apply()
    override var userId get() = str("userId"); set(v) = put("userId", v)
    override var accessToken get() = str("accessToken"); set(v) = put("accessToken", v)
    override var refreshToken get() = str("refreshToken"); set(v) = put("refreshToken", v)
    override var onboarded: Boolean
        get() = p.getBoolean("onboarded", false)
        set(v) = p.edit().putBoolean("onboarded", v).apply()
    override var cookies get() = str("cookies"); set(v) = put("cookies", v)
    override var askedOptionalPermissions: Boolean
        get() = p.getBoolean("askedOptionalPermissions", false)
        set(v) = p.edit().putBoolean("askedOptionalPermissions", v).apply()
    override fun clearAccount() {
        p.edit().remove("email").remove("personId").remove("userId").remove("accessToken")
            .remove("refreshToken").remove("cookies").putBoolean("onboarded", false).apply()
    }
}
