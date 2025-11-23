package com.skripsi.faceexpressiondetection.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.skripsi.faceexpressiondetection.databinding.ActivityKlasifikasiBinding
import com.skripsi.faceexpressiondetection.detection.BoundingBox
import com.skripsi.faceexpressiondetection.detection.FaceAssets
import com.skripsi.faceexpressiondetection.detection.YoloDetectionHelper
import java.io.InputStream
import kotlin.math.max

class KlasifikasiActivity : AppCompatActivity(), YoloDetectionHelper.DetectorListener {
    private lateinit var binding: ActivityKlasifikasiBinding
    private lateinit var detector: YoloDetectionHelper
    private var inputWidth = 640
    private var inputHeight = 640
    private var displayBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityKlasifikasiBinding.inflate(layoutInflater)
        setContentView(binding.root)

        try {
            detector = YoloDetectionHelper(this, FaceAssets.MODEL_PATH, FaceAssets.LABELS_PATH, this)
            detector.setup()

            // Get input size from model
            inputWidth = detector.getInputWidth()
            inputHeight = detector.getInputHeight()
            Log.d("DETECT", "Model input size: $inputWidth x $inputHeight")
        } catch (e: Exception) {
            Log.e("DETECT", "Error initializing detector", e)
            showToast("Error initializing face detection")
            finish()
            return
        }

        setupClickListeners()
    }

    private fun setupClickListeners() {
        // Gallery button
        binding.btnGalleryFace.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        binding.btnCameraFace.setOnClickListener {
            cameraLauncher.launch(null)
        }

        binding.backButton.setOnClickListener {
            onBackPressed()
        }
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            try {
                val inputStream: InputStream? = contentResolver.openInputStream(it)
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inSampleSize = calculateInSampleSize(this, 1024, 1024)
                }
                val bitmap = BitmapFactory.decodeStream(inputStream, null, options)
                inputStream?.close()

                if (bitmap != null) {
                    Log.d("DETECT", "Original bitmap size: ${bitmap.width} x ${bitmap.height}")
                    runDetection(bitmap)
                } else {
                    showToast("Failed to load image from gallery")
                }
            } catch (e: Exception) {
                Log.e("DETECT", "Error processing gallery image", e)
                showToast("Error processing image from gallery")
            }
        }
    }

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            Log.d("DETECT", "Camera bitmap size: ${bitmap.width} x ${bitmap.height}")
            runDetection(bitmap)
        } else {
            showToast("Failed to capture image")
        }
    }

    private fun runDetection(originalBitmap: Bitmap) {
        try {
            binding.tvResult.text = "Processing..."

            displayBitmap = createDisplayBitmap(originalBitmap)
            binding.imgFace.setImageBitmap(displayBitmap)

            val modelInputBitmap = createModelInputBitmap(originalBitmap)

            Log.d("DETECT", "Display bitmap: ${displayBitmap?.width} x ${displayBitmap?.height}")
            Log.d("DETECT", "Model input bitmap: ${modelInputBitmap.width} x ${modelInputBitmap.height}")

            detector.detect(modelInputBitmap)
        } catch (e: Exception) {
            Log.e("DETECT", "Error in runDetection", e)
            showToast("Error processing image")
            binding.tvResult.text = "Error processing image"
        }
    }


    private fun createDisplayBitmap(original: Bitmap): Bitmap {
        val maxDisplaySize = 1000 // Maximum size for display
        val originalWidth = original.width.toFloat()
        val originalHeight = original.height.toFloat()

        val scale = kotlin.math.min(maxDisplaySize / originalWidth, maxDisplaySize / originalHeight)
        val scaledWidth = (originalWidth * scale).toInt()
        val scaledHeight = (originalHeight * scale).toInt()

        return Bitmap.createScaledBitmap(original, scaledWidth, scaledHeight, true)
    }


    private fun createModelInputBitmap(original: Bitmap): Bitmap {

        val size = max(original.width, original.height)
        val squareBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(squareBitmap)
        canvas.drawColor(android.graphics.Color.BLACK)

        val left = (size - original.width) / 2f
        val top = (size - original.height) / 2f
        canvas.drawBitmap(original, left, top, null)

        return Bitmap.createScaledBitmap(squareBitmap, inputWidth, inputHeight, true)
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1

        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2

            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    // Handle empty detection - no bounding box logic needed
    override fun onEmptyDetect() {
        runOnUiThread {
            try {
                binding.tvResult.text = "No face expression detected"
                Log.d("DETECT", "No face detected in image")
            } catch (e: Exception) {
                Log.e("DETECT", "Error in onEmptyDetect", e)
            }
        }
    }

    override fun onDetect(boundingBoxes: List<BoundingBox>, inferenceTime: Long) {
        runOnUiThread {
            try {
                Log.d("DETECT", "Detected ${boundingBoxes.size} faces, inference time: ${inferenceTime}ms")
                val resultText = if (boundingBoxes.isNotEmpty()) {
                    val detectionResults = boundingBoxes.mapIndexed { index, box ->
                        "${box.clsName} (Confident ${"%.1f".format(box.cnf * 100)}%)"
                    }
                    detectionResults.joinToString("\n")
                } else {
                    "No face expression detected"
                }

                binding.tvResult.text = resultText
            } catch (e: Exception) {
                Log.e("DETECT", "Error in onDetect", e)
                binding.tvResult.text = "Error displaying results"
            }
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            detector.clear()
            displayBitmap?.recycle()
        } catch (e: Exception) {
            Log.e("DETECT", "Error in onDestroy", e)
        }
    }
}
