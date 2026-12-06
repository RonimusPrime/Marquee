package com.ronimus.marquee.data

import android.util.Log
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** A JSON document in app storage, written via temp file + rename so a crash can't truncate it. */
class JsonFile<T>(private val file: File, private val serializer: KSerializer<T>) {
    fun read(): T? = try {
        if (file.exists()) JSON.decodeFromString(serializer, file.readText()) else null
    } catch (e: Exception) {
        Log.w("JsonFile", "unreadable ${file.name}; starting fresh", e)
        null
    }

    @Synchronized
    fun write(value: T) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(JSON.encodeToString(serializer, value))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "could not replace ${file.name}" }
        }
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}
