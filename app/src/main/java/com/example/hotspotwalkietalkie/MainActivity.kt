package com.example.hotspotwalkietalkie

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {
    private lateinit var engine: WalkieTalkieEngine
    private lateinit var adapter: ChatAdapter
    private val messages = mutableListOf<ChatMessage>()
    private lateinit var tvNetworkInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var prefs: android.content.SharedPreferences
    private var currentGroup = "Public"
    private var currentPassword = ""
    private val imageRequest = 410
    private val audioPermissionRequest = 411

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("walkie_preferences", MODE_PRIVATE)
        currentGroup = prefs.getString("current_group", "Public") ?: "Public"
        currentPassword = prefs.getString("group_password_$currentGroup", "") ?: ""

        tvNetworkInfo = findViewById(R.id.tvNetworkInfo)
        tvStatus = findViewById(R.id.tvStatus)
        val list = findViewById<RecyclerView>(R.id.rvMessages)
        adapter = ChatAdapter(messages) { path -> showImage(path) }
        list.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        list.adapter = adapter
        loadHistory()

        engine = WalkieTalkieEngine(
            applicationContext,
            onSpeakerState = { receiving, speaker -> runOnUiThread {
                if (receiving) tvStatus.text = "Receiving voice from $speaker"
            } },
            onPeersUpdate = { count -> runOnUiThread { updateHeader(count) } },
            onNewMessage = { message -> runOnUiThread {
                adapter.addMessage(message)
                list.scrollToPosition(adapter.itemCount - 1)
                saveHistory()
            } },
            onGroupsUpdate = { runOnUiThread { /* scan list refreshes on demand */ } },
            onStatus = { status -> runOnUiThread { tvStatus.text = status } }
        )
        engine.callsign = prefs.getString("callsign", Build.MODEL) ?: Build.MODEL
        engine.start()
        engine.setGroup(currentGroup, currentPassword)
        updateHeader(0)

        findViewById<TextView>(R.id.tvNetworkInfo).setOnClickListener { showCurrentGroupMenu() }
        findViewById<Button>(R.id.btnScanGroups).setOnClickListener { scanGroups() }
        findViewById<Button>(R.id.btnCreateGroup).setOnClickListener { showGroupDialog(null, true) }
        findViewById<Button>(R.id.btnSetCallsign).setOnClickListener { showCallsignDialog() }
        findViewById<Button>(R.id.btnSendText).setOnClickListener { sendText() }
        findViewById<View>(R.id.btnSendImage).setOnClickListener { chooseImage() }

        findViewById<Button>(R.id.btnPtt).setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (hasAudioPermission()) {
                        engine.startTransmitting()
                        view.setBackgroundResource(R.drawable.ptt_button_active)
                        tvStatus.text = "Transmitting…"
                    } else {
                        ActivityCompat.requestPermissions(this,
                            arrayOf(Manifest.permission.RECORD_AUDIO), audioPermissionRequest)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    engine.stopTransmitting()
                    view.setBackgroundResource(R.drawable.ptt_button_idle)
                    tvStatus.text = "Ready • Wi-Fi/LAN"
                    true
                }
                else -> true
            }
        }
    }

    private fun hasAudioPermission(): Boolean =
        Build.VERSION.SDK_INT < 23 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun sendText() {
        val edit = findViewById<EditText>(R.id.etMessage)
        val text = edit.text.toString().trim()
        if (text.isEmpty()) return
        engine.sendTextToPeers(text)
        edit.text.clear()
    }

    private fun updateHeader(nodes: Int) {
        tvNetworkInfo.text = "#$currentGroup (${if (currentPassword.isBlank()) "Open" else "🔒 Locked"}) | Nodes: $nodes"
    }

    private fun showCurrentGroupMenu() {
        val options = arrayOf("Create a group", "Scan nearby groups", "Load saved messages", "Delete current private group")
        AlertDialog.Builder(this).setTitle("Group: #$currentGroup")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showGroupDialog(null, true)
                    1 -> scanGroups()
                    2 -> loadHistory(showToast = true)
                    3 -> deleteCurrentGroup()
                }
            }.show()
    }

    private fun showGroupDialog(fixedName: String?, create: Boolean) {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
        }
        val name = EditText(this).apply {
            hint = "Group name"
            setText(fixedName ?: "")
            isEnabled = fixedName == null
        }
        val password = EditText(this).apply {
            hint = "Password (leave empty for Open)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(name); box.addView(password)
        AlertDialog.Builder(this).setTitle(if (create) "Create group" else "Join group")
            .setView(box).setPositiveButton(if (create) "Create" else "Join") { _, _ ->
                val group = (fixedName ?: name.text.toString()).trim()
                val pass = password.text.toString()
                if (group.isBlank()) {
                    Toast.makeText(this, "Enter a group name", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (!create && fixedName != null) {
                    val selected = engine.getScannedGroups().firstOrNull { it.name == fixedName }
                    if (selected?.isLocked == true && pass.isBlank()) {
                        Toast.makeText(this, "This group requires a password", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    if (selected?.isLocked == false && pass.isNotBlank()) {
                        Toast.makeText(this, "This is an Open group; leave password empty", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                }
                switchGroup(group, pass, create)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun switchGroup(group: String, pass: String, create: Boolean) {
        currentGroup = group
        currentPassword = pass
        prefs.edit().putString("current_group", group)
            .putString("group_password_$group", pass).apply()
        if (create) prefs.edit().putString("owner_$group", deviceId()).apply()
        engine.setGroup(group, pass)
        messages.clear()
        loadHistory()
        adapter.notifyDataSetChanged()
        updateHeader(0)
        Toast.makeText(this, if (create) "Created #$group on this LAN" else "Switched to #$group", Toast.LENGTH_SHORT).show()
    }

    private fun scanGroups() {
        val found = engine.getScannedGroups()
        if (found.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Nearby groups")
                .setMessage("No group announcements received yet. Ensure both phones are on the same Wi-Fi network or hotspot, then scan again.")
                .setPositiveButton("Scan again") { _, _ ->
                    engine.setGroup(currentGroup, currentPassword)
                    tvStatus.text = "Scanning local network…"
                }.setNegativeButton("Close", null).show()
            return
        }
        val labels = found.map { "#${it.name} ${if (it.isLocked) "🔒" else "🔓"} • ${it.peerIps.size} device(s)" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Nearby groups").setItems(labels) { _, which ->
            showGroupDialog(found[which].name, false)
        }.show()
    }

    private fun showCallsignDialog() {
        val edit = EditText(this).apply { setText(engine.callsign); hint = "Display name" }
        AlertDialog.Builder(this).setTitle("Your display name").setView(edit)
            .setPositiveButton("Save") { _, _ ->
                val value = edit.text.toString().trim().take(24)
                if (value.isNotBlank()) {
                    engine.callsign = value
                    prefs.edit().putString("callsign", value).apply()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun deleteCurrentGroup() {
        val owner = prefs.getString("owner_$currentGroup", null)
        if (currentGroup == "Public" || owner != deviceId()) {
            Toast.makeText(this, "Only the device that created this private group can delete it", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Delete #$currentGroup?")
            .setMessage("This removes this group's saved data from this device. It does not remotely delete copies on other phones.")
            .setPositiveButton("Delete") { _, _ ->
                prefs.edit().remove("owner_$currentGroup").remove("history_$currentGroup")
                    .remove("group_password_$currentGroup").apply()
                switchGroup("Public", "", false)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun deviceId(): String {
        val existing = prefs.getString("device_id", null)
        if (existing != null) return existing
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("device_id", id).apply()
        return id
    }

    private fun chooseImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, imageRequest)
    }

    @Deprecated("Legacy callback retained for API 23 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != imageRequest || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val input = contentResolver.openInputStream(uri) ?: return
            val bitmap = BitmapFactory.decodeStream(input)
            input.close()
            if (bitmap == null) throw IllegalArgumentException("Unsupported image")
            val maxSide = 1280
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
            val resized = if (scale < 1f) BitmapFactory.createScaledBitmap(bitmap,
                (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
            val file = File(cacheDir, "sent_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { resized.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, it) }
            val bytes = file.readBytes()
            if (bytes.size > 2_000_000) {
                Toast.makeText(this, "Image is too large after compression", Toast.LENGTH_LONG).show()
                return
            }
            engine.sendImageToPeers(bytes, file.absolutePath)
        } catch (e: Exception) {
            Log.e("HotspotWalkie", "Image selection failed", e)
            Toast.makeText(this, "Could not load image: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showImage(path: String) {
        val image = android.widget.ImageView(this).apply {
            setImageBitmap(BitmapFactory.decodeFile(path))
            adjustViewBounds = true
        }
        AlertDialog.Builder(this).setView(image).setPositiveButton("Close", null).show()
    }

    private fun saveHistory() {
        val array = JSONArray()
        messages.takeLast(50).forEach { msg ->
            array.put(JSONObject().apply {
                put("sender", msg.sender); put("text", msg.text ?: "")
                put("image", msg.imagePath ?: ""); put("time", msg.timestamp)
            })
        }
        prefs.edit().putString("history_$currentGroup", array.toString()).apply()
    }

    private fun loadHistory(showToast: Boolean = false) {
        val raw = prefs.getString("history_$currentGroup", null)
        val restored = mutableListOf<ChatMessage>()
        if (raw != null) try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                restored.add(ChatMessage(item.optString("sender"), item.optString("text").ifBlank { null },
                    item.optString("image").ifBlank { null }, item.optLong("time")))
            }
        } catch (e: Exception) { Log.w("HotspotWalkie", "History parse failed", e) }
        messages.clear()
        messages.addAll(restored.takeLast(50))
        if (::adapter.isInitialized) adapter.replaceAll(messages)
        if (showToast) Toast.makeText(this, "${messages.size} locally saved messages loaded", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        if (::engine.isInitialized) engine.stop()
        super.onDestroy()
    }
}
