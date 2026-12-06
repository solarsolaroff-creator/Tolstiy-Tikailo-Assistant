package com.tolstiy.tikailo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.tolstiy.tikailo.databinding.OverlayAssistantBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var binding: OverlayAssistantBinding
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var prefs: Prefs
    private lateinit var client: OpenCodeClient
    private lateinit var adapter: ChatAdapter

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sendJob: Job? = null

    private var panelOpen = false
    private val messages = mutableListOf<ChatMessage>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        client = OpenCodeClient(prefs)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        startForegroundWithNotification()
        createOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.enabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SHOW -> {
                // ensure running
            }
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.overlay_permission_needed, Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        sendJob?.cancel()
        serviceScope.cancel()
        if (::binding.isInitialized) {
            runCatching { windowManager.removeView(binding.root) }
        }
    }

    private fun createOverlay() {
        if (!Settings.canDrawOverlays(this)) return

        val inflater = LayoutInflater.from(this)
        binding = OverlayAssistantBinding.inflate(inflater)

        applyBubbleShape()

        adapter = ChatAdapter(messages)
        binding.messagesList.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.messagesList.adapter = adapter

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 300
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        binding.bubble.setOnTouchListener(BubbleTouchListener())
        binding.btnClosePanel.setOnClickListener { closePanel() }
        binding.btnSend.setOnClickListener { sendCurrentMessage() }
        binding.inputMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrentMessage()
                true
            } else {
                false
            }
        }
        binding.panelHeader.setOnTouchListener(PanelDragTouchListener())

        windowManager.addView(binding.root, layoutParams)
        showBubble()
    }

    private fun showBubble() {
        panelOpen = false
        binding.bubble.visibility = View.VISIBLE
        binding.panel.visibility = View.GONE
        layoutParams.flags = layoutParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        layoutParams.width = WindowManager.LayoutParams.WRAP_CONTENT
        layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        updateLayout()
    }

    private fun openPanel() {
        panelOpen = true
        binding.bubble.visibility = View.GONE
        binding.panel.visibility = View.VISIBLE
        // Allow focus so EditText can receive keyboard input.
        layoutParams.flags = layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        layoutParams.width = WindowManager.LayoutParams.WRAP_CONTENT
        layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        updateLayout()
    }

    private fun closePanel() {
        hideKeyboard()
        showBubble()
    }

    private fun updateLayout() {
        if (::binding.isInitialized) {
            runCatching { windowManager.updateViewLayout(binding.root, layoutParams) }
        }
    }

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(binding.inputMessage.windowToken, 0)
        } catch (_: Throwable) {
        }
    }

    private fun applyBubbleShape() {
        val shape = BubbleShape.fromName(prefs.bubbleShape)
        binding.bubbleAvatar.outlineProvider = shape.outlineProvider()
        binding.bubbleAvatar.clipToOutline = true
        binding.bubbleAvatar.invalidateOutline()
    }

    private fun sendCurrentMessage() {
        val text = binding.inputMessage.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) return
        if (sendJob?.isActive == true) return

        binding.inputMessage.setText("")
        adapter.add(ChatMessage(text, fromUser = true))
        adapter.add(ChatMessage(getString(R.string.thinking), fromUser = false, pending = true))
        scrollToBottom()
        setStatus(getString(R.string.thinking))

        sendJob = serviceScope.launch {
            try {
                val screen = if (PhoneControlService.isEnabled()) {
                    withContext(Dispatchers.IO) { PhoneControlService.getScreenText() }
                } else null

                val reply = withContext(Dispatchers.IO) { client.sendMessage(text, screen) }
                val actions = PhoneActions.extract(reply)
                val clean = PhoneActions.stripActions(reply)

                adapter.removeLastIfPending()
                if (clean.isNotBlank()) {
                    adapter.add(ChatMessage(clean, fromUser = false))
                }

                if (actions.isNotEmpty()) {
                    val results = mutableListOf<String>()
                    for ((type, value) in actions) {
                        val result = withContext(Dispatchers.IO) { PhoneActions.execute(type, value) }
                        results.add("• $type: $result")
                    }
                    adapter.add(ChatMessage("Действия:\n" + results.joinToString("\n"), fromUser = false))
                }

                if (clean.isBlank() && actions.isEmpty()) {
                    adapter.add(ChatMessage("(пустой ответ)", fromUser = false))
                }
            } catch (t: Throwable) {
                adapter.removeLastIfPending()
                val msg = (t.message ?: t.toString()).take(500)
                adapter.add(ChatMessage(getString(R.string.error_prefix) + msg, fromUser = false))
            } finally {
                setStatus(null)
                scrollToBottom()
            }
        }
    }

    private fun setStatus(text: String?) {
        binding.statusText.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.statusText.text = text.orEmpty()
    }

    private fun scrollToBottom() {
        if (adapter.itemCount > 0) {
            binding.messagesList.scrollToPosition(adapter.itemCount - 1)
        }
    }

    private fun startForegroundWithNotification() {
        val channelId = "tolstiy_tikailo_overlay"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            nm.createNotificationChannel(ch)
        }

        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or pendingIntentImmutable()
        )

        val stopIntent = Intent(this, OverlayService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or pendingIntentImmutable()
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(0, getString(R.string.notif_stop), stopPending)
            .build()

        startForeground(NOTIF_ID, notification)
    }

    private fun pendingIntentImmutable(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
    }

    inner class BubbleTouchListener : View.OnTouchListener {
        private var initialX = 0
        private var initialY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var moved = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        layoutParams.x = initialX + dx
                        layoutParams.y = initialY + dy
                        updateLayout()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        openPanel()
                    }
                    return true
                }
            }
            return false
        }
    }

    inner class PanelDragTouchListener : View.OnTouchListener {
        private var initialX = 0
        private var initialY = 0
        private var touchX = 0f
        private var touchY = 0f

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = initialX + (event.rawX - touchX).toInt()
                    layoutParams.y = initialY + (event.rawY - touchY).toInt()
                    updateLayout()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    v.performClick()
                    return true
                }
            }
            return false
        }
    }

    companion object {
        const val ACTION_STOP = "com.tolstiy.tikailo.action.STOP"
        const val ACTION_SHOW = "com.tolstiy.tikailo.action.SHOW"
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_SHOW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
