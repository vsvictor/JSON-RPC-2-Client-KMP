package com.vsvictor.jsonrpckmp

import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_call
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_binary_exchange_create
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_binary_exchange_execute
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_binary_exchange_cancel
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_binary_exchange_release
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_bytes_free
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_connect
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_disconnect
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_notify
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_release
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_receive_incoming
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_restore_connection
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_set_max_missed_pongs
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_set_ping_frequency
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_set_request_timeout
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_transport_ping
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_transport_ping_with_timeout
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_take_liveness_log
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_client_supports_incoming
import com.vsvictor.jsonrpckmp.ffi.jsonrpc_string_free
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CValuesRef
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSLock
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

internal actual val isIosPlatform: Boolean = true
internal actual val binaryExchangeDispatcher: CoroutineDispatcher = Dispatchers.Default

@OptIn(ExperimentalForeignApi::class)
internal actual fun connectPlatform(options: NativeConnectionOptions): PlatformRpcClient = memScoped {
    val error = alloc<CPointerVar<ByteVar>>()
    error.value = null
    val handle = jsonrpc_client_connect(options.toJson().cstr, error.ptr)
        ?: throw ffiException(error.value)
    IosRpcClient(handle)
}

internal actual fun readCertificateFile(path: String): ByteArray {
    val data = NSData.dataWithContentsOfFile(path)
        ?: throw IllegalArgumentException("Unable to read certificate file: $path")
    return data.toByteArray()
}

internal actual fun readCertificateAsset(name: String): ByteArray {
    val extensionStart = name.lastIndexOf('.')
    val fileName = if (extensionStart >= 0) name.substring(0, extensionStart) else name
    val extension = if (extensionStart >= 0) name.substring(extensionStart + 1) else null
    val path = NSBundle.mainBundle.pathForResource(
        name = fileName,
        ofType = extension,
    ) ?: throw IllegalArgumentException("Certificate asset not found in the main bundle: $name")
    val data = NSData.dataWithContentsOfFile(path)
        ?: throw IllegalArgumentException("Unable to read certificate asset: $name")
    return data.toByteArray()
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val output = ByteArray(size)
    if (size > 0) {
        val source = bytes ?: throw IllegalStateException("Certificate data has no byte buffer")
        output.usePinned { pinned -> memcpy(pinned.addressOf(0), source, size.toULong()) }
    }
    return output
}

@OptIn(ExperimentalForeignApi::class)
private class IosRpcClient(private val handle: COpaquePointer) : PlatformRpcClient {
    override fun createBinaryExchange(payload: ByteArray): PlatformBinaryExchange = memScoped {
        val error = alloc<CPointerVar<ByteVar>>()
        error.value = null
        val exchange = if (payload.isEmpty()) {
            jsonrpc_binary_exchange_create(handle, null, 0uL, error.ptr)
        } else {
            payload.usePinned {
                jsonrpc_binary_exchange_create(handle, it.addressOf(0).reinterpret(), payload.size.toULong(), error.ptr)
            }
        } ?: throw ffiException(error.value)
        IosBinaryExchange(exchange)
    }

    override fun call(method: String, paramsJson: String?): String = memScoped {
        val error = alloc<CPointerVar<ByteVar>>()
        error.value = null
        val result = jsonrpc_client_call(handle, method.cstr, paramsJson?.cstr, error.ptr)
            ?: throw ffiException(error.value)
        try {
            result.toKString()
        } finally {
            jsonrpc_string_free(result)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private class IosBinaryExchange(private val handle: COpaquePointer) : PlatformBinaryExchange {
        private val lock = NSLock()
        private var released = false

        override fun execute(): ByteArray = memScoped {
            val data = alloc<CPointerVar<UByteVar>>()
            val length = alloc<ULongVar>()
            val error = alloc<CPointerVar<ByteVar>>()
            data.value = null
            length.value = 0uL
            error.value = null
            if (jsonrpc_binary_exchange_execute(handle, data.ptr, length.ptr, error.ptr) != 0) {
                throw ffiException(error.value)
            }
            val pointer = data.value
            try {
                check(length.value <= Int.MAX_VALUE.toULong()) { "Binary response is too large" }
                val result = ByteArray(length.value.toInt())
                if (result.isNotEmpty()) {
                    checkNotNull(pointer) { "Binary response has no data" }
                    result.usePinned { memcpy(it.addressOf(0), pointer, length.value) }
                }
                result
            } finally {
                if (pointer != null) jsonrpc_bytes_free(pointer)
            }
        }

        override fun cancel() {
            lock.lock()
            try {
                if (!released) jsonrpc_binary_exchange_cancel(handle)
            } finally {
                lock.unlock()
            }
        }

        override fun release() {
            lock.lock()
            try {
                if (!released) {
                    released = true
                    jsonrpc_binary_exchange_release(handle)
                }
            } finally {
                lock.unlock()
            }
        }
    }

    override fun notify(method: String, paramsJson: String?) = checked { error ->
        jsonrpc_client_notify(handle, method.cstr, paramsJson?.cstr, error)
    }

    override fun transportPing() = checked { error -> jsonrpc_client_transport_ping(handle, error) }
    override fun transportPing(timeoutMillis: ULong) = checked { error ->
        jsonrpc_client_transport_ping_with_timeout(handle, timeoutMillis, error)
    }
    override fun restoreConnection(timeoutMillis: ULong) = checked { error ->
        jsonrpc_client_restore_connection(handle, timeoutMillis, error)
    }
    override fun setPingFrequency(frequencyMillis: ULong) = checked { error ->
        jsonrpc_client_set_ping_frequency(handle, frequencyMillis, error)
    }
    override fun setMaxMissedPongs(count: UInt) = checked { error ->
        jsonrpc_client_set_max_missed_pongs(handle, count, error)
    }
    override fun setRequestTimeout(timeoutMillis: ULong) = checked { error ->
        jsonrpc_client_set_request_timeout(handle, timeoutMillis, error)
    }
    override fun disconnect() = checked { error -> jsonrpc_client_disconnect(handle, error) }
    override fun takeLivenessLog(): String = memScoped {
        val error = alloc<CPointerVar<ByteVar>>()
        error.value = null
        val result = jsonrpc_client_take_liveness_log(handle, error.ptr)
            ?: throw ffiException(error.value)
        try {
            result.toKString()
        } finally {
            jsonrpc_string_free(result)
        }
    }
    override fun supportsIncoming(): Boolean = jsonrpc_client_supports_incoming(handle) != 0
    override fun receiveIncoming(timeoutMillis: ULong): String? = memScoped {
        val message = alloc<CPointerVar<ByteVar>>()
        val error = alloc<CPointerVar<ByteVar>>()
        message.value = null
        error.value = null
        when (jsonrpc_client_receive_incoming(handle, timeoutMillis, message.ptr, error.ptr)) {
            1 -> {
                val value = message.value
                    ?: throw IllegalStateException("Incoming message was returned without data")
                try {
                    value.toKString()
                } finally {
                    jsonrpc_string_free(value)
                }
            }
            0 -> null
            else -> throw ffiException(error.value)
        }
    }
    override fun release() = jsonrpc_client_release(handle)

    private inline fun checked(block: (CValuesRef<CPointerVar<ByteVar>>) -> Int) = memScoped {
        val error = alloc<CPointerVar<ByteVar>>()
        error.value = null
        if (block(error.ptr) != 0) throw ffiException(error.value)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun ffiException(error: CPointer<ByteVar>?): IllegalStateException {
    val message = error?.toKString() ?: "JSON-RPC native call failed without an error message"
    if (error != null) jsonrpc_string_free(error)
    return IllegalStateException(message)
}
