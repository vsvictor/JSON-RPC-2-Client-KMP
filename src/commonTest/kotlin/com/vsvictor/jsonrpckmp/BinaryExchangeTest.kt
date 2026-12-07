package com.vsvictor.jsonrpckmp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BinaryExchangeTest {
    @Test
    fun exchangesRawBytesAndReleasesHandle() = runBlocking {
        val exchange = FakeExchange(byteArrayOf(0, -1, 10))
        val native = FakeClient(exchange)
        val request = byteArrayOf(1, 0, -128)
        val result = JsonRpcClient(native).exchangeBinary(request)
        withTimeout(5_000) { exchange.released.await() }
        assertContentEquals(request, native.payload)
        assertContentEquals(byteArrayOf(0, -1, 10), result)
    }

    @Test
    fun cancellationReachesNativeAndReleasesHandle() = runBlocking {
        val exchange = FakeExchange(waitForCancellation = true)
        val operation = async { JsonRpcClient(FakeClient(exchange)).exchangeBinary(byteArrayOf(1)) }
        withTimeout(5_000) { exchange.started.await() }
        operation.cancelAndJoin()
        withTimeout(5_000) { exchange.released.await() }
        assertTrue(exchange.cancelled.isCompleted)
    }

    @Test
    fun nativeErrorsPropagateAndHandleIsReleased() = runBlocking {
        val exchange = FakeExchange(failure = IllegalStateException("native error"))
        val error = assertFailsWith<IllegalStateException> {
            JsonRpcClient(FakeClient(exchange)).exchangeBinary(byteArrayOf())
        }
        withTimeout(5_000) { exchange.released.await() }
        assertEquals("native error", error.message)
    }

    @Test
    fun binaryMustBeEnabledOnlyForSupportedTransports() {
        for (transport in listOf(RpcTransport.TCP, RpcTransport.TLS, RpcTransport.QUIC)) {
            JsonRpcClientBuilder.builder(transport, "localhost", 1).binaryEnabled()
        }
        assertFailsWith<IllegalArgumentException> {
            JsonRpcClientBuilder.builder(RpcTransport.WS_QUIC, "localhost", 1).binaryEnabled()
        }
    }

    @Test
    fun disconnectedClientRejectsBinaryExchange() = runBlocking {
        val exchange = FakeExchange()
        val client = JsonRpcClient(FakeClient(exchange))
        client.disconnect()
        assertFailsWith<IllegalStateException> { client.exchangeBinary(byteArrayOf(1)) }
        assertTrue(!exchange.started.isCompleted)
    }

    private class FakeExchange(
        private val result: ByteArray = byteArrayOf(),
        private val failure: Throwable? = null,
        private val waitForCancellation: Boolean = false,
    ) : PlatformBinaryExchange {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()

        override fun execute(): ByteArray {
            started.complete(Unit)
            if (waitForCancellation) runBlocking { cancelled.await() }
            failure?.let { throw it }
            return result
        }

        override fun cancel() {
            cancelled.complete(Unit)
        }

        override fun release() {
            released.complete(Unit)
        }
    }

    private class FakeClient(private val exchange: PlatformBinaryExchange) : PlatformRpcClient {
        var payload: ByteArray = byteArrayOf()
        override fun createBinaryExchange(payload: ByteArray): PlatformBinaryExchange {
            this.payload = payload.copyOf()
            return exchange
        }
        override fun call(method: String, paramsJson: String?) = error("Unexpected call")
        override fun notify(method: String, paramsJson: String?) = Unit
        override fun transportPing() = Unit
        override fun transportPing(timeoutMillis: ULong) = Unit
        override fun restoreConnection(timeoutMillis: ULong) = Unit
        override fun setPingFrequency(frequencyMillis: ULong) = Unit
        override fun setMaxMissedPongs(count: UInt) = Unit
        override fun setRequestTimeout(timeoutMillis: ULong) = Unit
        override fun takeLivenessLog() = ""
        override fun supportsIncoming() = false
        override fun receiveIncoming(timeoutMillis: ULong): String? = null
        override fun disconnect() = Unit
        override fun release() = Unit
    }
}
