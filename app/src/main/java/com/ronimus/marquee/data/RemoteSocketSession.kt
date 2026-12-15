package com.ronimus.marquee.data

import java.io.Closeable
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket

/** Owns one LAN listener and its bounded set of accepted connections. */
internal class RemoteSocketSession(
    private val listener: ServerSocket,
    private val maxClients: Int = 8,
) : Closeable {
    private val clients = mutableSetOf<Socket>()
    val isClosed: Boolean get() = listener.isClosed

    init {
        require(maxClients > 0)
    }

    /** If shutdown wins the accept/admit race, close the accepted socket immediately. */
    @Synchronized
    fun admit(socket: Socket): Boolean {
        if (isClosed || clients.size >= maxClients) {
            closeQuietly(socket)
            return false
        }
        clients.add(socket)
        return true
    }

    @Synchronized
    fun release(socket: Socket) {
        clients.remove(socket)
        closeQuietly(socket)
    }

    @Synchronized
    override fun close() {
        closeQuietly(listener)
        clients.forEach(::closeQuietly)
        clients.clear()
    }

    private fun closeQuietly(resource: Closeable) {
        try {
            resource.close()
        } catch (_: IOException) {
            // Best-effort shutdown; still close every other owned resource.
        }
    }
}
