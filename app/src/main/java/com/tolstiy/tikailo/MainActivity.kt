package com.tolstiy.tikailo

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.tolstiy.tikailo.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, R.string.notification_permission_denied, Toast.LENGTH_LONG).show()
        }
        // Start service anyway if enabled and overlay permission is granted.
        maybeStartService()
    }

    private var selectedShape: BubbleShape = BubbleShape.CIRCLE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = Prefs(this)
        setupShapeDropdown()
        loadSettings()
        refreshOverlayStatus()

        binding.btnSave.setOnClickListener { saveSettings() }
        binding.btnOverlayPermission.setOnClickListener { requestOverlayPermission() }
        binding.switchEnabled.setOnCheckedChangeListener { _, isChecked ->
            prefs.enabled = isChecked
            if (isChecked) {
                ensurePermissionsAndStart()
            } else {
                OverlayService.stop(this)
                refreshOverlayStatus()
            }
        }
    }

    private fun setupShapeDropdown() {
        val titles = BubbleShape.entries.map { it.title }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, titles)
        binding.inputBubbleShape.setAdapter(adapter)
        binding.inputBubbleShape.setOnItemClickListener { _, _, position, _ ->
            selectedShape = BubbleShape.entries[position]
        }
    }

    override fun onResume() {
        super.onResume()
        refreshOverlayStatus()
        // If user came back from overlay permission screen and toggle is on, start.
        if (prefs.enabled && Settings.canDrawOverlays(this)) {
            ensureNotificationPermissionThenStart()
        }
    }

    private fun loadSettings() {
        binding.inputServerUrl.setText(prefs.serverUrl)
        binding.inputApiKey.setText(prefs.apiKey)
        binding.inputModel.setText(prefs.model)
        selectedShape = BubbleShape.fromName(prefs.bubbleShape)
        binding.inputBubbleShape.setText(selectedShape.title, false)
        binding.switchEnabled.isChecked = prefs.enabled
    }

    private fun saveSettings() {
        prefs.serverUrl = binding.inputServerUrl.text?.toString().orEmpty()
        prefs.apiKey = binding.inputApiKey.text?.toString().orEmpty()
        prefs.model = binding.inputModel.text?.toString().orEmpty()
        prefs.bubbleShape = selectedShape.name

        // If server settings changed, reset session so next message creates fresh session.
        prefs.clearSession()

        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        binding.textStatus.text = getString(R.string.saved)

        if (prefs.enabled) {
            // Restart service so bubble shape/settings apply immediately.
            OverlayService.stop(this)
            ensurePermissionsAndStart()
        }
    }

    private fun ensurePermissionsAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            refreshOverlayStatus()
            requestOverlayPermission()
            return
        }
        ensureNotificationPermissionThenStart()
    }

    private fun ensureNotificationPermissionThenStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        maybeStartService()
    }

    private fun maybeStartService() {
        if (prefs.enabled && Settings.canDrawOverlays(this)) {
            OverlayService.start(this)
            refreshOverlayStatus()
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun refreshOverlayStatus() {
        val canDraw = Settings.canDrawOverlays(this)
        if (canDraw) {
            binding.textOverlayStatus.text = "Разрешение на показ поверх экрана: есть"
            binding.btnOverlayPermission.visibility = View.GONE
        } else {
            binding.textOverlayStatus.text = "Разрешение на показ поверх экрана: не выдано"
            binding.btnOverlayPermission.visibility = View.VISIBLE
        }

        val status = when {
            !prefs.enabled -> "Ассистент выключен"
            !canDraw -> "Включён, но нет разрешения на оверлей"
            prefs.serverUrl.isBlank() -> "Включён, но не указан адрес сервера"
            else -> "Ассистент включён. Пузырь появится поверх экрана."
        }
        binding.textStatus.text = status
    }
}
