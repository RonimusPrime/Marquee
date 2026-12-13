package com.ronimus.marquee.data

import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JsonFileTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun replacesExistingStateAndCleansTemporaryFiles() {
        val file = File(dir.root, "state.json")
        val store = JsonFile(file, String.serializer())
        store.write("first")
        store.write("second")
        assertEquals("second", store.read())
        assertEquals(listOf("state.json"), dir.root.list()!!.toList())
    }

    @Test fun failedReplacementDoesNotDeleteExistingTarget() {
        val target = dir.newFolder("state.json")
        val sentinel = File(target, "keep")
        sentinel.writeText("original")
        try {
            JsonFile(target, String.serializer()).write("new")
            throw AssertionError("Expected replacement failure")
        } catch (_: IllegalStateException) {
            assertTrue(target.isDirectory)
            assertEquals("original", sentinel.readText())
            assertEquals(listOf("state.json"), dir.root.list()!!.toList())
        }
    }
}
