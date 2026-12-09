package com.uacspoofer.mobile.pool

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

object PoolStorage {
    private const val DIR_NAME = "pools"

    fun save(context: Context, engine: String, items: List<String>): Boolean {
        if (items.isEmpty()) return false
        return runCatching {
            val dir = File(context.applicationContext.filesDir, DIR_NAME)
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "$engine.json")
            val json = encode(items)
            file.writeText(json, Charsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    fun load(context: Context, engine: String): List<String>? = runCatching {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        val file = File(dir, "$engine.json")
        if (!file.exists() || !file.canRead()) return null
        decode(file.readText(Charsets.UTF_8))
    }.getOrNull()

    fun encode(items: List<String>, updated: Long = System.currentTimeMillis()): String {
        require(items.isNotEmpty()) { "items must not be empty" }
        val root = JSONObject()
        root.put("v", 1)
        root.put("updated", updated)
        val array = JSONArray()
        items.forEach { array.put(it) }
        root.put("items", array)
        return root.toString()
    }

    fun decode(json: String): List<String>? = runCatching {
        val root = JSONObject(json)
        val array = root.optJSONArray("items") ?: return null
        val list = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val item = array.optString(i)
            if (item.isNotBlank()) list.add(item)
        }
        list
    }.getOrNull()
}
