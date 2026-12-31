package com.follow.clash.core

import android.net.InetAddresses
import android.os.Build
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

data class TunOptions(
    val mtu: Int,
    val address: List<String>,
    val dns: List<String>,
    val congestionController: String?,
) {
    fun params(handle: Long): Map<String, Any?> =
        buildMap {
            put("source", mapOf("kind" to "inherited", "handle" to handle))
            put("mtu", mtu)
            put("address", address)
            put("dns", dns)
            congestionController?.takeIf { it.isNotEmpty() }?.let { put("congestionController", it) }
        }
}

object Core {
    private val client by lazy {
        CoreClient(NativeCore, log = { message -> Log.w(TAG, message) })
    }

    private val releasing = AtomicBoolean()
    private val tunLock = Any()

    fun load() = NativeCore.load()

    fun forceGC() {
        if (!releasing.compareAndSet(false, true)) return
        client.callAsync("core.releaseMemory").whenComplete { _, _ -> releasing.set(false) }
    }

    fun setMitmPressure(level: Int) {
        client.send("core.setPressure", mapOf("level" to level))
    }

    fun updateNetwork(
        dns: List<String>?,
        interfaceChanged: Boolean,
        defaultInterface: String?,
        gateway: String?,
    ): Boolean =
        client.send(
            "network.update",
            buildMap<String, Any> {
                if (dns != null) put("dnsServers", dns)
                if (interfaceChanged) put("interfaceChanged", true)
                if (defaultInterface != null) put("defaultInterface", defaultInterface)
                if (gateway != null) put("gateway", gateway)
            },
        )

    fun closeIdle() {
        client.send("network.closeIdle")
    }

    // The descriptor is the Core's from the adoption on, whatever the start does.
    fun startTun(
        fd: Int,
        protect: (Int) -> Boolean,
        resolveUid: (protocol: Int, source: InetSocketAddress, target: InetSocketAddress) -> Int,
        resolvePackage: (uid: Int) -> String,
        options: TunOptions,
    ) = synchronized(tunLock) {
        NativeCore.setPlatformHost(Host(protect, resolveUid, resolvePackage))
        try {
            val handle = NativeCore.adoptFd(fd)
            check(handle != 0L) { "the core is not running" }
            client.call("tun.start", options.params(handle))
        } catch (error: Exception) {
            NativeCore.setPlatformHost(null)
            throw error
        }
    }

    /** Whether the Core has no tunnel now. */
    fun stopTun(): Boolean = synchronized(tunLock) {
        val isStopped = try {
            client.call("tun.stop")
            true
        } catch (error: CoreCallException) {
            Log.w(TAG, "tun.stop failed: ${error.message}")
            hasNoTunnel(error)
        }
        // The connections of one that is still up are protected as before.
        if (isStopped) NativeCore.setPlatformHost(null)
        isStopped
    }

    fun watchTraffic(
        onlyProxy: Boolean,
        onLost: () -> Unit,
        onTraffic: (up: Long, down: Long) -> Unit,
    ): AutoCloseable = client.watchTraffic(onlyProxy, onLost, onTraffic)

    private class Host(
        private val protect: (Int) -> Boolean,
        private val resolveUid: (Int, InetSocketAddress, InetSocketAddress) -> Int,
        private val resolvePackage: (Int) -> String,
    ) : PlatformHost {
        override fun protect(fd: Int): Boolean = runCatching { protect.invoke(fd) }.getOrDefault(false)

        override fun resolveUid(
            protocol: Int,
            source: String,
            target: String,
        ): Int =
            runCatching {
                resolveUid.invoke(protocol, socketAddress(source), socketAddress(target))
            }.getOrDefault(-1)

        override fun resolvePackage(uid: Int): String = runCatching { resolvePackage.invoke(uid) }.getOrDefault("")
    }

    private fun socketAddress(address: String): InetSocketAddress {
        val separator = address.lastIndexOf(':')
        require(separator > 0 && separator < address.lastIndex) { "Invalid address: $address" }
        val rawHost = address.substring(0, separator)
        val host =
            if (rawHost.startsWith('[') && rawHost.endsWith(']')) {
                rawHost.substring(1, rawHost.length - 1)
            } else {
                rawHost
            }
        require(host.isNotEmpty()) { "Missing host in address: $address" }
        val port = requireNotNull(address.substring(separator + 1).toIntOrNull()) {
            "Invalid port in address: $address"
        }
        require(port in 0..65535) { "Invalid port in address: $address" }
        val inetAddress =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                InetAddresses.parseNumericAddress(host)
            } else {
                InetAddress.getByName(host)
            }
        return InetSocketAddress(inetAddress, port)
    }

    private const val TAG = "FlClash"
}
