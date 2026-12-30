package cx.exc.daash

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class QrScanActivity : AppCompatActivity() {
    companion object {
        const val RESULT_QR = "qr_url"
        const val EXTRA_PKE_MODE = "pke_mode"
    }

    private val analyzerExecutor = Executors.newSingleThreadExecutor()
    private val scanner = BarcodeScanning.getClient()
    private val handled = AtomicBoolean(false)
    private var camera: Camera? = null
    private val zooms = listOf(R.id.btn_zoom_1x to 1f, R.id.btn_zoom_2x to 2f, R.id.btn_zoom_3x to 3f)

    private val photoPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) decodePhoto(uri)
    }

    private val cameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else {
            Toast.makeText(this, str(R.string.qr_allow_camera), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_qr_scan)
        val root = findViewById<LinearLayout>(R.id.qr_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            // Phone on its side: the panel goes beside the camera, which would otherwise be a thin strip.
            root.orientation = LinearLayout.HORIZONTAL
            findViewById<View>(R.id.qr_camera).layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3f)
            findViewById<View>(R.id.qr_panel).layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2f)
        }
        findViewById<View>(R.id.btn_qr_photo).setOnClickListener {
            photoPicker.launch("image/*")
        }
        val pkeMode = intent.getBooleanExtra(EXTRA_PKE_MODE, false)
        if (pkeMode) {
            findViewById<TextView>(R.id.hint).setText(R.string.pke_remote_qr_hint)
            findViewById<TextView>(R.id.hint_detail).setText(R.string.pke_remote_qr_detail)
            findViewById<View>(R.id.btn_manual_wifi).visibility = View.GONE
        } else {
            findViewById<View>(R.id.btn_manual_wifi).setOnClickListener {
                ManualWifiPairing.show(this) { raw, _ ->
                    if (!handled.compareAndSet(false, true)) return@show
                    setResult(RESULT_OK, Intent().putExtra(RESULT_QR, raw))
                    finish()
                }
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onDestroy() {
        analyzerExecutor.shutdown()
        scanner.close()
        super.onDestroy()
    }

    private fun startCamera() {
        val previewView = findViewById<PreviewView>(R.id.preview_view)
        // Catch Throwable: on ROMs that fake their API level CameraX throws NoSuchMethodError (an Error).
        val providerFuture = try { ProcessCameraProvider.getInstance(this) } catch (e: Throwable) {
            cameraFailed(e); return
        }
        providerFuture.addListener({
            val provider = try { providerFuture.get() } catch (e: Throwable) { cameraFailed(e); return@addListener }
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analyzerExecutor) { proxy -> analyze(proxy) }
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis,
                )
                setupZoomButtons()
            } catch (e: Throwable) {
                cameraFailed(e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Camera unusable on this phone: say so and leave the "pick a photo of the QR" path available. */
    private fun cameraFailed(e: Throwable) {
        LogBus.log("[QR] camera start failed: $e")
        findViewById<TextView>(R.id.hint).text = getString(R.string.qr_camera_failed)
        findViewById<View>(R.id.hint_detail).visibility = View.GONE
        for ((id, _) in zooms) findViewById<View>(id).visibility = View.GONE
    }

    private fun setupZoomButtons() {
        for ((id, ratio) in zooms) findViewById<View>(id).setOnClickListener { setZoom(ratio) }
        paintZoom(1f)
    }

    private fun setZoom(ratio: Float) {
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value ?: return
        val clamped = ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        cam.cameraControl.setZoomRatio(clamped)
        paintZoom(ratio)
    }

    private fun paintZoom(current: Float) {
        for ((id, ratio) in zooms) findViewById<MaterialButton>(id).apply {
            isSelected = ratio == current
        }
    }

    private fun decodePhoto(uri: Uri) {
        if (!handled.compareAndSet(false, true)) return
        try {
            val image = InputImage.fromFilePath(this, uri)
            scanner.process(image)
                .addOnSuccessListener { barcodes ->
                    val qr = barcodes.firstOrNull { it.format == Barcode.FORMAT_QR_CODE }?.rawValue
                    if (qr != null) {
                        setResult(RESULT_OK, Intent().putExtra(RESULT_QR, qr))
                        finish()
                    } else {
                        handled.set(false)
                        Toast.makeText(this, getString(R.string.main_invalid_qr), Toast.LENGTH_LONG).show()
                    }
                }
                .addOnFailureListener {
                    handled.set(false)
                    Toast.makeText(this, it.message ?: str(R.string.qr_photo_failed), Toast.LENGTH_LONG).show()
                }
        } catch (e: Exception) {
            handled.set(false)
            Toast.makeText(this, e.message ?: str(R.string.qr_photo_failed), Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun analyze(proxy: ImageProxy) {
        if (handled.get()) {
            proxy.close()
            return
        }
        val media = proxy.image
        if (media == null) {
            proxy.close()
            return
        }
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener { barcodes ->
                val qr = barcodes.firstOrNull { it.format == Barcode.FORMAT_QR_CODE }?.rawValue
                if (qr != null && handled.compareAndSet(false, true)) {
                    setResult(RESULT_OK, Intent().putExtra(RESULT_QR, qr))
                    finish()
                }
            }
            .addOnCompleteListener { proxy.close() }
    }
}
