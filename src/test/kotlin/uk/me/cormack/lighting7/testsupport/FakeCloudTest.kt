package uk.me.cormack.lighting7.testsupport

import org.junit.Test
import uk.me.cormack.lighting7.cloud.protocol.CloudPaths
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeCloudTest {

    /**
     * A channel that ends after its server's event loop has stopped can throw into the global coroutine
     * handler, which fails the next `runTest` in the fork. Netty logs each late end it refuses.
     */
    @Test
    fun `closing the fake ends its channels before their event loops stop`() {
        val (_, refused) = captureLogs("io.netty.util.concurrent.DefaultPromise.rejectedExecution") {
            repeat(5) { FakeCloud().use(::openChannel) }
        }
        assertEquals(emptyList(), refused)
    }

    /** Connect to [fake]'s desk channel, and wait for its challenge. */
    private fun openChannel(fake: FakeCloud) {
        val challenged = CountDownLatch(1)
        HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(
            URI(fake.baseUrl.replaceFirst("http", "ws") + CloudPaths.DESK_CHANNEL),
            object : WebSocket.Listener {
                override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                    challenged.countDown()
                    return super.onText(webSocket, data, last)
                }
            },
        ).get(10, TimeUnit.SECONDS)
        assertTrue(challenged.await(10, TimeUnit.SECONDS), "the fake sent no challenge")
    }
}
