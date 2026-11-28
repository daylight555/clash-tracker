package com.example.clashtracker

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    private val screenshotPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) showSampleEditor(uri)
        }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val serviceIntent = Intent(this, OverlayService::class.java).apply {
                    putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(OverlayService.EXTRA_RESULT_DATA, result.data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                statusText.text = "Overlay running — switch to Clash Royale"
            } else {
                statusText.text = "Screen capture permission denied"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        CardDatabase.load(this)
        findViewById<Button>(R.id.addSampleButton).setOnClickListener {
            screenshotPicker.launch("image/*")
        }
        updateSampleCount()
        val startButton = findViewById<Button>(R.id.startButton)

        startButton.setOnClickListener {
            if (TemplateLibrary.samples(this).isEmpty()) {
                statusText.text = "Add at least one opponent deployment sample first."
                return@setOnClickListener
            }
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                statusText.text = "Grant the overlay permission, then tap the button again"
                return@setOnClickListener
            }

            if (!ForegroundAppChecker.hasUsageAccess(this)) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                statusText.text =
                    "Find \"Clash Tracker\" in the list and enable usage access, " +
                    "then come back and tap the button again. This is what lets " +
                    "the app tell when Clash Royale is actually open, so it never " +
                    "runs anywhere else."
                return@setOnClickListener
            }

            requestScreenCapture()
        }
    }

    private fun showSampleEditor(uri: Uri) {
        val screenshot = try {
            TemplateLibrary.readScreenshot(this, uri)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        if (screenshot == null) {
            statusText.text = "Choose a full portrait screenshot of the battlefield."
            return
        }

        val cardNames = CardDatabase.allCardNames().sorted()
        val cards = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity,
                android.R.layout.simple_spinner_item, cardNames).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            contentDescription = "Card in the selected deployment"
        }
        val instructions = TextView(this).apply {
            text = "Choose the card, then draw a tight box around its enemy deployment and red marker."
        }
        val cropView = TemplateCropView(this, screenshot).apply {
            contentDescription = "Battlefield screenshot for drawing the sample rectangle"
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, 0)
            addView(instructions)
            addView(cards)
            addView(cropView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.52).toInt()
            ))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Add deployment sample")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save sample", null)
            .create()
        dialog.setOnDismissListener { screenshot.recycle() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val sample = cropView.crop()
            if (sample == null) {
                instructions.text = "Draw a larger rectangle over the unit and its red marker."
                return@setOnClickListener
            }
            try {
                TemplateLibrary.save(this, cards.selectedItem as String, sample)
                stopService(Intent(this, OverlayService::class.java))
                updateSampleCount()
                dialog.dismiss()
            } catch (error: IllegalArgumentException) {
                instructions.text = error.message ?: "Choose a valid sample area."
            } catch (_: IOException) {
                instructions.text = "Couldn't save the sample. Check your device storage."
            } finally {
                if (sample !== screenshot) sample.recycle()
            }
        }
    }

    private fun updateSampleCount() {
        val samples = TemplateLibrary.samples(this)
        val cards = samples.map { it.first }.distinct().size
        statusText.text = if (samples.isEmpty()) "Add opponent deployment samples to get started."
            else "${samples.size} samples across $cards cards. Ready to start capture."
    }

    private fun requestScreenCapture() {
        val projectionManager =
            getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            projectionManager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            projectionManager.createScreenCaptureIntent()
        }
        projectionLauncher.launch(captureIntent)
    }
}
