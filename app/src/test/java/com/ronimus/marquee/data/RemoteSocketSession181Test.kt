package com.ronimus.marquee.data

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSocketSession181Test {
    @Test fun rejectsExcessClientsAndReleasesCapacity() {
        RemoteSocketSession(ServerSocket(), maxClients = 1).use { session ->
            val first = Socket()
            val excess = Socket()
            val next = Socket()
            assertTrue(session.admit(first))
            assertFalse(session.admit(excess))
            assertTrue(excess.isClosed)
            session.release(first)
            assertTrue(first.isClosed)
            assertTrue(session.admit(next))
        }
    }

    @Test fun shutdownClosesListenerAndAcceptedClients() {
        val loopback = InetAddress.getLoopbackAddress()
        val listener = ServerSocket(0, 1, loopback)
        RemoteSocketSession(listener).use { session ->
            Socket(loopback, listener.localPort).use {
                val accepted = listener.accept()
                assertTrue(session.admit(accepted))
                session.close()
                assertTrue(listener.isClosed)
                assertTrue(accepted.isClosed)
                // Completion of the old handler may arrive after shutdown.
                session.release(accepted)
            }
        }
    }

    @Test fun shutdownRejectsLateAcceptWithoutAffectingReplacement() {
        RemoteSocketSession(ServerSocket()).use { old ->
            old.close()
            RemoteSocketSession(ServerSocket()).use { replacement ->
                val late = Socket()
                val current = Socket()
                assertFalse(old.admit(late))
                assertTrue(late.isClosed)
                assertTrue(replacement.admit(current))
                old.close()
                assertFalse(current.isClosed)
                assertFalse(replacement.isClosed)
            }
        }
    }
}
