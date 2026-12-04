package com.example.hotspotwalkietalkie

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChatMessage(
    val sender: String,
    val text: String? = null,
    val imagePath: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

data class GroupInfo(
    val name: String,
    val isLocked: Boolean,
    val peerIps: MutableSet<String> = mutableSetOf(),
    var lastSeen: Long = System.currentTimeMillis()
)

class ChatAdapter(
    private val items: MutableList<ChatMessage>,
    private val onImageClick: (String) -> Unit
) : RecyclerView.Adapter<ChatAdapter.MessageHolder>() {
    class MessageHolder(view: View) : RecyclerView.ViewHolder(view) {
        val header: TextView = view.findViewById(R.id.tvSenderHeader)
        val body: TextView = view.findViewById(R.id.tvMessageBody)
        val image: ImageView = view.findViewById(R.id.ivMessageImage)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageHolder =
        MessageHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_chat_message, parent, false))

    override fun onBindViewHolder(holder: MessageHolder, position: Int) {
        val msg = items[position]
        holder.header.text = "@${msg.sender} • " +
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp))
        holder.body.visibility = if (msg.text.isNullOrBlank()) View.GONE else View.VISIBLE
        holder.body.text = msg.text.orEmpty()
        if (!msg.imagePath.isNullOrBlank()) {
            val bitmap = BitmapFactory.decodeFile(msg.imagePath)
            holder.image.setImageBitmap(bitmap)
            holder.image.visibility = if (bitmap == null) View.GONE else View.VISIBLE
            holder.image.setOnClickListener { onImageClick(msg.imagePath) }
        } else {
            holder.image.setImageDrawable(null)
            holder.image.visibility = View.GONE
            holder.image.setOnClickListener(null)
        }
    }

    override fun getItemCount(): Int = items.size

    fun addMessage(message: ChatMessage) {
        items.add(message)
        if (items.size > 50) items.removeAt(0)
        notifyDataSetChanged()
    }

    fun replaceAll(messages: List<ChatMessage>) {
        val snapshot = messages.takeLast(50).toList()
        items.clear()
        items.addAll(snapshot)
        notifyDataSetChanged()
    }
}
