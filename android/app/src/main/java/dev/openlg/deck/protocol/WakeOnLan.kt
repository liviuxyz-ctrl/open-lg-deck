package dev.openlg.deck.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * ⚡ Wake-on-LAN (WoL) Magic Packet Sender.
 *
 * When your LG OLED is in standby, its WebSocket server is asleep.
 * Blasting 6x 0xFF + 16x MAC on UDP port 9 politely kicks the NIC awake. ☕📺
 * (Make sure "Mobile TV On -> Turn On via Wi-Fi" is enabled in your LG TV settings!)
 */
object WakeOnLan {
    private val macRegex = Regex("^([0-9a-fA-F]{2}[:-]?){5}[0-9a-fA-F]{2}$")

    fun buildMagicPacket(mac: String): ByteArray {
        val trimmed = mac.trim()
        require(macRegex.matches(trimmed)) {
            "Invalid MAC address '$mac' — expected something like AA:BB:CC:DD:EE:FF"
        }
        val clean = trimmed.replace(":", "").replace("-", "")
        val macBytes = ByteArray(6) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }

        return ByteArray(6 + 16 * 6).also { packet ->
            for (i in 0 until 6) packet[i] = 0xFF.toByte()
            for (rep in 0 until 16) {
                macBytes.copyInto(packet, destinationOffset = 6 + rep * 6)
            }
        }
    }

    suspend fun wake(
        mac: String,
        broadcastIp: String = "255.255.255.255",
        port: Int = 9,
        bursts: Int = 3
    ) = withContext(Dispatchers.IO) {
        val packetBytes = buildMagicPacket(mac)
        val address = InetAddress.getByName(broadcastIp)
        DatagramSocket().use { socket ->
            socket.broadcast = true
            repeat(bursts) { idx ->
                socket.send(DatagramPacket(packetBytes, packetBytes.size, address, port))
                if (idx + 1 < bursts) delay(80)
            }
        }
    }
}
