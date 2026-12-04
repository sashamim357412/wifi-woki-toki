
package com.example.hotspotwalkietalkie

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

class WalkieTalkieService : Service() {

    companion object {
        const val ACTION_START = "walkie.START"
        const val ACTION_STOP = "walkie.STOP"
        const val ACTION_SET_GROUP = "walkie.SET_GROUP"
        const val ACTION_PTT_DOWN = "walkie.PTT_DOWN"
        const val ACTION_PTT_UP = "walkie.PTT_UP"

        const val EVENT_STATUS = "walkie.EVENT_STATUS"
        const val EVENT_MESSAGE = "walkie.EVENT_MESSAGE"
        const val EVENT_SPEAKER = "walkie.EVENT_SPEAKER"
        const val EVENT_PEERS = "walkie.EVENT_PEERS"
        const val EVENT_GROUPS = "walkie.EVENT_GROUPS"

        const val EXTRA_GROUP = "group"
        const val EXTRA_PASSWORD = "password"
        const val EXTRA_CALLSIGN = "callsign"
        const val EXTRA_TEXT = "text"
        const val EXTRA_SENDER = "sender"
        const val EXTRA_COUNT = "count"
        const val EXTRA_RECEIVING = "receiving"
        const val EXTRA_JSON = "json"

        private const val CHANNEL_ID = "walkie_audio_channel"
        private const val NOTIFICATION_ID = 2001
    }

    private var engine: WalkieTalkieEngine? = null

    private var savedGroup = "Public"
    private var savedPassword = ""
    private var savedCallsign = Build.MODEL

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_STOP -> {
                stopEngine()
                stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {

                savedGroup = intent.getStringExtra(EXTRA_GROUP) ?: "Public"
                savedPassword = intent.getStringExtra(EXTRA_PASSWORD) ?: ""
                savedCallsign = intent.getStringExtra(EXTRA_CALLSIGN) ?: Build.MODEL

                startForeground(
                    NOTIFICATION_ID,
                    createNotification()
                )

                startEngine(
                    savedGroup,
                    savedPassword,
                    savedCallsign
                )
            }

            ACTION_SET_GROUP -> {

                savedGroup = intent.getStringExtra(EXTRA_GROUP) ?: "Public"
                savedPassword = intent.getStringExtra(EXTRA_PASSWORD) ?: ""

                ensureEngineStarted()
                engine?.setGroup(savedGroup, savedPassword)
            }

            ACTION_PTT_DOWN -> {

                ensureEngineStarted()

                try {
                    engine?.startTransmitting()
                    sendStatus("Voice transmission started")
                } catch (e: Exception) {
                    sendStatus("Microphone error: ${e.message}")
                }
            }

            ACTION_PTT_UP -> {
                try {
                    engine?.stopTransmitting()
                    sendStatus("Voice transmission stopped")
                } catch (e: Exception) {
                    sendStatus("Voice stop error: ${e.message}")
                }
            }

            "walkie.SEND_TEXT" -> {

                ensureEngineStarted()

                val message = intent.getStringExtra(EXTRA_TEXT).orEmpty()

                if (message.isNotBlank()) {
                    engine?.sendTextToPeers(message)
                }
            }

            "walkie.SEND_IMAGE" -> {

                ensureEngineStarted()

                val bytes = intent.getByteArrayExtra("image_bytes")
                val path = intent.getStringExtra("preview_path")

                if (bytes != null && path != null) {
                    engine?.sendImageToPeers(bytes, path)
                }
            }

            "walkie.SCAN_GROUPS" -> {
                ensureEngineStarted()
                sendScannedGroups()
            }
        }

        return START_STICKY
    }

    private fun ensureEngineStarted() {

        if (engine == null) {

            startForeground(
                NOTIFICATION_ID,
                createNotification()
            )

            startEngine(
                savedGroup,
                savedPassword,
                savedCallsign
            )
        }
    }

    private fun startEngine(
        group: String,
        password: String,
        callsign: String
    ) {

        if (engine == null) {

            engine = WalkieTalkieEngine(
                applicationContext,

                onSpeakerState = { receiving, speaker ->
                    sendEvent(
                        EVENT_SPEAKER,
                        JSONObject().apply {
                            put(EXTRA_RECEIVING, receiving)
                            put(EXTRA_SENDER, speaker ?: "")
                        }
                    )
                },

                onPeersUpdate = { count ->
                    sendEvent(
                        EVENT_PEERS,
                        JSONObject().apply {
                            put(EXTRA_COUNT, count)
                        }
                    )
                },

                onNewMessage = { message ->
                    sendEvent(
                        EVENT_MESSAGE,
                        JSONObject().apply {
                            put("sender", message.sender)
                            put("text", message.text ?: "")
                            put("imagePath", message.imagePath ?: "")
                            put("timestamp", message.timestamp)
                        }
                    )
                },

                onGroupsUpdate = {
                    // Group discovery update
                },

                onStatus = { status ->
                    sendStatus(status)
                }
            )

            engine?.callsign = callsign
            engine?.start()
        }

        engine?.setGroup(group, password)
    }

    private fun sendScannedGroups() {

        val groups = engine?.getScannedGroups().orEmpty()

        val array = JSONArray()

        groups.forEach { group ->
            array.put(
                JSONObject().apply {
                    put("name", group.name)
                    put("locked", group.isLocked)
                }
            )
        }

        val broadcastIntent = Intent(EVENT_GROUPS).apply {
            setPackage(packageName)
            putExtra(EXTRA_JSON, array.toString())
        }

        sendBroadcast(broadcastIntent)
    }

    private fun sendStatus(status: String) {

        sendEvent(
            EVENT_STATUS,
            JSONObject().apply {
                put(EXTRA_TEXT, status)
            }
        )
    }

    private fun sendEvent(
        action: String,
        data: JSONObject
    ) {

        val intent = Intent(action).apply {
            setPackage(packageName)
            putExtra(EXTRA_JSON, data.toString())
        }

        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= 26) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "Walkie Talkie Audio",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps local voice communication active"
                setShowBadge(false)
            }

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {

        val openApp = Intent(this, MainActivity::class.java)

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openApp,
            if (Build.VERSION.SDK_INT >= 23) {
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFi Walkie Talkie")
            .setContentText("Local voice service is running")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun stopEngine() {
        engine?.stop()
        engine = null
    }

    override fun onDestroy() {
        stopEngine()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
