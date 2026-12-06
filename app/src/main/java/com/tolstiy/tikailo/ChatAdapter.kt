package com.tolstiy.tikailo

import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.tolstiy.tikailo.databinding.ItemMessageBinding

class ChatAdapter(
    private val items: MutableList<ChatMessage>
) : RecyclerView.Adapter<ChatAdapter.VH>() {

    class VH(val b: ItemMessageBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val ctx = holder.b.root.context
        holder.b.messageRole.text = if (item.fromUser) ctx.getString(R.string.you) else ctx.getString(R.string.assistant)
        holder.b.messageText.text = item.text

        val root = holder.b.messageRoot as LinearLayout
        val params = holder.b.messageText.layoutParams as LinearLayout.LayoutParams
        if (item.fromUser) {
            root.gravity = Gravity.END
            params.gravity = Gravity.END
            holder.b.messageText.setBackgroundResource(R.drawable.msg_user_bg)
        } else {
            root.gravity = Gravity.START
            params.gravity = Gravity.START
            holder.b.messageText.setBackgroundResource(R.drawable.msg_assistant_bg)
        }
        holder.b.messageText.layoutParams = params
        holder.b.messageText.alpha = if (item.pending) 0.6f else 1f
    }

    fun add(message: ChatMessage) {
        items.add(message)
        notifyItemInserted(items.lastIndex)
    }

    fun updateLast(message: ChatMessage) {
        if (items.isEmpty()) {
            add(message)
            return
        }
        items[items.lastIndex] = message
        notifyItemChanged(items.lastIndex)
    }

    fun removeLastIfPending() {
        if (items.isNotEmpty() && items.last().pending) {
            val idx = items.lastIndex
            items.removeAt(idx)
            notifyItemRemoved(idx)
        }
    }
}
