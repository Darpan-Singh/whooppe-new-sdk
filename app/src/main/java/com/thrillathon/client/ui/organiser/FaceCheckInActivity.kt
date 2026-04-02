package com.thrillathon.client.ui.organiser

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.*
import android.view.View
import android.widget.*
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.thrillathon.client.BuildConfig
import com.thrillathon.client.R
import com.thrillathon.client.recognition.FaceRecognitionService
import com.thrillathon.client.ui.dashboard.DashboardViewModel
import com.thrillathon.client.ui.dashboard.FaceOverlayView
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class FaceCheckInActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var faceOverlay: FaceOverlayView
    private lateinit var tvInstruction: TextView
    private lateinit var uploadingOverlay: FrameLayout
    private lateinit var resultCard: LinearLayout
    private lateinit var tvResultMessage: TextView
    private lateinit var tvResponseRaw: TextView
    private lateinit var tvColorBadge: TextView
    private lateinit var btnScanAgain: Button
    private lateinit var btnBack: ImageButton

    private lateinit var viewModel: DashboardViewModel
    private lateinit var imageCapture: ImageCapture
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var rekognitionService: FaceRecognitionService

    private val httpClient = OkHttpClient()
    private val BASE_URL = "https://api-sigma-five-15.vercel.app"

    private var isProcessing = false
    private var isCaptured = false
    private var eventId = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_face_checkin)

        eventId = intent.getStringExtra("event_id") ?: ""

        previewView     = findViewById(R.id.previewView)
        faceOverlay     = findViewById(R.id.faceOverlay)
        tvInstruction   = findViewById(R.id.tvInstruction)
        uploadingOverlay = findViewById(R.id.uploadingOverlay)
        resultCard      = findViewById(R.id.resultCard)
        tvResultMessage = findViewById(R.id.tvResultMessage)
        tvResponseRaw   = findViewById(R.id.tvResponseRaw)
        tvColorBadge    = findViewById(R.id.tvColorBadge)
        btnScanAgain    = findViewById(R.id.btnScanAgain)
        btnBack         = findViewById(R.id.btnBack)

        viewModel = ViewModelProvider(this)[DashboardViewModel::class.java]
        cameraExecutor = Executors.newSingleThreadExecutor()

        // Direct AWS Rekognition SDK — credentials fetched automatically via Cognito, no keys in app
        rekognitionService = FaceRecognitionService(
            context        = this,
            identityPoolId = BuildConfig.AWS_IDENTITY_POOL_ID,
            region         = BuildConfig.AWS_REGION,
            collectionId   = BuildConfig.AWS_COLLECTION
        )

        // Warm up: fetch Cognito credentials NOW in background while the user positions
        // their face. By the time the scan triggers, credentials are already cached —
        // so the first scan is just as fast as every scan after it.
        CoroutineScope(Dispatchers.IO).launch {
            rekognitionService.warmUp()
        }

        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER

        faceOverlay.onProgressComplete = {
            Handler(Looper.getMainLooper()).postDelayed({ captureAndVerify() }, 400)
        }

        btnBack.setOnClickListener { finish() }

        btnScanAgain.setOnClickListener {
            resultCard.visibility = View.GONE
            tvInstruction.visibility = View.VISIBLE
            isCaptured = false
            faceOverlay.resetProgress()
        }

        checkCameraPermission()
    }

    private fun checkCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 100)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100 &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()

            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                val mediaImage = imageProxy.image
                if (mediaImage == null || isProcessing || isCaptured) {
                    imageProxy.close()
                    return@setAnalyzer
                }
                isProcessing = true

                val image = InputImage.fromMediaImage(
                    mediaImage,
                    imageProxy.imageInfo.rotationDegrees
                )

                viewModel.detectFaceMesh(
                    image,
                    onSuccess = { meshes ->
                        runOnUiThread {
                            faceOverlay.setFaceMesh(
                                meshes,
                                imageProxy.width,
                                imageProxy.height,
                                imageProxy.imageInfo.rotationDegrees,
                                isFrontCamera = true
                            )
                        }
                        isProcessing = false
                        imageProxy.close()
                    },
                    onFailure = {
                        isProcessing = false
                        imageProxy.close()
                    }
                )
            }

            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                this,
                CameraSelector.DEFAULT_FRONT_CAMERA,
                preview,
                imageAnalysis,
                imageCapture
            )

        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureAndVerify() {
        if (isCaptured) return
        isCaptured = true

        val file = File(cacheDir, "checkin_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(file).build()

        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    showUploading(true)
                    detectAndVerify(file, eventId)
                }

                override fun onError(exception: ImageCaptureException) {
                    exception.printStackTrace()
                    isCaptured = false
                    faceOverlay.resetProgress()
                }
            }
        )
    }

    /**
     * 1. Decode captured JPEG
     * 2. ML Kit face detection → crop face bounding box
     * 3. Send ONLY cropped face bytes straight to AWS Rekognition SDK
     * 4. Use returned ExternalImageId to validate ticket in MongoDB (backend)
     */
    private fun detectAndVerify(imageFile: File, eventId: String) {
        val bitmap = BitmapFactory.decodeFile(imageFile.path)
        if (bitmap == null) {
            showUploading(false)
            showResult("black", "Failed to decode image")
            imageFile.delete()
            return
        }

        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.15f)
                .build()
        )

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                if (faces.isEmpty()) {
                    showUploading(false)
                    showResult("black", "No face detected. Please try again.")
                    imageFile.delete()
                    isCaptured = false
                    faceOverlay.resetProgress()
                    return@addOnSuccessListener
                }

                val bounds = faces.first().boundingBox
                val left   = bounds.left.coerceAtLeast(0)
                val top    = bounds.top.coerceAtLeast(0)
                val width  = bounds.width().coerceAtMost(bitmap.width - left)
                val height = bounds.height().coerceAtMost(bitmap.height - top)

                val faceBitmap = Bitmap.createBitmap(bitmap, left, top, width, height)

                // Compress face crop to JPEG bytes before sending
                val stream = ByteArrayOutputStream()
                faceBitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
                val faceBytes = stream.toByteArray()

                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val match = rekognitionService.searchFace(faceBytes)
                        if (match != null) {
                            // Stage 1 (~800ms): Rekognition matched — show feedback NOW.
                            // Hide spinner, show intermediate card while MongoDB runs.
                            withContext(Dispatchers.Main) {
                                showUploading(false)
                                showFaceRecognized()
                            }
                            // Stage 2 (~400ms later): MongoDB validates ticket and returns name.
                            // Card already visible — just updates color + message.
                            validateTicket(match.externalImageId, eventId)
                        } else {
                            withContext(Dispatchers.Main) {
                                showUploading(false)
                                showResult("red", "Face not registered")
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            showUploading(false)
                            showResult("black", "Recognition error: ${e.message}")
                        }
                    } finally {
                        imageFile.delete()
                    }
                }
            }
            .addOnFailureListener { e ->
                showUploading(false)
                showResult("black", "Detection failed: ${e.message}")
                imageFile.delete()
                isCaptured = false
                faceOverlay.resetProgress()
            }
    }

    /**
     * MongoDB ticket lookup only — no Rekognition here.
     * Endpoint: POST /api/face-verify/validate-by-id
     * Body:     { "externalImageId": "...", "eventId": "..." }
     * Expected: { "color": "green|red" }
     *
     * Name already came from Rekognition (externalImageId = full name).
     * Card is already visible from showFaceRecognized() — this only
     * updates the background color and ticket status line.
     * showUploading(false) is NOT called here — spinner was already hidden.
     */
    private suspend fun validateTicket(externalImageId: String, eventId: String) {
        val prefs = getSharedPreferences("whoopie_prefs", 0)
        val token = prefs.getString("auth_token", "") ?: ""

        try {
            val body = JSONObject()
                .put("externalImageId", externalImageId)
                .put("eventId", eventId)
                .toString()
                .toRequestBody("application/json".toMediaType())

            val request = Request.Builder()
                .url("$BASE_URL/api/face-verify/validate-by-id")
                .addHeader("Authorization", "Bearer $token")
                .post(body)
                .build()

            val response = httpClient.newCall(request).execute()
            val json     = JSONObject(response.body?.string() ?: "{}")
            val color    = json.optString("color", "black")

            // MongoDB returns the full name — build the final message here
            val name    = json.optString("name", "")
            val message = when {
                color == "green" && name.isNotEmpty() -> "Welcome, you are recognized as $name!\nTicket verified ✓"
                color == "red"   && name.isNotEmpty() -> "You are recognized as $name\nNo valid ticket for this event"
                else -> json.optString("message", "Verification failed")
            }

            withContext(Dispatchers.Main) {
                showResult(color, message)
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                showResult("black", "Network error: ${e.message}")
            }
        }
    }

    // Stage 1: shown immediately after Rekognition matches (~800ms).
    // Spinner already hidden before this is called.
    private fun showFaceRecognized() {
        tvInstruction.visibility = View.GONE
        resultCard.visibility = View.VISIBLE
        resultCard.setBackgroundColor(Color.parseColor("#1A2A3A"))
        tvResultMessage.text = "Face Recognized · Verifying ticket..."
        tvResultMessage.setTextColor(Color.parseColor("#4FC3F7"))
    }

    // Stage 2: called when MongoDB responds — updates the already-visible card.
    @SuppressLint("SetTextI18n")
    private fun showResult(color: String, message: String) {
        tvInstruction.visibility = View.GONE
        resultCard.visibility = View.VISIBLE
        tvResultMessage.text = message

        val bgColor = when (color.lowercase()) {
            "green" -> Color.parseColor("#1A4A2E")
            "red"   -> Color.parseColor("#4A1A1A")
            else    -> Color.parseColor("#1C1C1C")
        }
        val borderColor = when (color.lowercase()) {
            "green" -> Color.parseColor("#00C853")
            "red"   -> Color.parseColor("#FF5252")
            else    -> Color.parseColor("#555555")
        }

        resultCard.setBackgroundColor(bgColor)
        tvResultMessage.setTextColor(borderColor)
    }

    private fun showUploading(show: Boolean) {
        uploadingOverlay.visibility = if (show) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}
