package com.skripsi.faceexpressiondetection.detection

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.common.ops.CastOp
import org.tensorflow.lite.support.common.ops.NormalizeOp
import org.tensorflow.lite.support.image.ImageProcessor
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.support.tensorbuffer.TensorBuffer
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

class YoloDetectionHelper(
    private val context: Context,
    private val modelPath: String,
    private val labelPath: String,
    private val detectorListener: DetectorListener
) {

    private var interpreter: Interpreter? = null
    private var labels = mutableListOf<String>()

    private var tensorWidth = 0
    private var tensorHeight = 0
    private var numChannel = 0
    private var numElements = 0

    private val classStats = mutableMapOf<String, Int>()

    private val imageProcessor = ImageProcessor.Builder()
        .add(NormalizeOp(INPUT_MEAN, INPUT_STANDARD_DEVIATION))
        .add(CastOp(INPUT_IMAGE_TYPE))
        .build()

    fun setup() {
        val model = FileUtil.loadMappedFile(context, modelPath)
        val options = Interpreter.Options()
        options.setNumThreads(4)
        interpreter = Interpreter(model, options)

        val inputShape = interpreter?.getInputTensor(0)?.shape() ?: return
        val outputShape = interpreter?.getOutputTensor(0)?.shape() ?: return

        tensorWidth = inputShape[1]
        tensorHeight = inputShape[2]
        numChannel = outputShape[1]
        numElements = outputShape[2]

        Log.d("YOLO", "Input shape: ${inputShape.contentToString()}")
        Log.d("YOLO", "Output shape: ${outputShape.contentToString()}")
        Log.d("YOLO", "numChannel: $numChannel, numElements: $numElements")

        try {
            val inputStream: InputStream = context.assets.open(labelPath)
            val reader = BufferedReader(InputStreamReader(inputStream))

            labels.clear()
            var line: String? = reader.readLine()
            while (line != null && line.trim().isNotEmpty()) {
                labels.add(line.trim())
                classStats[line.trim()] = 0
                Log.d("YOLO", "Added label: ${line.trim()}")
                line = reader.readLine()
            }

            reader.close()
            inputStream.close()

            Log.d("YOLO", "Total labels loaded: ${labels.size}")
            Log.d("YOLO", "Labels: $labels")
        } catch (e: IOException) {
            Log.e("YOLO", "Error loading labels", e)
            e.printStackTrace()
        }
    }

    fun getInputWidth(): Int = tensorWidth
    fun getInputHeight(): Int = tensorHeight

    fun clear() {
        interpreter?.close()
        interpreter = null
    }

    fun detect(frame: Bitmap) {
        interpreter ?: return
        if (tensorWidth == 0) return
        if (tensorHeight == 0) return
        if (numChannel == 0) return
        if (numElements == 0) return

        var inferenceTime = SystemClock.uptimeMillis()

        val resizedBitmap = Bitmap.createScaledBitmap(frame, tensorWidth, tensorHeight, false)

        val tensorImage = TensorImage(DataType.FLOAT32)
        tensorImage.load(resizedBitmap)
        val processedImage = imageProcessor.process(tensorImage)
        val imageBuffer = processedImage.buffer

        val output = TensorBuffer.createFixedSize(intArrayOf(1, numChannel, numElements), OUTPUT_IMAGE_TYPE)
        interpreter?.run(imageBuffer, output.buffer)

        val bestBoxes = bestBox(output.floatArray)
        inferenceTime = SystemClock.uptimeMillis() - inferenceTime

        if (bestBoxes == null || bestBoxes.isEmpty()) {
            detectorListener.onEmptyDetect()
            return
        }

        detectorListener.onDetect(bestBoxes, inferenceTime)
    }

    private fun bestBox(array: FloatArray): List<BoundingBox>? {
        val boundingBoxes = mutableListOf<BoundingBox>()

        Log.d("YOLO", "=== DETECTION ANALYSIS ===")
        Log.d("YOLO", "Processing ${numElements} detections with ${numChannel} channels")

        for (c in 0 until numElements) {
            var maxConf = -1.0f
            var maxIdx = -1
            val numClasses = numChannel - 4

            // Collect confidence for each class
            val confidences = FloatArray(numClasses)
            for (classIdx in 0 until numClasses) {
                val arrayIdx = c + numElements * (4 + classIdx)
                if (arrayIdx < array.size) {
                    confidences[classIdx] = array[arrayIdx]
                    if (confidences[classIdx] > maxConf) {
                        maxConf = confidences[classIdx]
                        maxIdx = classIdx
                    }
                }
            }

            // Log confidence distribution for first few detections
            if (c < 2) {
                Log.d("YOLO", "Detection $c confidence distribution:")
                for (i in confidences.indices) {
                    if (i < labels.size) {
                        Log.d("YOLO", "  ${labels[i]}: ${String.format("%.4f", confidences[i])}")
                    }
                }
            }

            if (maxConf > CONFIDENCE_THRESHOLD) {
                if (maxIdx >= 0 && maxIdx < labels.size) {
                    val clsName = labels[maxIdx]

                    val cx = array[c]
                    val cy = array[c + numElements]
                    val w = array[c + numElements * 2]
                    val h = array[c + numElements * 3]

                    val x1 = cx - (w / 2F)
                    val y1 = cy - (h / 2F)
                    val x2 = cx + (w / 2F)
                    val y2 = cy + (h / 2F)

                    if (x1 >= -0.1F && x1 <= 1.1F && y1 >= -0.1F && y1 <= 1.1F &&
                        x2 >= -0.1F && x2 <= 1.1F && y2 >= -0.1F && y2 <= 1.1F) {

                        Log.d("YOLO", "BEFORE BIAS CORRECTION: $clsName (class $maxIdx) conf=$maxConf")

                        boundingBoxes.add(
                            BoundingBox(
                                x1 = x1.coerceIn(0f, 1f),
                                y1 = y1.coerceIn(0f, 1f),
                                x2 = x2.coerceIn(0f, 1f),
                                y2 = y2.coerceIn(0f, 1f),
                                cx = cx, cy = cy, w = w, h = h,
                                cnf = maxConf, cls = maxIdx, clsName = clsName
                            )
                        )
                    }
                }
            }
        }

        Log.d("YOLO", "Found ${boundingBoxes.size} detections before bias correction")

        if (boundingBoxes.isEmpty()) return null

        val correctedBoxes = correctBias(boundingBoxes)
        Log.d("YOLO", "After bias correction: ${correctedBoxes.size} detections")

        correctedBoxes.forEach { box ->
            Log.d("YOLO", "AFTER BIAS CORRECTION: ${box.clsName} (class ${box.cls}) conf=${String.format("%.4f", box.cnf)}")
        }

        if (correctedBoxes.isEmpty()) return null

        val nmsResult = applyNMS(correctedBoxes)
        Log.d("YOLO", "After NMS: ${nmsResult.size} detections")

        return nmsResult
    }

    private fun correctBias(boundingBoxes: List<BoundingBox>): List<BoundingBox> {
        return boundingBoxes.map { box ->
            val originalConf = box.cnf
            val correctedBox = when (box.cls) {
                2-> {
                    Log.d("YOLO", "Reducing confidence for ${box.clsName}: $originalConf -> ${originalConf * 0.8f}")
                    box.copy(cnf = box.cnf * 0.8f)
                }
                0, 1, 3, 4, 5 -> {
                    val boostedConf = minOf(1.0f, box.cnf * 1.2f)
                    Log.d("YOLO", "Boosting confidence for ${box.clsName}: $originalConf -> $boostedConf")
                    box.copy(cnf = boostedConf)
                }
                else -> box
            }
            correctedBox
        }.filter { it.cnf > CONFIDENCE_THRESHOLD }
    }

    private fun applyNMS(boxes: List<BoundingBox>): MutableList<BoundingBox> {
        val sortedBoxes = boxes.sortedByDescending { it.cnf }.toMutableList()
        val selectedBoxes = mutableListOf<BoundingBox>()

        Log.d("YOLO", "NMS input: ${sortedBoxes.size} boxes")
        sortedBoxes.forEach { box ->
            Log.d("YOLO", "Box: ${box.clsName} conf=${String.format("%.3f", box.cnf)}")
        }

        while (sortedBoxes.isNotEmpty()) {
            val first = sortedBoxes.first()
            selectedBoxes.add(first)
            sortedBoxes.remove(first)

            val iterator = sortedBoxes.iterator()
            while (iterator.hasNext()) {
                val nextBox = iterator.next()
                val iou = calculateIoU(first, nextBox)
                if (iou >= IOU_THRESHOLD) {
                    Log.d("YOLO", "Removing ${nextBox.clsName} due to IoU=$iou with ${first.clsName}")
                    iterator.remove()
                }
            }
        }

        Log.d("YOLO", "NMS output: ${selectedBoxes.size} boxes")
        return selectedBoxes
    }

    private fun calculateIoU(box1: BoundingBox, box2: BoundingBox): Float {
        val x1 = maxOf(box1.x1, box2.x1)
        val y1 = maxOf(box1.y1, box2.y1)
        val x2 = minOf(box1.x2, box2.x2)
        val y2 = minOf(box1.y2, box2.y2)
        val intersectionArea = maxOf(0F, x2 - x1) * maxOf(0F, y2 - y1)
        val box1Area = box1.w * box1.h
        val box2Area = box2.w * box2.h
        return intersectionArea / (box1Area + box2Area - intersectionArea)
    }

    interface DetectorListener {
        fun onEmptyDetect()
        fun onDetect(boundingBoxes: List<BoundingBox>, inferenceTime: Long)
    }

    companion object {
        private const val INPUT_MEAN = 0f
        private const val INPUT_STANDARD_DEVIATION = 255f
        private val INPUT_IMAGE_TYPE = DataType.FLOAT32
        private val OUTPUT_IMAGE_TYPE = DataType.FLOAT32

        private const val CONFIDENCE_THRESHOLD = 0.25F // You can adjust this
        private const val IOU_THRESHOLD = 0.5F
    }
}