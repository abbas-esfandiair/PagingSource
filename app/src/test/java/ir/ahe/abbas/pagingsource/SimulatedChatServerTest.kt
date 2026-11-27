package ir.ahe.abbas.pagingsource

import ir.ahe.abbas.pagingsource.data.remote.SimulatedChatServer
import ir.ahe.abbas.windowpaging.core.model.AnchorMode
import ir.ahe.abbas.windowpaging.core.port.RemoteFetchRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedChatServerTest {

    @Test
    fun `server loads initial tail and centered jump window around distant message`() = runTest {
        val server = SimulatedChatServer(initialCount = 10_000)
        server.simulatedLatencyMs = 0L

        val tail = server.fetch(RemoteFetchRequest.Initial(count = 30, anchorMode = AnchorMode.TAIL))
        assertEquals(30, tail.items.size)
        assertEquals("msg-10000", tail.items.last().id)
        assertTrue(tail.hasMoreBefore)

        val jumped = server.fetch(
            RemoteFetchRequest.Around(
                targetKey = "msg-00042",
                beforeCount = 20,
                afterCount = 20,
            )
        )
        assertEquals(41, jumped.items.size)
        assertEquals("msg-00022", jumped.items.first().id)
        assertEquals("msg-00042", jumped.items[20].id)
        assertEquals("msg-00062", jumped.items.last().id)
    }
}
