package com.indar.geocam

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Shot(val path: String, val time: Long, val name: String, val kase: String)

object Store {
    private fun file(c: Context) = File(c.filesDir, "shots.json")

    fun load(c: Context): List<Shot> = try {
        val a = JSONArray(file(c).readText())
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Shot(o.getString("p"), o.getLong("t"), o.optString("n"), o.optString("k"))
        }.filter { File(it.path).exists() }
    } catch (e: Exception) { emptyList() }

    fun save(c: Context, list: List<Shot>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("p", it.path).put("t", it.time).put("n", it.name).put("k", it.kase)) }
        file(c).writeText(a.toString())
    }
}
