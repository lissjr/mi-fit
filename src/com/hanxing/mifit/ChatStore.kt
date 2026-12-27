package com.hanxing.mifit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 聊天记录本地缓存：只存文字与附件名/类型，不存图片 base64 与密钥。
 * 最多保留最近 [MAX_MESSAGES] 条，单条文本截断，避免 SharedPreferences 过大。
 */
object ChatStore {

    private const val PREF = "assistant_chat"
    private const val KEY = "messages_v1"
    private const val MAX_MESSAGES = 120
    private const val MAX_TEXT = 20_000

    @JvmStatic
    fun restore(ctx: Context, st: AssistantState) {
        try {
            val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString(KEY, null) ?: return
            val arr = JSONArray(raw)
            val list = ArrayList<AskMsg>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = o.optString("role")
                if (role != "user" && role != "assistant") continue
                val text = o.optString("text", "")
                val error = o.optBoolean("error", false)
                if (role == "assistant" && text.isBlank() && !error) continue

                val files = ArrayList<ChatAttach>()
                val fa = o.optJSONArray("files")
                if (fa != null) {
                    for (j in 0 until fa.length()) {
                        val f = fa.optJSONObject(j) ?: continue
                        files.add(
                            ChatAttach(
                                f.optString("name", "附件"),
                                f.optString("kind", "doc"),
                                null
                            )
                        )
                    }
                }
                val sources = ArrayList<MsgSource>()
                val sa = o.optJSONArray("sources")
                if (sa != null) {
                    for (j in 0 until sa.length()) {
                        val s = sa.optJSONObject(j) ?: continue
                        val url = s.optString("url", "")
                        if (url.isBlank()) continue
                        sources.add(MsgSource(s.optString("title", url), url))
                    }
                }
                list.add(
                    AskMsg(
                        role, text, error, files,
                        sources = sources,
                        searches = o.optInt("searches", 0)
                    )
                )
            }
            if (list.isNotEmpty()) st.messages = list
        } catch (_: Throwable) {
            // 缓存损坏时忽略，从空会话开始。
        }
    }

    @JvmStatic
    fun save(ctx: Context, messages: List<AskMsg>) {
        try {
            val arr = JSONArray()
            val tail = messages.asSequence()
                .filter { !(it.role == "assistant" && it.text.isBlank() && !it.error) }
                .toList()
                .takeLast(MAX_MESSAGES)
            for (m in tail) {
                val o = JSONObject()
                o.put("role", m.role)
                o.put("error", m.error)
                val t = m.text
                o.put("text", if (t.length > MAX_TEXT) t.substring(0, MAX_TEXT) else t)

                val fa = JSONArray()
                for (f in m.files) {
                    val fo = JSONObject()
                    fo.put("name", f.name)
                    fo.put("kind", f.kind)
                    fa.put(fo)
                }
                o.put("files", fa)
                o.put("searches", m.searches)
                val sa = JSONArray()
                for (s in m.sources) {
                    if (s.url.isBlank()) continue
                    val so = JSONObject()
                    so.put("title", s.title)
                    so.put("url", s.url)
                    sa.put(so)
                }
                o.put("sources", sa)
                arr.put(o)
            }
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, arr.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    @JvmStatic
    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }
}
