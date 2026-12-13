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
    fun manifest(title: String, moves: List<Move>): String = buildString {
        appendLine("Marquee recoverable deletion: " + title.replace('\n', ' ').replace('\r', ' '))
        appendLine("Check both paths before restoring. Never overwrite an existing original.")
        moves.forEach { appendLine("${it.to}\t${it.from}") }
    }
}
