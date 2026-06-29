package com.example.resqmesh

import java.util.UUID

enum class PacketType {
    CHAT, OFFER, REQUEST, FULFILLMENT, SOS, MISSING_PERSON
}

data class MessagePacket(
    val id: String = UUID.randomUUID().toString(),
    val senderName: String,
    val content: String,
    val type: PacketType = PacketType.CHAT,
    val contactInfo: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    var hopCount: Int = 0,
    val maxHops: Int = 20,
    val relatedPacketId: String? = null, // Used for fulfillment responses
    val latitude: Double? = null,
    val longitude: Double? = null,
    val imageUrl: String? = null, // Path to local image (for future P2P transfer)
    val personName: String? = null,
    val personAge: String? = null,
    val lastSeenLocation: String? = null
)
