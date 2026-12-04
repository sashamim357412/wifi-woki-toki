
package com.example.hotspotwalkietalkie

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_AUDIO = 100
        private const val REQUEST_IMAGE = 101

        private const val PREFS = "walkie_preferences"
        private const val HISTORY_KEY = "message_history"

        private const val SERVICE_SEND_TEXT = "walkie.SEND_TEXT"
        private const val SERVICE_SEND_IMAGE = "walkie.SEND_IMAGE"

        private const val SERVICE_EVENT_GROUPS = "walkie.EVENT_GROUPS"

        private const val EXTRA_IMAGE_BYTES = "image_bytes"
        private const val EXTRA_PREVIEW_PATH = "preview_path"
    }

    private lateinit var tvNetworkInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var rvMessages: RecyclerView

    private lateinit var btnScanGroups: Button
    private lateinit var btnCreateGroup: Button
    private lateinit var btnSetCallsign: Button
    private lateinit var btnSendText: Button
    private lateinit var btnSendImage: ImageButton
    private lateinit var btnPtt: Button
    private lateinit var etMessage: EditText

    private lateinit var preferences: SharedPreferences
    private lateinit var adapter: ChatAdapter

    private val messages = mutableListOf<ChatMessage>()

    private var currentGroup = "Public"
    private var currentPassword = ""

    private var callsign = Build.MODEL.replace("|", "_")

    private var isPttPressed = false
    private var receiverRegistered = false

    private val ownedGroups = mutableSetOf<String>()

    private val groupPasswords = mutableMapOf<String, String>()

    private val discoveredGroups = mutableListOf<GroupInfo>()

    private val serviceReceiver = object : BroadcastReceiver() {

        override fun onReceive(context: Context?, intent: Intent?) {

            if (intent == null) return

            when (intent.action) {

                WalkieTalkieService.EVENT_STATUS -> {

                    val status = intent.getStringExtra(
                        WalkieTalkieService.EXTRA_TEXT
                    ) ?: "Ready"

                    runOnUiThread {
                        tvStatus.text = status
                    }
                }

                WalkieTalkieService.EVENT_MESSAGE -> {

                    val jsonText = intent.getStringExtra(
                        WalkieTalkieService.EXTRA_JSON
                    ) ?: return

                    try {

                        val json = JSONObject(jsonText)

                        val message = ChatMessage(
                            sender = json.optString("sender", "Unknown"),
                            text = json.optString("text").ifBlank {
                                null
                            },
                            imagePath = json.optString("imagePath").ifBlank {
                                null
                            },
                            timestamp = json.optLong(
                                "timestamp",
                                System.currentTimeMillis()
                            )
                        )

                        runOnUiThread {
                            addMessage(message)
                        }

                    } catch (_: Exception) {
                    }
                }

                WalkieTalkieService.EVENT_PEERS -> {

                    val count = intent.getIntExtra(
                        WalkieTalkieService.EXTRA_COUNT,
                        0
                    )

                    runOnUiThread {
                        tvNetworkInfo.text =
                            "Group: $currentGroup  |  Connected: $count"
                    }
                }

                WalkieTalkieService.EVENT_SPEAKER -> {

                    val receiving = intent.getBooleanExtra(
                        WalkieTalkieService.EXTRA_RECEIVING,
                        false
                    )

                    val sender = intent.getStringExtra(
                        WalkieTalkieService.EXTRA_SENDER
                    )

                    runOnUiThread {

                        if (receiving) {
                            tvStatus.text = "Receiving voice from $sender"
                        } else {
                            tvStatus.text = "Ready"
                        }
                    }
                }

                SERVICE_EVENT_GROUPS -> {

                    val jsonText = intent.getStringExtra(
                        WalkieTalkieService.EXTRA_JSON
                    ) ?: return

                    try {

                        val array = JSONArray(jsonText)

                        discoveredGroups.clear()

                        for (i in 0 until array.length()) {

                            val item = array.getJSONObject(i)

                            discoveredGroups.add(
                                GroupInfo(
                                    name = item.optString("name"),
                                    isLocked = item.optBoolean("locked")
                                )
                            )
                        }

                        runOnUiThread {
                            showScannedGroups()
                        }

                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)

        preferences = getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        )

        initializeViews()
        loadSettings()
        setupRecyclerView()
        setupButtons()
        registerServiceReceiver()
        loadHistory()
        startWalkieService()

        checkAudioPermission()
    }

    private fun initializeViews() {

        tvNetworkInfo = findViewById(R.id.tvNetworkInfo)
        tvStatus = findViewById(R.id.tvStatus)
        rvMessages = findViewById(R.id.rvMessages)

        btnScanGroups = findViewById(R.id.btnScanGroups)
        btnCreateGroup = findViewById(R.id.btnCreateGroup)
        btnSetCallsign = findViewById(R.id.btnSetCallsign)

        btnSendText = findViewById(R.id.btnSendText)
        btnSendImage = findViewById(R.id.btnSendImage)
        btnPtt = findViewById(R.id.btnPtt)

        etMessage = findViewById(R.id.etMessage)
    }

    private fun loadSettings() {

        currentGroup = preferences.getString(
            "current_group",
            "Public"
        ) ?: "Public"

        currentPassword = preferences.getString(
            "current_password",
            ""
        ) ?: ""

        callsign = preferences.getString(
            "callsign",
            Build.MODEL.replace("|", "_")
        ) ?: Build.MODEL

        ownedGroups.addAll(
            preferences.getStringSet(
                "owned_groups",
                emptySet()
            ) ?: emptySet()
        )

        val savedPasswords = preferences.getString(
            "group_passwords",
            "{}"
        ) ?: "{}"

        try {

            val json = JSONObject(savedPasswords)

            val keys = json.keys()

            while (keys.hasNext()) {

                val key = keys.next()

                groupPasswords[key] = json.optString(key)
            }

        } catch (_: Exception) {
        }
    }

    private fun saveSettings() {

        val passwordJson = JSONObject()

        for ((name, password) in groupPasswords) {
            passwordJson.put(name, password)
        }

        preferences.edit()
            .putString("current_group", currentGroup)
            .putString("current_password", currentPassword)
            .putString("callsign", callsign)
            .putStringSet("owned_groups", ownedGroups.toSet())
            .putString("group_passwords", passwordJson.toString())
            .apply()
    }

    private fun setupRecyclerView() {

        adapter = ChatAdapter(messages) { path ->
            showImage(path)
        }

        rvMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }

        rvMessages.adapter = adapter
    }

    private fun setupButtons() {

        btnScanGroups.setOnClickListener {
            scanGroups()
        }

        btnCreateGroup.setOnClickListener {
            showCreateGroupDialog()
        }

        btnSetCallsign.setOnClickListener {
            showCallsignDialog()
        }

        btnSendText.setOnClickListener {
            sendText()
        }

        btnSendImage.setOnClickListener {
            chooseImage()
        }

        btnPtt.setOnTouchListener { view, event ->

            when (event.action) {

                MotionEvent.ACTION_DOWN -> {

                    if (!hasAudioPermission()) {
                        checkAudioPermission()
                        return@setOnTouchListener true
                    }

                    if (!isPttPressed) {

                        isPttPressed = true

                        val intent = Intent(
                            this,
                            WalkieTalkieService::class.java
                        ).apply {
                            action = WalkieTalkieService.ACTION_PTT_DOWN
                        }

                        startService(intent)

                        btnPtt.text = "SPEAKING..."
                    }

                    true
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {

                    releasePtt()

                    true
                }

                else -> false
            }
        }

        btnPtt.setOnClickListener {
            if (!hasAudioPermission()) {
                checkAudioPermission()
            }
        }
    }

    private fun registerServiceReceiver() {

        val filter = IntentFilter().apply {

            addAction(WalkieTalkieService.EVENT_STATUS)
            addAction(WalkieTalkieService.EVENT_MESSAGE)
            addAction(WalkieTalkieService.EVENT_SPEAKER)
            addAction(WalkieTalkieService.EVENT_PEERS)

            addAction(SERVICE_EVENT_GROUPS)
        }

        registerReceiver(serviceReceiver, filter)

        receiverRegistered = true
    }

    private fun startWalkieService() {

        val intent = Intent(
            this,
            WalkieTalkieService::class.java
        ).apply {

            action = WalkieTalkieService.ACTION_START

            putExtra(
                WalkieTalkieService.EXTRA_GROUP,
                currentGroup
            )

            putExtra(
                WalkieTalkieService.EXTRA_PASSWORD,
                currentPassword
            )

            putExtra(
                WalkieTalkieService.EXTRA_CALLSIGN,
                callsign
            )
        }

        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        tvNetworkInfo.text =
            "Group: $currentGroup  |  Connected: 0"
    }

    private fun setServiceGroup() {

        val intent = Intent(
            this,
            WalkieTalkieService::class.java
        ).apply {

            action = WalkieTalkieService.ACTION_SET_GROUP

            putExtra(
                WalkieTalkieService.EXTRA_GROUP,
                currentGroup
            )

            putExtra(
                WalkieTalkieService.EXTRA_PASSWORD,
                currentPassword
            )
        }

        startService(intent)

        tvNetworkInfo.text =
            "Group: $currentGroup  |  Connected: 0"

        saveSettings()
    }

    private fun releasePtt() {

        if (!isPttPressed) return

        isPttPressed = false

        val intent = Intent(
            this,
            WalkieTalkieService::class.java
        ).apply {
            action = WalkieTalkieService.ACTION_PTT_UP
        }

        startService(intent)

        btnPtt.text = "HOLD TO TALK"
    }

    private fun checkAudioPermission() {

        if (Build.VERSION.SDK_INT >= 23 &&
            !hasAudioPermission()
        ) {

            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                REQUEST_AUDIO
            )
        }
    }

    private fun hasAudioPermission(): Boolean {

        return Build.VERSION.SDK_INT < 23 ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == REQUEST_AUDIO) {

            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {

                Toast.makeText(
                    this,
                    "Microphone permission granted",
                    Toast.LENGTH_SHORT
                ).show()

            } else {

                Toast.makeText(
                    this,
                    "Microphone permission is required for voice",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun sendText() {

        val text = etMessage.text.toString().trim()

        if (text.isBlank()) return

        val intent = Intent(
            this,
            WalkieTalkieService::class.java
        ).apply {

            action = SERVICE_SEND_TEXT

            putExtra(
                WalkieTalkieService.EXTRA_TEXT,
                text
            )
        }

        startService(intent)

        etMessage.text.clear()
    }

    private fun chooseImage() {

        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {

            addCategory(Intent.CATEGORY_OPENABLE)

            type = "image/*"
        }

        startActivityForResult(
            intent,
            REQUEST_IMAGE
        )
    }

    @Deprecated("Deprecated by Android; kept for API 22 compatibility")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {

        super.onActivityResult(
            requestCode,
            resultCode,
            data
        )

        if (requestCode == REQUEST_IMAGE &&
            resultCode == RESULT_OK
        ) {

            val uri = data?.data ?: return

            sendSelectedImage(uri)
        }
    }

    private fun sendSelectedImage(uri: Uri) {

        Thread {

            try {

                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Cannot open image")

                val original = input.use {
                    BitmapFactory.decodeStream(it)
                } ?: throw IllegalStateException("Invalid image")

                val maxSide = 1280

                val scale = minOf(
                    1f,
                    maxSide.toFloat() /
                        maxOf(original.width, original.height)
                )

                val width = (original.width * scale).toInt()
                    .coerceAtLeast(1)

                val height = (original.height * scale).toInt()
                    .coerceAtLeast(1)

                val bitmap = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        original,
                        width,
                        height,
                        true
                    )
                } else {
                    original
                }

                val output = ByteArrayOutputStream()

                bitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    72,
                    output
                )

                if (bitmap !== original) {
                    bitmap.recycle()
                }

                if (original !== bitmap) {
                    original.recycle()
                }

                val bytes = output.toByteArray()

                if (bytes.size > 2 * 1024 * 1024) {
                    throw IllegalStateException(
                        "Image is larger than 2 MB"
                    )
                }

                val previewFile = File(
                    cacheDir,
                    "sent_${System.currentTimeMillis()}.jpg"
                )

                previewFile.writeBytes(bytes)

                val intent = Intent(
                    this,
                    WalkieTalkieService::class.java
                ).apply {

                    action = SERVICE_SEND_IMAGE

                    putExtra(
                        EXTRA_IMAGE_BYTES,
                        bytes
                    )

                    putExtra(
                        EXTRA_PREVIEW_PATH,
                        previewFile.absolutePath
                    )
                }

                runOnUiThread {
                    startService(intent)
                    Toast.makeText(
                        this,
                        "Sending image...",
                        Toast.LENGTH_SHORT
                    ).show()
                }

            } catch (e: Exception) {

                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Image error: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

        }.start()
    }

    private fun scanGroups() {

        discoveredGroups.clear()

        val intent = Intent(
            this,
            WalkieTalkieService::class.java
        ).apply {
            action = "walkie.SCAN_GROUPS"
        }

        startService(intent)

        Toast.makeText(
            this,
            "Searching for nearby groups...",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showScannedGroups() {

        val names = discoveredGroups
            .map { group ->
                if (group.isLocked) {
                    "${group.name} 🔒"
                } else {
                    group.name
                }
            }
            .toMutableList()

        names.add(0, "Public")

        if (names.isEmpty()) {
            Toast.makeText(
                this,
                "No groups found",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Nearby groups")
            .setItems(names.toTypedArray()) { _, which ->

                val selected = names[which]
                    .replace(" 🔒", "")

                if (selected == "Public") {
                    joinGroup("Public", "")
                } else {
                    askGroupPassword(selected)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun askGroupPassword(groupName: String) {

        val input = EditText(this).apply {
            hint = "Group password (if required)"
        }

        AlertDialog.Builder(this)
            .setTitle("Join $groupName")
            .setView(input)
            .setPositiveButton("Join") { _, _ ->

                val password = input.text.toString()

                joinGroup(groupName, password)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCreateGroupDialog() {

        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 12, 40, 0)
        }

        val nameInput = EditText(this).apply {
            hint = "Group name"
        }

        val passwordInput = EditText(this).apply {
            hint = "Password (optional)"
        }

        layout.addView(nameInput)
        layout.addView(passwordInput)

        AlertDialog.Builder(this)
            .setTitle("Create group")
            .setView(layout)
            .setPositiveButton("Create") { _, _ ->

                val name = nameInput.text.toString()
                    .trim()
                    .take(40)

                val password = passwordInput.text.toString()

                if (name.isBlank()) {

                    Toast.makeText(
                        this,
                        "Enter a group name",
                        Toast.LENGTH_SHORT
                    ).show()

                    return@setPositiveButton
                }

                ownedGroups.add(name)

                groupPasswords[name] = password

                joinGroup(name, password)

                saveSettings()

                Toast.makeText(
                    this,
                    "Group created on this device",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun joinGroup(
        name: String,
        password: String
    ) {

        currentGroup = name
        currentPassword = password

        setServiceGroup()

        Toast.makeText(
            this,
            "Joined #$currentGroup",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showCallsignDialog() {

        val input = EditText(this).apply {
            setText(callsign)
            hint = "Your callsign"
        }

        AlertDialog.Builder(this)
            .setTitle("Set callsign")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->

                val newName = input.text.toString()
                    .trim()
                    .replace("|", "_")
                    .take(30)

                if (newName.isNotBlank()) {

                    callsign = newName

                    saveSettings()

                    startWalkieService()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addMessage(message: ChatMessage) {

        adapter.addMessage(message)

        rvMessages.scrollToPosition(
            adapter.itemCount - 1
        )

        saveHistory()
    }

    private fun saveHistory() {

        val array = JSONArray()

        for (message in messages.takeLast(50)) {

            val item = JSONObject().apply {

                put("sender", message.sender)
                put("text", message.text ?: "")
                put("imagePath", message.imagePath ?: "")
                put("timestamp", message.timestamp)
            }

            array.put(item)
        }

        preferences.edit()
            .putString(HISTORY_KEY, array.toString())
            .apply()
    }

    private fun loadHistory() {

        val saved = preferences.getString(
            HISTORY_KEY,
            "[]"
        ) ?: "[]"

        try {

            val array = JSONArray(saved)

            val loaded = mutableListOf<ChatMessage>()

            for (i in 0 until array.length()) {

                val item = array.getJSONObject(i)

                loaded.add(
                    ChatMessage(
                        sender = item.optString("sender"),
                        text = item.optString("text").ifBlank {
                            null
                        },
                        imagePath = item.optString("imagePath").ifBlank {
                            null
                        },
                        timestamp = item.optLong(
                            "timestamp",
                            System.currentTimeMillis()
                        )
                    )
                )
            }

            messages.clear()
            messages.addAll(loaded.takeLast(50))

            adapter.replaceAll(messages)

        } catch (_: Exception) {
        }
    }

    private fun showImage(path: String) {

        val file = File(path)

        if (!file.exists()) {
            Toast.makeText(
                this,
                "Image file not found",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val imageView = android.widget.ImageView(this).apply {

            setImageBitmap(
                BitmapFactory.decodeFile(path)
            )

            adjustViewBounds = true

            setPadding(12, 12, 12, 12)
        }

        AlertDialog.Builder(this)
            .setView(imageView)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun deleteCurrentGroup() {

        if (currentGroup == "Public") {

            Toast.makeText(
                this,
                "Public group cannot be deleted",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        if (!ownedGroups.contains(currentGroup)) {

            Toast.makeText(
                this,
                "Only the group creator can delete this local group",
                Toast.LENGTH_LONG
            ).show()

            return
        }

        AlertDialog.Builder(this)
            .setTitle("Delete group?")
            .setMessage(
                "Delete this group from this device?"
            )
            .setPositiveButton("Delete") { _, _ ->

                ownedGroups.remove(currentGroup)
                groupPasswords.remove(currentGroup)

                currentGroup = "Public"
                currentPassword = ""

                setServiceGroup()
                saveSettings()

                Toast.makeText(
                    this,
                    "Local group removed",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onBackPressed() {

        if (currentGroup != "Public") {

            AlertDialog.Builder(this)
                .setTitle("Group options")
                .setItems(
                    arrayOf(
                        "Return to Public",
                        "Delete my group",
                        "Cancel"
                    )
                ) { _, which ->

                    when (which) {

                        0 -> joinGroup("Public", "")

                        1 -> deleteCurrentGroup()
                    }
                }
                .show()

        } else {

            super.onBackPressed()
        }
    }

    override fun onPause() {
        releasePtt()
        super.onPause()
    }

    override fun onDestroy() {

        releasePtt()

        if (receiverRegistered) {
            try {
                unregisterReceiver(serviceReceiver)
            } catch (_: Exception) {
            }

            receiverRegistered = false
        }

        // Do not stop the service here.
        // The foreground service keeps the audio engine running.

        super.onDestroy()
    }
}
