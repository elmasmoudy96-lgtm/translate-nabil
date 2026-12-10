package com.nabil.translate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Entry(val source: String, val result: String, val favorite: Boolean)

/** Translation history, stored only on the phone. Favorites are never trimmed. */
class History(context: Context) {
    private val prefs = context.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun all(): List<Entry> {
        val array = JSONArray(prefs.getString("items", "[]"))
        return (0 until array.length()).map {
            val item = array.getJSONObject(it)
            Entry(item.getString("s"), item.getString("r"), item.getBoolean("f"))
        }
    }

    fun add(source: String, result: String, favorite: Boolean = false) {
        val old = all()
        val keep = favorite || old.any { it.source == source && it.favorite }
        save(listOf(Entry(source, result, keep)) + old.filter { it.source != source })
    }

    fun toggle(entry: Entry) = save(all().map { if (it == entry) it.copy(favorite = !it.favorite) else it })

    fun clear() = save(all().filter { it.favorite })

    private fun save(entries: List<Entry>) {
        var others = 0
        val array = JSONArray()
        entries.filter { it.favorite || others++ < 100 }.forEach {
            array.put(JSONObject().put("s", it.source).put("r", it.result).put("f", it.favorite))
        }
        prefs.edit().putString("items", array.toString()).apply()
    }
}
