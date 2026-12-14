package com.example.companion2

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import org.json.JSONObject

// Where Orbit Desk (desk/orbit_desk.py, a small program on your computer) listens
const val DESK_PORT = 47800
const val DESK_DISCOVERY_PORT = 47801

fun parseHostPort(raw: String): Pair<String, Int> {
    var s = raw.trim()
    if (s.startsWith("http://", ignoreCase = true)) {
        s = s.substring(7)
    } else if (s.startsWith("https://", ignoreCase = true)) {
        s = s.substring(8)
    }
    s = s.substringBefore('/')
    val host = s.substringBefore(':').trim()
    val port = s.substringAfter(':', "").toIntOrNull() ?: DESK_PORT
    return host to port
}

// A problem already in plain words, shown to the person as it is
class DeskProblem(message: String) : Exception(message)

// Talks to Orbit Desk on your computer, so Orbit can look at your screen when you ask
// ("what do you think of this?") and hear news from coding agents. Everything stays on your home
// network.
//
// Pairing happens once, with the 6-digit code the computer shows: the phone and the computer
// swap keys and each proves it knows the code, which gives them a shared secret nobody else on
// the network can work out. After that the code is never sent: each request is signed with the
// secret, and the computer's answers (screen pictures, news) are encrypted with it.
//
// Plain sockets are used on purpose: it's a tiny local request, and Android blocks unencrypted
// HTTP libraries by default (which is right for the internet; here the content is encrypted by
// us instead, and it never leaves the house).
class DeskLink(private val settings: Settings, private val context: Context? = null) {
    // How the connection for agent news is doing (shown in settings; set by AgentBridge)
    @Volatile var agentState = "Désactivé"

    private class Answer(val status: Int, val headers: Map<String, String>, val body: ByteArray)

    private fun wifiNetwork(): Network? {
        return try {
            val ctx = context ?: run {
                Log.d("OrbitDesk", "wifiNetwork: context is null")
                return null
            }
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: run {
                Log.d("OrbitDesk", "wifiNetwork: ConnectivityManager is null")
                return null
            }
            val networks = cm.allNetworks
            var candidate: Network? = null
            for (net in networks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val hasValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    Log.d("OrbitDesk", "wifiNetwork candidate: net=$net, VALIDATED=$hasValidated, INTERNET=$hasInternet")
                    if (hasValidated || hasInternet) {
                        Log.d("OrbitDesk", "wifiNetwork selected valid Wi-Fi network: $net")
                        return net
                    }
                    if (candidate == null) {
                        candidate = net
                    }
                }
            }
            Log.d("OrbitDesk", "wifiNetwork selected fallback Wi-Fi network: $candidate")
            candidate
        } catch (e: Exception) {
            Log.d("OrbitDesk", "wifiNetwork error: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun localWifiAddress(): Inet4Address? {
        val found = run {
            try {
                val ctx = context
                if (ctx != null) {
                    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    val net = wifiNetwork()
                    if (cm != null && net != null) {
                        val lp = cm.getLinkProperties(net)
                        if (lp != null) {
                            for (la in lp.linkAddresses) {
                                val addr = la.address
                                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                    return@run addr
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {}

            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                if (interfaces != null) {
                    val list = mutableListOf<NetworkInterface>()
                    while (interfaces.hasMoreElements()) {
                        val ni = interfaces.nextElement()
                        val isUpAndNotLoopback = runCatching { ni.isUp && !ni.isLoopback }.getOrDefault(false)
                        if (isUpAndNotLoopback) {
                            list.add(ni)
                        }
                    }
                    list.sortByDescending { it.name.lowercase().startsWith("wlan") }
                    for (ni in list) {
                        val addrs = ni.inetAddresses
                        while (addrs.hasMoreElements()) {
                            val addr = addrs.nextElement()
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                return@run addr
                            }
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
        Log.d("OrbitDesk", "localWifiAddress: phone local IP = ${found?.hostAddress ?: "none"}")
        return found
    }

    fun localSubnets(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()

        runCatching {
            val ctx = context
            if (ctx != null) {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val net = wifiNetwork()
                if (cm != null && net != null) {
                    val lp = cm.getLinkProperties(net)
                    if (lp != null) {
                        for (la in lp.linkAddresses) {
                            val addr = la.address
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                val ip = addr.hostAddress ?: continue
                                if (ip.contains(".")) {
                                    val prefix = ip.substringBeforeLast(".") + "."
                                    if (result.none { it.first == prefix }) {
                                        result.add(prefix to ip)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (result.isEmpty()) {
            runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
                while (interfaces.hasMoreElements()) {
                    val ni = interfaces.nextElement()
                    val isUpAndNotLoopback = runCatching { ni.isUp && !ni.isLoopback }.getOrDefault(false)
                    if (!isUpAndNotLoopback || !ni.name.lowercase().startsWith("wlan") || ni.name.lowercase().contains("rmnet")) continue
                    val addrs = ni.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.contains(".")) {
                                val prefix = ip.substringBeforeLast(".") + "."
                                if (result.none { it.first == prefix }) {
                                    result.add(prefix to ip)
                                }
                            }
                        }
                    }
                }
            }
        }

        runCatching {
            val (host, _) = parseHostPort(settings.deskAddress)
            if (host.isNotBlank() && host.matches(Regex("^\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$"))) {
                val prefix = host.substringBeforeLast(".") + "."
                if (result.none { it.first == prefix }) {
                    result.add(prefix to "")
                }
            }
        }

        if (result.isEmpty()) {
            result.add("192.168.1." to "")
        }

        Log.d("OrbitDesk", "localSubnets: detected subnets = $result")
        return result
    }

    private fun wakeHost(host: String) {
        runCatching {
            DatagramSocket(null).use { socket ->
                bindToLocalWifi(socket)
                val data = "ORBIT-DESK?".toByteArray()
                val packet = DatagramPacket(data, data.size, InetSocketAddress(host, DESK_DISCOVERY_PORT))
                socket.send(packet)
            }
        }
    }

    private fun openLocalSocket(host: String, port: Int, timeoutMs: Int): Socket {
        Log.d("OrbitDesk", "openLocalSocket: connecting to $host:$port (timeoutMs=$timeoutMs)")
        wakeHost(host)

        val t1Timeout = maxOf(timeoutMs, 3500)
        val socket1 = Socket()
        try {
            socket1.tcpNoDelay = true
            socket1.connect(InetSocketAddress(host, port), t1Timeout)
            Log.d("OrbitDesk", "Attempt 1 connected successfully to $host:$port")
            return socket1
        } catch (e: Exception) {
            Log.d("OrbitDesk", "Attempt 1 failed for $host:$port: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { socket1.close() }
        }

        val t2Timeout = maxOf(timeoutMs, 4500)
        val socket2 = Socket()
        try {
            socket2.tcpNoDelay = true
            runCatching { wifiNetwork()?.bindSocket(socket2) }
            socket2.connect(InetSocketAddress(host, port), t2Timeout)
            Log.d("OrbitDesk", "Attempt 2 (Wi-Fi bound) connected successfully to $host:$port")
            return socket2
        } catch (e: Exception) {
            Log.d("OrbitDesk", "Attempt 2 failed for $host:$port: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { socket2.close() }
        }

        wakeHost(host)
        runCatching { Thread.sleep(250) }

        val t3Timeout = maxOf(timeoutMs, 5000)
        val socket3 = Socket()
        try {
            socket3.tcpNoDelay = true
            runCatching { wifiNetwork()?.bindSocket(socket3) }
            socket3.connect(InetSocketAddress(host, port), t3Timeout)
            Log.d("OrbitDesk", "Attempt 3 (Wi-Fi bound + wakeHost) connected successfully to $host:$port")
            return socket3
        } catch (e: Exception) {
            Log.d("OrbitDesk", "Attempt 3 failed for $host:$port: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { socket3.close() }
            throw e
        }
    }

    private fun bindToLocalWifi(socket: DatagramSocket) {
        runCatching { socket.reuseAddress = true }
        if (!socket.isBound) {
            runCatching {
                val wifiIp = localWifiAddress()
                val bindAddr = if (wifiIp != null) InetSocketAddress(wifiIp, 0) else InetSocketAddress(0)
                socket.bind(bindAddr)
            }
        }
        runCatching { wifiNetwork()?.bindSocket(socket) }
    }

    private fun localBroadcastAddresses(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val broadcast = ia.broadcast
                    if (broadcast != null) {
                        list.add(broadcast)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("Orbit", "Couldn't get local broadcast addresses", e)
        }
        list.add(InetAddress.getByName("255.255.255.255"))
        return list.distinctBy { it.hostAddress }
    }



    // Looks for computers running Orbit Desk on the network. Calls back (on a background
    // thread) with each one found: its name and address.
    fun find(done: (List<Pair<String, String>>) -> Unit) {
        thread(name = "desk-find") {
            Log.d("OrbitDesk", "find: starting search for Orbit Desk (knownHost=${settings.deskAddress})")
            val found = mutableListOf<Pair<String, String>>()
            val wifiManager = context?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val multicastLock = wifiManager?.createMulticastLock("orbit-desk-find")?.apply {
                setReferenceCounted(false)
            }
            var executor: java.util.concurrent.ExecutorService? = null
            try {
                multicastLock?.acquire()

                fun scanHost(targetIp: String, timeoutMs: Int) {
                    try {
                        try {
                            val url = URL("http://$targetIp:$DESK_PORT/hello")
                            val conn = (wifiNetwork()?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
                            conn.requestMethod = "GET"
                            conn.connectTimeout = 4000
                            conn.readTimeout = timeoutMs
                            conn.useCaches = false
                            val status = conn.responseCode
                            if (status == 200) {
                                val bodyBytes = conn.inputStream.use { it.readBytes() }
                                val jsonStr = String(bodyBytes, Charsets.UTF_8).trim()
                                if (jsonStr.startsWith("{")) {
                                    val json = JSONObject(jsonStr)
                                    if (json.optString("app") == "orbit-desk") {
                                        val name = json.optString("name").ifBlank { targetIp }
                                        val address = "$targetIp:$DESK_PORT"
                                        Log.d("OrbitDesk", "scanHost via HttpURLConnection found Orbit Desk at $address ($name)")
                                        synchronized(found) {
                                            if (found.none { it.second == address }) {
                                                found.add(name to address)
                                            }
                                        }
                                        conn.disconnect()
                                        return
                                    }
                                }
                            }
                            conn.disconnect()
                        } catch (e: Exception) {
                            Log.d("OrbitDesk", "scanHost HttpURLConnection failed for $targetIp: ${e.javaClass.simpleName}: ${e.message}, falling back to openLocalSocket")
                        }

                        openLocalSocket(targetIp, DESK_PORT, timeoutMs).use { socket ->
                            socket.soTimeout = timeoutMs
                            val req = "GET /hello HTTP/1.0\r\nHost: $targetIp\r\n\r\n"
                            val out = socket.getOutputStream()
                            out.write(req.toByteArray(Charsets.UTF_8))
                            out.flush()

                            val all = ByteArrayOutputStream()
                            val input = socket.getInputStream()
                            val buffer = ByteArray(2048)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                all.write(buffer, 0, n)
                                if (all.size() > 64 * 1024) break
                            }
                            val bytes = all.toByteArray()
                            val split = indexOf(bytes, "\r\n\r\n".toByteArray())
                            if (split >= 0) {
                                val bodyBytes = bytes.copyOfRange(split + 4, bytes.size)
                                val jsonStr = String(bodyBytes, Charsets.UTF_8).trim()
                                if (jsonStr.startsWith("{")) {
                                    val json = JSONObject(jsonStr)
                                    if (json.optString("app") == "orbit-desk") {
                                        val name = json.optString("name").ifBlank { targetIp }
                                        val address = "$targetIp:$DESK_PORT"
                                        Log.d("OrbitDesk", "scanHost via openLocalSocket found Orbit Desk at $address ($name)")
                                        synchronized(found) {
                                            if (found.none { it.second == address }) {
                                                found.add(name to address)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                        // Ignore failure for individual host scan
                    }
                }

                val (knownHost, _) = parseHostPort(settings.deskAddress)
                if (knownHost.isNotBlank() && knownHost.matches(Regex("^\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$"))) {
                    Log.d("OrbitDesk", "find: testing knownHost $knownHost")
                    scanHost(knownHost, 1500)
                    val knownFound = synchronized(found) { found.any { it.second.startsWith(knownHost) } }
                    Log.d("OrbitDesk", "find: knownHost $knownHost scan result = $knownFound")
                }

                val shouldScanSubnet = synchronized(found) { found.isEmpty() }
                if (shouldScanSubnet) {
                    Log.d("OrbitDesk", "find: knownHost not found or empty, starting subnet TCP scan")
                    val pool = Executors.newFixedThreadPool(24)
                    executor = pool
                    var count = 0
                    val subnets = localSubnets()
                    for ((subnetPrefix, localIp) in subnets) {
                        for (i in 1..254) {
                            val targetIp = "$subnetPrefix$i"
                            if (localIp.isNotBlank() && targetIp == localIp) continue
                            if (knownHost.isNotBlank() && targetIp == knownHost) continue
                            pool.execute { scanHost(targetIp, 1000) }
                            count++
                            if (count % 4 == 0) {
                                try {
                                    Thread.sleep(8)
                                } catch (_: InterruptedException) {
                                }
                            }
                        }
                    }
                }

                executor?.shutdown()
                executor?.awaitTermination(2500, TimeUnit.MILLISECONDS)
                executor?.shutdownNow()

                val tcpFoundCount = synchronized(found) { found.size }
                Log.d("OrbitDesk", "find: TCP scan completed, found $tcpFoundCount hosts")

                // UDP broadcast discovery
                var udpResponseCount = 0
                DatagramSocket(null).use { socket ->
                    bindToLocalWifi(socket)
                    socket.broadcast = true
                    socket.soTimeout = 300
                    val ask = "ORBIT-DESK?".toByteArray()
                    val broadcastAddresses = localBroadcastAddresses()

                    val sendBroadcasts = {
                        for (addr in broadcastAddresses) {
                            try {
                                socket.send(DatagramPacket(ask, ask.size, addr, DESK_DISCOVERY_PORT))
                            } catch (e: Exception) {
                                // Ignore individual send failure
                            }
                        }
                    }

                    sendBroadcasts()
                    val startTime = System.currentTimeMillis()
                    val until = startTime + 2000
                    var nextSendTime = startTime + 500
                    var sendCount = 1

                    val buffer = ByteArray(512)
                    while (System.currentTimeMillis() < until) {
                        val now = System.currentTimeMillis()
                        if (sendCount < 3 && now >= nextSendTime) {
                            sendBroadcasts()
                            sendCount++
                            nextSendTime = now + 500
                        }

                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (e: SocketTimeoutException) {
                            continue
                        }
                        // "ORBIT-DESK <port> <computer name>"
                        val parts = String(packet.data, 0, packet.length).trim().split(" ", limit = 3)
                        if (parts.size >= 2 && parts[0] == "ORBIT-DESK") {
                            udpResponseCount++
                            val address = "${packet.address.hostAddress}:${parts[1]}"
                            synchronized(found) {
                                if (found.none { it.second == address }) {
                                    found.add(parts.getOrElse(2) { address } to address)
                                }
                            }
                        }
                    }
                }

                Log.d("OrbitDesk", "find: UDP broadcast finished, received $udpResponseCount UDP responses")
            } catch (e: Exception) {
                Log.e("OrbitDesk", "Couldn't search for Orbit Desk", e)
            } finally {
                try {
                    multicastLock?.release()
                } catch (e: Exception) {
                    // Ignore release failure
                }
                try {
                    executor?.shutdownNow()
                } catch (_: Exception) {
                    // Ignore shutdown error
                }
            }
            Log.d("OrbitDesk", "find: search finished, total found = $found")
            done(found)
        }
    }

    // Pairs with the computer at the address, using the code it shows. Calls back (on a
    // background thread) with a message to show.
    fun pair(code: String, done: (String) -> Unit) {
        thread(name = "desk-pair") {
            Log.d("OrbitDesk", "pair: starting pairing")
            val message = try {
                "✓ Appairé avec ${pairNow(code.trim())}".also {
                    Log.d("OrbitDesk", "pair: success -> $it")
                }
            } catch (e: DeskProblem) {
                Log.e("OrbitDesk", "pair: DeskProblem -> ${e.message}")
                "✗ ${e.message}"
            } catch (e: Exception) {
                Log.e("OrbitDesk", "pair: Exception -> ${e.message}", e)
                val (host, port) = parseHostPort(settings.deskAddress)
                val target = if (host.isNotBlank()) "$host:$port" else settings.deskAddress.trim().ifBlank { "hôte inconnu" }
                val localIp = localWifiAddress()?.hostAddress ?: "aucune"
                val reason = e.message ?: e.javaClass.simpleName
                "✗ Impossible de joindre $target (IP locale : $localIp) : $reason. Orbit Desk est-il en cours d'exécution ?"
            }
            done(message)
        }
    }

    private fun pairNow(code: String): String {
        if (!code.matches(Regex("\\d{6}"))) throw DeskProblem("saisis le code à 6 chiffres affiché par Orbit Desk")
        // A random name for this phone, so the computer can tell paired phones apart
        val deviceId = settings.deskDeviceId.ifBlank {
            DeskCrypto.hex(DeskCrypto.random(16)).also { settings.deskDeviceId = it }
        }
        // 1) Swap public keys (a new key pair each time; only the shared secret is kept)
        val keys = DeskCrypto.newKeyPair()
        val phonePub = DeskCrypto.rawPublicKey(keys.public as ECPublicKey)
        val phoneNonce = DeskCrypto.random(16)
        val first = request(
            "POST", "/pair", JSONObject()
                .put("device_id", deviceId)
                .put("phone_pub", b64(phonePub))
                .put("phone_nonce", b64(phoneNonce))
                .toString().toByteArray()
        )
        when (first.status) {
            200 -> {}
            404 -> throw DeskProblem("Orbit Desk sur l'ordinateur est une version plus ancienne : mets à jour Orbit Desk sur l'ordinateur")
            else -> throw DeskProblem(problem(first))
        }
        val answer = JSONObject(String(first.body))
        val deskPub = unb64(answer.getString("desk_pub"))
        val deskNonce = unb64(answer.getString("desk_nonce"))
        val transcript = DeskCrypto.transcript(deviceId.toByteArray(), phonePub, phoneNonce, deskPub, deskNonce)
        val shared = DeskCrypto.sharedSecret(keys, deskPub)
        val secret = DeskCrypto.hkdf(shared, DeskCrypto.sha256(transcript), "orbit-desk v3".toByteArray())

        // 2) Prove we know the code (tied to this swap, so it can't be reused). The computer only
        // proves it knows the code after we have, so nobody can ask it for something to guess
        // the code against.
        val codeKey = code.toByteArray()
        val second = request(
            "POST", "/pair/confirm", JSONObject()
                .put("device_id", deviceId)
                .put("phone_proof", b64(DeskCrypto.hmac(codeKey, "phone".toByteArray() + transcript)))
                .toString().toByteArray()
        )
        when (second.status) {
            200 -> {}
            401 -> throw DeskProblem("le code d'appairage est incorrect")
            else -> throw DeskProblem(problem(second))
        }
        val confirmed = JSONObject(String(second.body))
        val deskProof = unb64(confirmed.optString("desk_proof"))
        // 3) Check the computer knows the code too: otherwise something else on the network
        // answered, pretending to be it
        if (!MessageDigest.isEqual(deskProof, DeskCrypto.hmac(codeKey, "desk".toByteArray() + transcript))) {
            throw DeskProblem(
                "l'ordinateur n'a pas pu prouver qu'il connaît le code, il s'agit peut-être d'un autre appareil. " +
                    "Non appairé ; réessaie sur ton réseau domestique"
            )
        }
        settings.deskSecret = b64(secret)
        settings.deskName = confirmed.optString("name").ifBlank { settings.deskName }
        settings.deskCode = ""  // not needed any more (and older versions kept it here)
        return settings.deskName.ifBlank { "l'ordinateur" }
    }

    // Checks the connection to the paired computer. Calls back (on a background thread) with a
    // message to show.
    fun test(done: (String) -> Unit) {
        thread(name = "desk-test") {
            Log.d("OrbitDesk", "test: testing connection to ${settings.deskAddress}")
            val message = try {
                val answer = signedGet("/check")
                when (answer.status) {
                    200 -> {
                        val info = JSONObject(String(answer.body))
                        settings.deskName = info.optString("name")
                        val msg = "✓ Connecté à ${settings.deskName}" +
                            if (info.optBoolean("paused")) " (le partage y est en pause)" else ""
                        Log.d("OrbitDesk", "test: success -> $msg")
                        msg
                    }
                    else -> {
                        val msg = "✗ " + problem(answer)
                        Log.d("OrbitDesk", "test: non-200 -> $msg")
                        msg
                    }
                }
            } catch (e: DeskProblem) {
                Log.e("OrbitDesk", "test: DeskProblem -> ${e.message}")
                "✗ ${e.message}"
            } catch (e: Exception) {
                Log.e("OrbitDesk", "test: Exception -> ${e.message}", e)
                val (host, port) = parseHostPort(settings.deskAddress)
                val target = if (host.isNotBlank()) "$host:$port" else settings.deskAddress.trim().ifBlank { "hôte inconnu" }
                val localIp = localWifiAddress()?.hostAddress ?: "aucune"
                val reason = e.message ?: e.javaClass.simpleName
                "✗ Impossible de joindre $target (IP locale : $localIp) : $reason. Orbit Desk est-il en cours d'exécution ?"
            }
            done(message)
        }
    }

    // A picture of the computer's screen (JPEG), or why not. Call from a background thread.
    fun screenshot(): Result<ByteArray> = try {
        Log.d("OrbitDesk", "screenshot: requesting screen capture")
        val answer = signedGet("/screen")
        if (answer.status == 200) {
            Log.d("OrbitDesk", "screenshot: success (${answer.body.size} bytes)")
            Result.success(answer.body)
        } else {
            Log.d("OrbitDesk", "screenshot: non-200 status ${answer.status}")
            Result.failure(Exception(problem(answer)))
        }
    } catch (e: DeskProblem) {
        Log.e("OrbitDesk", "screenshot: DeskProblem -> ${e.message}")
        Result.failure(e)
    } catch (e: Exception) {
        Log.e("OrbitDesk", "screenshot: Exception -> ${e.message}", e)
        Result.failure(Exception("impossible de joindre l'ordinateur (Orbit Desk est-il en cours d'exécution ?)"))
    }

    // News from agents on the computer. Orbit Desk holds the request open (about 15 seconds)
    // until there's news, so it arrives the moment it's sent. Orbit says how it's doing in the
    // same request (is someone at the desk, is it asleep...), for agents that ask.
    // `quick`: answer straight away (when it first connects, to know it works)
    fun events(since: Long, boot: String, status: Map<String, String>, quick: Boolean = false): Result<AgentBatch> = try {
        val query = (mapOf("since" to since.toString(), "boot" to boot) + status +
            (if (quick) mapOf("wait" to "0") else emptyMap())).entries
            .joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val answer = signedGet("/events?$query", readTimeoutMs = 30_000)
        when (answer.status) {
            200 -> {
                val json = JSONObject(String(answer.body))
                val list = json.optJSONArray("events")
                val events = (0 until (list?.length() ?: 0)).mapNotNull { i ->
                    list?.optJSONObject(i)?.let {
                        AgentEvent(
                            it.optLong("id"), it.optString("kind"), it.optString("message").take(240),
                            it.optString("source").take(60), it.optString("move")
                        )
                    }
                }
                Result.success(AgentBatch(events, json.optLong("next", since), json.optString("boot")))
            }
            404 -> Result.failure(Exception("Orbit Desk sur l'ordinateur est une version plus ancienne : mets-le à jour"))
            else -> Result.failure(Exception(problem(answer)))
        }
    } catch (e: DeskProblem) {
        Result.failure(e)
    } catch (e: Exception) {
        Result.failure(Exception("impossible de joindre l'ordinateur (Orbit Desk est-il en cours d'exécution ?)"))
    }

    private fun problem(answer: Answer): String {
        val error = try {
            JSONObject(String(answer.body)).optString("error")
        } catch (e: Exception) {
            ""
        }
        return when {
            // What Orbit Desk before pairing (version 2) says to a request without its code
            answer.status == 401 && error == "wrong pairing code" ->
                "Orbit Desk sur l'ordinateur est une version plus ancienne : mets à jour Orbit Desk sur l'ordinateur"
            answer.status == 401 -> error.ifBlank { "non appairé : appuie à nouveau sur Appairer" }
            answer.status == 423 -> "le partage est en pause sur l'ordinateur"
            answer.status == 429 -> "trop de codes incorrects ; attends une minute"
            else -> error.ifBlank { "l'ordinateur a répondu ${answer.status}" }
        }
    }

    // A request only this paired phone can make: signed with the shared secret, with the time and
    // a one-off random nonce, so a copy of it is useless to anyone else. The answer is decrypted;
    // one that was changed on the way (or isn't encrypted) is refused.
    private fun signedGet(path: String, readTimeoutMs: Int = 10_000): Answer {
        val secret = settings.deskSecret
        if (secret.isBlank()) {
            // A code but no secret: paired the old way, before Orbit Desk version 3
            throw DeskProblem(
                if (settings.deskCode.isNotBlank()) "Orbit Desk a été mis à jour : appuie à nouveau sur Appairer"
                else "pas encore appairé : saisis le code affiché par Orbit Desk et appuie sur Appairer"
            )
        }
        val key = unb64(secret)
        val authKey = DeskCrypto.hkdf(key, null, "auth".toByteArray())
        val encKey = DeskCrypto.hkdf(key, null, "enc".toByteArray())
        val time = (System.currentTimeMillis() / 1000).toString()
        val nonce = DeskCrypto.hex(DeskCrypto.random(16))
        val noBody = DeskCrypto.hex(DeskCrypto.sha256(ByteArray(0)))
        val sig = DeskCrypto.hex(DeskCrypto.hmac(authKey, "GET\n$path\n$time\n$nonce\n$noBody".toByteArray()))
        val answer = request(
            "GET", path, null,
            mapOf(
                "X-Orbit-Device" to settings.deskDeviceId, "X-Orbit-Time" to time,
                "X-Orbit-Nonce" to nonce, "X-Orbit-Sig" to sig
            ),
            readTimeoutMs
        )
        if (answer.status != 200) return answer
        val notTrusted = "la réponse de l'ordinateur n'a pas pu être vérifiée (modifiée en cours de route ?), elle a été ignorée"
        if (answer.headers["x-orbit-enc"] != "1") throw DeskProblem(notTrusted)
        val plain = try {
            DeskCrypto.open(encKey, answer.body, sig.toByteArray())
        } catch (e: GeneralSecurityException) {
            throw DeskProblem(notTrusted)
        } catch (e: IllegalArgumentException) {
            throw DeskProblem(notTrusted)
        }
        return Answer(200, answer.headers, plain)
    }

    // One small HTTP request; returns the status code, headers (lower-case names) and body
    private fun request(
        method: String,
        path: String,
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 10_000
    ): Answer {
        val (host, port) = parseHostPort(settings.deskAddress)
        if (host.isBlank()) throw DeskProblem("pas encore d'adresse d'ordinateur : appuie sur Trouver mon ordinateur")

        // 1) Primary transport attempt via HttpURLConnection
        try {
            val url = URL("http://$host:$port$path")
            val conn = (wifiNetwork()?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 4000
            conn.readTimeout = readTimeoutMs
            conn.useCaches = false
            headers.forEach { (name, value) -> conn.setRequestProperty(name, value) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Content-Length", body.size.toString())
                conn.outputStream.use { out ->
                    out.write(body)
                    out.flush()
                }
            }
            val status = conn.responseCode
            val answerHeaders = conn.headerFields.filterKeys { it != null }.entries.associate { (k, v) ->
                k.lowercase() to v.joinToString(", ")
            }
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val respBytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            conn.disconnect()
            Log.d("OrbitDesk", "request via HttpURLConnection success for $method $path: status=$status, bytes=${respBytes.size}")
            return Answer(status, answerHeaders, respBytes)
        } catch (e: Exception) {
            Log.d("OrbitDesk", "request via HttpURLConnection failed for $method $path: ${e.javaClass.simpleName}: ${e.message}, falling back to openLocalSocket")
        }

        // 2) Fallback transport via openLocalSocket
        openLocalSocket(host, port, 5000).use { socket ->
            socket.soTimeout = readTimeoutMs
            val head = StringBuilder("$method $path HTTP/1.0\r\nHost: $host\r\n")
            headers.forEach { (name, value) -> head.append("$name: $value\r\n") }
            if (body != null) {
                head.append("Content-Type: application/json\r\nContent-Length: ${body.size}\r\n")
            }
            head.append("\r\n")
            val out = socket.getOutputStream()
            out.write(head.toString().toByteArray())
            if (body != null) out.write(body)
            out.flush()
            // HTTP/1.0: the computer closes the connection when it's done
            val all = ByteArrayOutputStream()
            val input = socket.getInputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                all.write(buffer, 0, n)
                if (all.size() > 12_000_000) throw IllegalStateException("réponse trop volumineuse")
            }
            val bytes = all.toByteArray()
            val split = indexOf(bytes, "\r\n\r\n".toByteArray())
            if (split < 0 || bytes.isEmpty()) throw DeskProblem("réponse vide ou incomplète de $host:$port (${bytes.size} octets)")
            val lines = String(bytes, 0, split).lines()
            val status = lines.first().split(" ").getOrNull(1)?.toIntOrNull()
                ?: throw IllegalStateException("réponse étrange de l'ordinateur")
            val answerHeaders = lines.drop(1).filter { ':' in it }.associate {
                it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim()
            }
            Log.d("OrbitDesk", "request via openLocalSocket success for $method $path: status=$status, bytes=${bytes.size - (split + 4)}")
            return Answer(status, answerHeaders, bytes.copyOfRange(split + 4, bytes.size))
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = try {
        Base64.getDecoder().decode(text)
    } catch (e: IllegalArgumentException) {
        throw DeskProblem("réponse étrange de l'ordinateur")
    }
}

// The cryptography for Orbit Desk, from Android's built-in java.security and javax.crypto (no
// extra libraries). Kept apart from DeskLink so it can be tested on its own.
object DeskCrypto {
    private val randomness = SecureRandom()

    fun random(size: Int) = ByteArray(size).also { randomness.nextBytes(it) }

    // A new P-256 key pair (the curve also called secp256r1), used for one pairing only
    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    // Java hands out public keys wrapped in a longer format (X.509); Orbit Desk swaps just the
    // point itself: 0x04, then x and y as 32 bytes each ("uncompressed", 65 bytes in all)
    fun rawPublicKey(key: ECPublicKey): ByteArray =
        byteArrayOf(4) + fixed32(key.w.affineX) + fixed32(key.w.affineY)

    // The other way, after checking the point really is on the curve (a bad point is a known
    // way to trick a key swap into leaking secrets)
    fun publicKeyFromRaw(raw: ByteArray, params: ECParameterSpec): PublicKey {
        require(raw.size == 65 && raw[0] == 4.toByte()) { "not an uncompressed P-256 point" }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        val p = (params.curve.field as ECFieldFp).p
        val onCurve = x < p && y < p &&
            y.multiply(y).mod(p) == x.pow(3).add(params.curve.a.multiply(x)).add(params.curve.b).mod(p)
        require(onCurve) { "the computer's key isn't on the curve" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
    }

    // The secret both sides get from the key swap (ECDH): 32 bytes
    fun sharedSecret(mine: KeyPair, theirRaw: ByteArray): ByteArray {
        val theirs = publicKeyFromRaw(theirRaw, (mine.public as ECPublicKey).params)
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(mine.private)
        agreement.doPhase(theirs, true)
        return leftPad(agreement.generateSecret(), 32)
    }

    // Everything swapped while pairing, in a fixed order, each part after its length (4 bytes),
    // so two different swaps can never produce the same bytes. Must match orbit_desk.py.
    fun transcript(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) {
            out.write(byteArrayOf((part.size ushr 24).toByte(), (part.size ushr 16).toByte(),
                (part.size ushr 8).toByte(), part.size.toByte()))
            out.write(part)
        }
        return out.toByteArray()
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

    // HKDF with SHA-256 (RFC 5869), which turns one secret into separate keys for separate
    // jobs. Android has no built-in HKDF, but it's just two steps of HMAC. A missing salt means
    // 32 zero bytes, as the standard says.
    fun hkdf(key: ByteArray, salt: ByteArray?, info: ByteArray, length: Int = 32): ByteArray {
        val prk = hmac(salt ?: ByteArray(32), key)
        val out = ByteArrayOutputStream()
        var block = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            block = hmac(prk, block + info + byteArrayOf(counter.toByte()))
            out.write(block)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    // AES-256-GCM: a random 12-byte IV, then the encrypted bytes and their 16-byte tag. `aad`
    // ties the answer to the request it answers (it's that request's signature).
    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val iv = random(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return iv + cipher.doFinal(plain)
    }

    // Throws if anything was changed, or it was made with another key or for another request
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size >= 12 + 16) { "too short to be encrypted" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(aad)
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    // BigInteger gives as few bytes as it needs (sometimes with an extra 0 in front): make it 32
    private fun fixed32(n: BigInteger): ByteArray {
        val bytes = n.toByteArray()
        return if (bytes.size > 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else leftPad(bytes, 32)
    }

    private fun leftPad(bytes: ByteArray, size: Int): ByteArray =
        if (bytes.size >= size) bytes else ByteArray(size - bytes.size) + bytes
}
