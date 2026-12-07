package com.teamshub

import androidx.core.text.HtmlCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class Msg(val from: String, val text: String, val time: String)
data class Item(
    val id: String, val title: String, val sub: String = "",
    val driveId: String = "", val isFolder: Boolean = false, val url: String = ""
)

class Graph(private val token: suspend () -> String) {
    private val http = OkHttpClient()

    private suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        val t = token()
        return withContext(Dispatchers.IO) {
            val rb = body?.toString()?.toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("https://graph.microsoft.com/v1.0$path")
                .header("Authorization", "Bearer $t").method(method, rb).build()
            http.newCall(req).execute().use { r ->
                val s = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    val m = runCatching { JSONObject(s).getJSONObject("error").getString("message") }
                        .getOrDefault(s)
                    throw IOException("${r.code}: $m")
                }
                if (s.isBlank()) JSONObject() else JSONObject(s)
            }
        }
    }

    private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
    private fun JSONArray.objs() = (0 until length()).map { getJSONObject(it) }

    suspend fun chats(): List<Item> =
        call("GET", "/me/chats?\$expand=members&\$top=50&\$orderby=lastMessagePreview/createdDateTime desc")
            .getJSONArray("value").objs().map { c ->
                val topic = c.str("topic")
                val names = c.optJSONArray("members")?.objs()?.map { it.str("displayName") }
                    ?.filter { it.isNotBlank() }?.joinToString(", ").orEmpty()
                Item(c.getString("id"), topic.ifBlank { names.ifBlank { "Chat" } }, c.str("chatType"))
            }

    suspend fun teams(): List<Item> =
        call("GET", "/me/joinedTeams").getJSONArray("value").objs()
            .map { Item(it.getString("id"), it.str("displayName"), it.str("description")) }

    suspend fun channels(teamId: String): List<Item> =
        call("GET", "/teams/$teamId/channels").getJSONArray("value").objs()
            .map { Item(it.getString("id"), it.str("displayName"), it.str("description")) }

    private fun parseMsgs(o: JSONObject): List<Msg> =
        o.getJSONArray("value").objs().filter { it.isNull("deletedDateTime") }.map { m ->
            val who = m.optJSONObject("from")?.optJSONObject("user")?.str("displayName").orEmpty()
                .ifBlank { m.optJSONObject("from")?.optJSONObject("application")?.str("displayName").orEmpty() }
            val html = m.optJSONObject("body")?.str("content").orEmpty()
            Msg(who.ifBlank { "System" },
                HtmlCompat.fromHtml(html, 0).toString().trim(),
                m.str("createdDateTime").take(16).replace('T', ' '))
        }.reversed()

    suspend fun chatMessages(id: String) = parseMsgs(call("GET", "/chats/$id/messages?\$top=40"))
    suspend fun channelMessages(t: String, c: String) =
        parseMsgs(call("GET", "/teams/$t/channels/$c/messages?\$top=40"))

    private fun body(text: String) = JSONObject().put("body", JSONObject().put("content", text))
    suspend fun sendChat(id: String, text: String) { call("POST", "/chats/$id/messages", body(text)) }
    suspend fun sendChannel(t: String, c: String, text: String) {
        call("POST", "/teams/$t/channels/$c/messages", body(text))
    }

    suspend fun files(teamId: String, driveId: String?, itemId: String?): List<Item> {
        val path = if (itemId == null) "/groups/$teamId/drive/root/children"
        else "/drives/$driveId/items/$itemId/children"
        return call("GET", path).getJSONArray("value").objs().map {
            Item(it.getString("id"), it.str("name"),
                if (it.has("folder")) "Folder" else "${it.optLong("size") / 1024} KB",
                it.optJSONObject("parentReference")?.str("driveId").orEmpty(),
                it.has("folder"), it.str("webUrl"))
        }
    }
}
