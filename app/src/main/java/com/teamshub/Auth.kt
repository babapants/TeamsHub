package com.teamshub

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.suspendCancellableCoroutine
import net.openid.appauth.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class Auth(ctx: Context) {
    companion object {
        const val SCOPES = "openid profile offline_access User.Read Chat.ReadWrite " +
            "Team.ReadBasic.All Channel.ReadBasic.All ChannelMessage.Read.All " +
            "ChannelMessage.Send Files.Read.All Sites.Read.All"
        const val REDIRECT = "teamshub://auth"
    }

    private val prefs = ctx.getSharedPreferences("auth", Context.MODE_PRIVATE)
    private val svc = AuthorizationService(ctx)
    private var state: AuthState? =
        prefs.getString("state", null)?.let { runCatching { AuthState.jsonDeserialize(it) }.getOrNull() }

    var clientId by mutableStateOf(prefs.getString("cid", "") ?: "")
    var tenant by mutableStateOf(prefs.getString("tenant", "organizations") ?: "organizations")
    var signedIn by mutableStateOf(state?.refreshToken != null)
    var error by mutableStateOf<String?>(null)

    fun saveConfig(cid: String, t: String) {
        clientId = cid.trim(); tenant = t.trim().ifBlank { "organizations" }
        prefs.edit().putString("cid", clientId).putString("tenant", tenant).apply()
    }

    fun loginIntent(): Intent {
        val base = "https://login.microsoftonline.com/$tenant/oauth2/v2.0"
        val cfg = AuthorizationServiceConfiguration(Uri.parse("$base/authorize"), Uri.parse("$base/token"))
        val req = AuthorizationRequest.Builder(cfg, clientId, ResponseTypeValues.CODE, Uri.parse(REDIRECT))
            .setScope(SCOPES).build()
        return svc.getAuthorizationRequestIntent(req)
    }

    fun handle(data: Intent?) {
        if (data == null) return
        val resp = AuthorizationResponse.fromIntent(data)
        val ex = AuthorizationException.fromIntent(data)
        if (resp == null) { error = ex?.errorDescription ?: ex?.message ?: "Sign-in cancelled"; return }
        val st = AuthState(resp, ex)
        svc.performTokenRequest(resp.createTokenExchangeRequest()) { tr, e ->
            st.update(tr, e)
            if (tr != null) {
                state = st; persist(); signedIn = true; error = null
            } else error = e?.errorDescription ?: e?.message ?: "Token request failed"
        }
    }

    private fun persist() { prefs.edit().putString("state", state?.jsonSerializeString()).apply() }

    suspend fun token(): String = suspendCancellableCoroutine { c ->
        val st = state
        if (st == null) { c.resumeWithException(Exception("Not signed in")); return@suspendCancellableCoroutine }
        st.performActionWithFreshTokens(svc) { t, _, ex ->
            if (t != null) { persist(); c.resume(t) }
            else c.resumeWithException(Exception(ex?.errorDescription ?: "Could not refresh token"))
        }
    }

    fun signOut() {
        state = null; signedIn = false
        prefs.edit().remove("state").apply()
    }
}
