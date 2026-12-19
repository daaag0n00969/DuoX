package io.duox.filemanager.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.duox.filemanager.domain.model.Bookmark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.bookmarkStore by preferencesDataStore(name = "duox_bookmarks")

class BookmarkRepository(private val context: Context) {
    private val key = stringPreferencesKey("items")

    val bookmarks: Flow<List<Bookmark>> = context.bookmarkStore.data.map { prefs ->
        decode(prefs[key].orEmpty())
    }

    suspend fun pin(path: String, label: String) {
        context.bookmarkStore.edit { prefs ->
            val current = decode(prefs[key].orEmpty()).toMutableList()
            if (current.none { it.path == path }) {
                current += Bookmark(path, label)
            }
            prefs[key] = encode(current)
        }
    }

    suspend fun unpin(path: String) {
        context.bookmarkStore.edit { prefs ->
            prefs[key] = encode(decode(prefs[key].orEmpty()).filterNot { it.path == path })
        }
    }

    private fun encode(items: List<Bookmark>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().put("path", item.path).put("label", item.label))
        }
        return array.toString()
    }

    private fun decode(raw: String): List<Bookmark> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(Bookmark(obj.getString("path"), obj.optString("label", obj.getString("path"))))
                }
            }
        }.getOrDefault(emptyList())
    }
}
