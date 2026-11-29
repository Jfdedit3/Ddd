package com.ddd.ubuplasma

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Reflect Android connectivity; never attempt to configure kernel network interfaces. */
class AndroidNetworkBridge(context: Context, private val root: File) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var last = ""
    private fun atomic(file: File, value: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".ddd-new")
        Files.deleteIfExists(tmp.toPath())
        tmp.writeText(value)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
    fun sync(): Boolean {
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val props = network?.let { cm.getLinkProperties(it) }
        val connected = network != null && caps != null
        val transport = when {
            !connected -> "none"
            caps!!.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "generic"
        }
        val dns = props?.dnsServers.orEmpty().mapNotNull { it.hostAddress?.substringBefore('%') }
            .filter { it.matches(Regex("[0-9a-fA-F:.]+")) && !it.startsWith("fe80:", true) }.distinct()
        val addresses = JSONArray()
        props?.linkAddresses.orEmpty().forEach {
            addresses.put(JSONObject().put("address", it.address.hostAddress?.substringBefore('%')).put("prefix", it.prefixLength))
        }
        val gateways = props?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress?.substringBefore('%') }.distinct()
        val state = JSONObject().put("connected", connected).put("transport", transport)
            .put("validated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            .put("captivePortal", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true)
            .put("metered", cm.isActiveNetworkMetered).put("addresses", addresses)
            .put("gateways", JSONArray(gateways)).put("dns", JSONArray(dns))
            .put("wifiEnabled", transport == "wifi")
        val serialized = state.toString()
        if (serialized == last) return false
        if (dns.isNotEmpty()) {
            atomic(File(root, "etc/resolv.conf"), dns.take(3).joinToString("\n", postfix="\n") { "nameserver $it" } + "options timeout:2 attempts:2\n")
        }
        atomic(File(root, "etc/droiddeck-network.json"), serialized)
        last = serialized
        return true
    }
}
