package com.ronimus.marquee.data

internal object TrashPlan {
    data class Move(val from: String, val to: String)
    fun moves(batch: String, paths: List<String>): List<Move> {
        require(paths.distinct().size == paths.size)
        return paths.mapIndexed { index, path ->
            require(path.isNotBlank() && !path.startsWith("/") && !path.contains('\\') &&
                path.split('/').none { it.isBlank() || it == "." || it == ".." || it.equals(".marquee", true) } &&
                path.none { it.code < 32 }) { "Unsafe trash path" }
            Move(path, "$batch/${index + 1}-${path.substringAfterLast('/')}")
        }
    }
    data class Recovery(val title: String, val moves: List<Move>)
    fun validateBatch(batch: String) {
        require(batch.matches(Regex("\\.marquee/trash/[0-9a-fA-F-]{36}"))) { "Invalid trash batch" }
        val id = batch.substringAfterLast('/')
        require(java.util.UUID.fromString(id).toString().equals(id, true)) { "Invalid trash batch ID" }
    }
    fun insideRoots(path: String, roots: List<String>): Boolean = roots.any { raw ->
        val root = raw.trim('/')
        root.isEmpty() || path.startsWith("$root/", ignoreCase = true)
    }
    fun parse(batch: String, text: String): Recovery {
        validateBatch(batch)
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val prefix = "Marquee recoverable deletion: "
        require(lines.size >= 3 && lines.first().startsWith(prefix)) { "Invalid recovery map" }
        require(lines[1] == "Check both paths before restoring. Never overwrite an existing original.")
        val pairs = lines.drop(2).map { line ->
            val parts = line.split('\t')
            require(parts.size == 2)
            Move(parts[1], parts[0])
        }
        require(pairs == moves(batch, pairs.map { it.from })) { "Recovery map paths do not match the trash batch" }
        return Recovery(lines.first().removePrefix(prefix), pairs)
    }
    fun manifest(title: String, moves: List<Move>): String = buildString {
        appendLine("Marquee recoverable deletion: " + title.replace('\n', ' ').replace('\r', ' '))
        appendLine("Check both paths before restoring. Never overwrite an existing original.")
        moves.forEach { appendLine("${it.to}\t${it.from}") }
    }
}
