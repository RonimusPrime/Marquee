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
        val tmp = File.createTempFile(".marquee-", ".tmp", file.absoluteFile.parentFile)
        try {
            tmp.outputStream().use { out ->
                out.write(JSON.encodeToString(serializer, value).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            // Same-directory rename is atomic on Android. Never delete the previous good file.
            check(tmp.renameTo(file)) { "could not replace ${file.name}" }
        } finally {
            tmp.delete()
        }
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}
