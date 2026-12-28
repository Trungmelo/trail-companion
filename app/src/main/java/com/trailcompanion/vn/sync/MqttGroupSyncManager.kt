package com.trailcompanion.vn.sync

import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.GroupMember
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.storage.LocalStoreDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID
import javax.crypto.SecretKey

enum class RoomConnectionStatus(val labelVn: String) {
    NOT_IN_ROOM("Chưa vào phòng chạy chung"),
    CONNECTING("Đang kết nối phòng mã hóa AES-256..."),
    CONNECTED("Đã kết nối phòng (AES-256 Online)"),
    OFFLINE_QUEUING("Mất mạng — Đang lưu hàng đợi Offline")
}

data class GroupRoomState(
    val roomCode: String = "",
    val roomPin: String = "",
    val myMemberId: String = UUID.randomUUID().toString().take(8),
    val myDisplayName: String = "Xe của tôi",
    val brokerUri: String = DEFAULT_TLS_BROKER,
    val status: RoomConnectionStatus = RoomConnectionStatus.NOT_IN_ROOM,
    val members: List<GroupMember> = emptyList(),
    val teamObstacles: List<ObstacleAlert> = emptyList(),
    val pendingOfflinePackets: Int = 0,
    val isDemoBuddiesEnabled: Boolean = false,
    val lastErrorMessage: String? = null
) {
    companion object {
        const val DEFAULT_TLS_BROKER = "ssl://broker.hivemq.com:8883"
    }
}

@Serializable
private data class EncryptedRoomEnvelope(
    val kind: String, // "MEMBER" hoặc "OBSTACLE"
    val member: GroupMember? = null,
    val obstacle: ObstacleAlert? = null
)

/**
 * Quản lý phòng chia sẻ vị trí nhóm theo Mã phòng qua MQTT + AES-256-GCM:
 * - Bật cờ `Retained` cho vị trí cuối cùng của từng xe để người vào sau hoặc xe vừa qua vùng mất sóng vẫn thấy vị trí cuối.
 * - Tự động lưu hàng đợi SQLite khi mất sóng và đẩy bù ngay khi có mạng trở lại.
 * - Có chế độ giả lập 2 đồng đội chạy cùng trên cung đường để test ngay trên 1 máy.
 */
class MqttGroupSyncManager(
    private val localDb: LocalStoreDatabase,
    private val scope: CoroutineScope
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _roomState = MutableStateFlow(GroupRoomState())
    val roomState: StateFlow<GroupRoomState> = _roomState.asStateFlow()

    private var mqttClient: MqttAsyncClient? = null
    private var activeKey: SecretKey? = null
    private var activeTopicHash: String = ""
    private val remoteMembersMap = mutableMapOf<String, GroupMember>()
    private val simulatedMembersMap = mutableMapOf<String, GroupMember>()
    private var demoJob: Job? = null

    fun updateMyDisplayName(name: String) {
        _roomState.update { it.copy(myDisplayName = name.ifBlank { "Xe của tôi" }) }
    }

    fun createOrJoinRoom(
        roomCode: String,
        roomPin: String = "",
        displayName: String = _roomState.value.myDisplayName,
        brokerUri: String = _roomState.value.brokerUri
    ) {
        val normalizedCode = AesGcmCrypto.normalizeRoomCode(roomCode)
        if (normalizedCode.length < 4) {
            _roomState.update { it.copy(lastErrorMessage = "Mã phòng cần ít nhất 4 ký tự chữ/số.") }
            return
        }

        leaveRoom(keepDemo = _roomState.value.isDemoBuddiesEnabled)

        scope.launch(Dispatchers.IO) {
            val derivedKey = AesGcmCrypto.deriveRoomSecretKey(normalizedCode, roomPin)
            val topicHash = AesGcmCrypto.deriveAnonymousTopicHash(normalizedCode)
            activeKey = derivedKey
            activeTopicHash = topicHash

            _roomState.update {
                it.copy(
                    roomCode = normalizedCode,
                    roomPin = roomPin.trim(),
                    myDisplayName = displayName.ifBlank { "Xe của tôi" },
                    brokerUri = brokerUri,
                    status = RoomConnectionStatus.CONNECTING,
                    lastErrorMessage = null
                )
            }

            connectMqttInternal(brokerUri, topicHash)
        }
    }

    fun leaveRoom(keepDemo: Boolean = false) {
        runCatching {
            mqttClient?.disconnect()
            mqttClient?.close()
        }
        mqttClient = null
        activeKey = null
        activeTopicHash = ""
        remoteMembersMap.clear()
        if (!keepDemo) {
            stopDemoBuddies()
        }
        refreshCombinedMembers()
        _roomState.update {
            it.copy(
                roomCode = "",
                roomPin = "",
                status = RoomConnectionStatus.NOT_IN_ROOM,
                teamObstacles = emptyList(),
                lastErrorMessage = null
            )
        }
    }

    /**
     * Gửi vị trí hiện tại của mình lên phòng (đã mã hóa AES-256-GCM, Retained = true).
     * Nếu đang mất sóng sẽ lưu tạm vào SQLite Outbox.
     */
    fun publishMyLocation(
        point: GeoPoint3D,
        speedKmh: Float,
        batteryPercent: Int,
        isSosActive: Boolean = false
    ) {
        val state = _roomState.value
        val key = activeKey ?: return
        if (state.roomCode.isBlank() || activeTopicHash.isBlank()) return

        val me = GroupMember(
            memberId = state.myMemberId,
            displayName = state.myDisplayName,
            point = point,
            speedKmh = speedKmh,
            batteryPercent = batteryPercent,
            isSosActive = isSosActive,
            lastUpdatedMs = System.currentTimeMillis()
        )
        val envelope = EncryptedRoomEnvelope(kind = "MEMBER", member = me)
        val encrypted = AesGcmCrypto.encrypt(json.encodeToString(envelope), key)
        val topic = "trailcompanion/v1/$activeTopicHash/members/${state.myMemberId}"

        publishOrEnqueue(topic = topic, encryptedPayload = encrypted, retained = true)
    }

    /**
     * Phát cảnh báo chướng ngại vật hoặc SOS khẩn cấp tới toàn bộ thành viên trong phòng.
     */
    fun broadcastObstacleToRoom(obstacle: ObstacleAlert) {
        _roomState.update { current ->
            val updated = (listOf(obstacle) + current.teamObstacles).distinctBy { it.id }.take(50)
            current.copy(teamObstacles = updated)
        }

        val key = activeKey ?: return
        if (_roomState.value.roomCode.isBlank() || activeTopicHash.isBlank()) return

        val envelope = EncryptedRoomEnvelope(kind = "OBSTACLE", obstacle = obstacle)
        val encrypted = AesGcmCrypto.encrypt(json.encodeToString(envelope), key)
        val topic = "trailcompanion/v1/$activeTopicHash/events"

        publishOrEnqueue(topic = topic, encryptedPayload = encrypted, retained = false)
    }

    /**
     * Bật/tắt 2 đồng đội giả lập chạy dọc theo lộ trình hiện tại để test giao diện nhóm trên 1 máy.
     */
    fun setDemoBuddiesEnabled(enabled: Boolean, activeTrack: TrailTrack?) {
        if (!enabled) {
            stopDemoBuddies()
            refreshCombinedMembers()
            return
        }
        _roomState.update { it.copy(isDemoBuddiesEnabled = true) }
        demoJob?.cancel()
        demoJob = scope.launch(Dispatchers.Default) {
            var step = 0
            while (isActive) {
                val trackPts = activeTrack?.points.orEmpty()
                val baseLead = if (trackPts.isNotEmpty()) {
                    trackPts[(step + 2) % trackPts.size]
                } else {
                    GeoPoint3D(11.9035, 108.4398, 1245.0)
                }
                val baseSweep = if (trackPts.isNotEmpty()) {
                    trackPts[step % trackPts.size]
                } else {
                    GeoPoint3D(11.8885, 108.4342, 590.0)
                }

                simulatedMembersMap["sim-lead"] = GroupMember(
                    memberId = "sim-lead",
                    displayName = "Minh (Dẫn đoàn)",
                    point = baseLead,
                    speedKmh = 38f + (step % 7),
                    batteryPercent = 84,
                    lastUpdatedMs = System.currentTimeMillis(),
                    isSimulated = true
                )
                simulatedMembersMap["sim-sweep"] = GroupMember(
                    memberId = "sim-sweep",
                    displayName = "Hùng (Chốt đoàn)",
                    point = baseSweep,
                    speedKmh = 34f + (step % 5),
                    batteryPercent = 67,
                    lastUpdatedMs = System.currentTimeMillis(),
                    isSimulated = true
                )
                refreshCombinedMembers()
                step++
                delay(3_000L)
            }
        }
    }

    private fun stopDemoBuddies() {
        demoJob?.cancel()
        demoJob = null
        simulatedMembersMap.clear()
        _roomState.update { it.copy(isDemoBuddiesEnabled = false) }
    }

    private fun connectMqttInternal(brokerUri: String, topicHash: String) {
        runCatching {
            val clientId = "tc-vn-${_roomState.value.myMemberId}-${System.currentTimeMillis() % 10000}"
            val client = MqttAsyncClient(brokerUri, clientId, MemoryPersistence())
            mqttClient = client

            client.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    _roomState.update {
                        it.copy(status = RoomConnectionStatus.CONNECTED, lastErrorMessage = null)
                    }
                    subscribeRoomTopics(client, topicHash)
                    flushOfflineOutbox()
                }

                override fun connectionLost(cause: Throwable?) {
                    if (_roomState.value.roomCode.isNotBlank()) {
                        _roomState.update {
                            it.copy(status = RoomConnectionStatus.OFFLINE_QUEUING)
                        }
                    }
                }

                override fun messageArrived(topic: String?, message: MqttMessage?) {
                    val payload = message?.payload?.toString(Charsets.UTF_8) ?: return
                    handleEncryptedIncoming(payload)
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
            })

            val options = MqttConnectOptions().apply {
                isAutomaticReconnect = true
                isCleanSession = true
                connectionTimeout = 12
                keepAliveInterval = 30
            }

            client.connect(options, null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    _roomState.update {
                        it.copy(status = RoomConnectionStatus.CONNECTED, lastErrorMessage = null)
                    }
                    subscribeRoomTopics(client, topicHash)
                    flushOfflineOutbox()
                }

                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    _roomState.update {
                        it.copy(
                            status = RoomConnectionStatus.OFFLINE_QUEUING,
                            lastErrorMessage = "Chưa kết nối được máy chủ MQTT (${exception?.localizedMessage ?: "kiểm tra mạng"}). Tọa độ sẽ lưu tạm chờ có sóng."
                        )
                    }
                }
            })
        }.onFailure { err ->
            _roomState.update {
                it.copy(
                    status = RoomConnectionStatus.OFFLINE_QUEUING,
                    lastErrorMessage = "Lỗi khởi tạo kết nối phòng: ${err.localizedMessage}"
                )
            }
        }
    }

    private fun subscribeRoomTopics(client: MqttAsyncClient, topicHash: String) {
        runCatching {
            if (client.isConnected) {
                client.subscribe(
                    arrayOf(
                        "trailcompanion/v1/$topicHash/members/+",
                        "trailcompanion/v1/$topicHash/events"
                    ),
                    intArrayOf(1, 1)
                )
            }
        }
    }

    private fun handleEncryptedIncoming(encryptedBase64: String) {
        val key = activeKey ?: return
        val decryptedJson = AesGcmCrypto.decrypt(encryptedBase64, key).getOrNull() ?: return
        val envelope = runCatching {
            json.decodeFromString<EncryptedRoomEnvelope>(decryptedJson)
        }.getOrNull() ?: return

        when (envelope.kind) {
            "MEMBER" -> {
                val member = envelope.member ?: return
                if (member.memberId == _roomState.value.myMemberId) return
                synchronized(remoteMembersMap) {
                    remoteMembersMap[member.memberId] = member
                }
                refreshCombinedMembers()
            }
            "OBSTACLE" -> {
                val obs = envelope.obstacle ?: return
                _roomState.update { current ->
                    val merged = (listOf(obs) + current.teamObstacles).distinctBy { it.id }.take(50)
                    current.copy(teamObstacles = merged)
                }
            }
        }
    }

    private fun publishOrEnqueue(topic: String, encryptedPayload: String, retained: Boolean) {
        val client = mqttClient
        if (client != null && client.isConnected) {
            val msg = MqttMessage(encryptedPayload.toByteArray(Charsets.UTF_8)).apply {
                qos = 1
                isRetained = retained
            }
            runCatching {
                client.publish(topic, msg)
            }.onFailure {
                enqueueOffline(topic, encryptedPayload, retained)
            }
        } else {
            enqueueOffline(topic, encryptedPayload, retained)
        }
    }

    private fun enqueueOffline(topic: String, encryptedPayload: String, retained: Boolean) {
        scope.launch(Dispatchers.IO) {
            localDb.enqueueOfflinePacket(topic, encryptedPayload, retained)
            val count = localDb.countOfflinePackets()
            _roomState.update {
                it.copy(
                    status = if (it.roomCode.isNotBlank()) RoomConnectionStatus.OFFLINE_QUEUING else it.status,
                    pendingOfflinePackets = count
                )
            }
        }
    }

    fun flushOfflineOutbox() {
        val client = mqttClient ?: return
        if (!client.isConnected) return

        scope.launch(Dispatchers.IO) {
            val queued = localDb.peekOfflinePackets(limit = 60)
            for (pkt in queued) {
                if (!client.isConnected) break
                val sent = runCatching {
                    val msg = MqttMessage(pkt.encryptedPayload.toByteArray(Charsets.UTF_8)).apply {
                        qos = 1
                        isRetained = pkt.retained
                    }
                    client.publish(pkt.topic, msg).waitForCompletion(4_000L)
                }.isSuccess
                if (sent) {
                    localDb.deleteOfflinePacket(pkt.id)
                } else {
                    break
                }
            }
            val remaining = localDb.countOfflinePackets()
            _roomState.update { it.copy(pendingOfflinePackets = remaining) }
        }
    }

    private fun refreshCombinedMembers() {
        val combined = synchronized(remoteMembersMap) {
            (remoteMembersMap.values + simulatedMembersMap.values)
                .sortedByDescending { it.isSosActive }
        }
        _roomState.update { it.copy(members = combined) }
    }
}
