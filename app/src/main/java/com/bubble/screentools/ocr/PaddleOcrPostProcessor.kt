package com.bubble.screentools.ocr

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin DBNet & CTC Post-Processor for PaddleOCR Mobile (PP-OCRv4) — ZERO OpenCV bloat!
 * - Extracts tight text-line bounding boxes from DBNet probability maps using iterative 4-connected
 *   component labeling + DBNet perimeter/area unclip expansion.
 * - Decodes SVTR-LCNet / CRNN CTC output tensors into clean UTF-8 strings with confidence scores.
 * - 100% JVM unit-testable with zero Android framework dependencies.
 */
object PaddleOcrPostProcessor {

    data class DetectedBox(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val score: Float
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    data class DecodedText(
        val text: String,
        val confidence: Float
    )

    /**
     * Extracts text bounding boxes from a flattened DBNet probability map (`height * width` floats in 0..1).
     */
    fun extractBoxesFromProbMap(
        probMap: FloatArray,
        mapWidth: Int,
        mapHeight: Int,
        srcWidth: Int,
        srcHeight: Int,
        binaryThreshold: Float = 0.28f,
        boxScoreThreshold: Float = 0.42f,
        unclipRatio: Float = 1.75f,
        minBoxSidePx: Int = 3
    ): List<DetectedBox> {
        if (mapWidth <= 0 || mapHeight <= 0 || probMap.size < mapWidth * mapHeight) return emptyList()
        if (srcWidth <= 0 || srcHeight <= 0) return emptyList()

        val total = mapWidth * mapHeight
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val results = mutableListOf<DetectedBox>()

        val scaleX = srcWidth.toFloat() / mapWidth.toFloat()
        val scaleY = srcHeight.toFloat() / mapHeight.toFloat()

        for (startIdx in 0 until total) {
            if (visited[startIdx] || probMap[startIdx] < binaryThreshold) continue

            var qHead = 0
            var qTail = 0
            queue[qTail++] = startIdx
            visited[startIdx] = true

            var minX = mapWidth
            var maxX = 0
            var minY = mapHeight
            var maxY = 0
            var scoreSum = 0f
            var count = 0

            while (qHead < qTail) {
                val cur = queue[qHead++]
                val cy = cur / mapWidth
                val cx = cur % mapWidth
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                scoreSum += probMap[cur]
                count++

                // 4-connected neighbors
                if (cx > 0) {
                    val n = cur - 1
                    if (!visited[n] && probMap[n] >= binaryThreshold) {
                        visited[n] = true
                        queue[qTail++] = n
                    }
                }
                if (cx + 1 < mapWidth) {
                    val n = cur + 1
                    if (!visited[n] && probMap[n] >= binaryThreshold) {
                        visited[n] = true
                        queue[qTail++] = n
                    }
                }
                if (cy > 0) {
                    val n = cur - mapWidth
                    if (!visited[n] && probMap[n] >= binaryThreshold) {
                        visited[n] = true
                        queue[qTail++] = n
                    }
                }
                if (cy + 1 < mapHeight) {
                    val n = cur + mapWidth
                    if (!visited[n] && probMap[n] >= binaryThreshold) {
                        visited[n] = true
                        queue[qTail++] = n
                    }
                }
            }

            val bw = (maxX - minX + 1)
            val bh = (maxY - minY + 1)
            if (bw < minBoxSidePx || bh < minBoxSidePx) continue
            val meanScore = scoreSum / max(1, count)
            if (meanScore < boxScoreThreshold) continue

            // DBNet Vatti-style box unclip expansion: d = (area * (unclipRatio - 1)) / perimeter
            val area = (bw * bh).toFloat()
            val perimeter = 2f * (bw + bh).toFloat()
            val expand = if (perimeter > 0f) {
                (area * (unclipRatio - 1f) / perimeter).coerceIn(1f, max(bw, bh) * 0.45f)
            } else {
                1.5f
            }
            val padX = expand * 1.15f
            val padY = expand * 1.25f

            val left = ((minX - padX) * scaleX).coerceIn(0f, srcWidth.toFloat())
            val top = ((minY - padY) * scaleY).coerceIn(0f, srcHeight.toFloat())
            val right = ((maxX + 1 + padX) * scaleX).coerceIn(left + 1f, srcWidth.toFloat())
            val bottom = ((maxY + 1 + padY) * scaleY).coerceIn(top + 1f, srcHeight.toFloat())

            if ((right - left) >= 8f && (bottom - top) >= 8f) {
                results.add(DetectedBox(left, top, right, bottom, meanScore))
            }
        }

        // Natural top-to-bottom, left-to-right reading order
        return results.sortedWith(
            compareBy<DetectedBox>({ (it.top / 16f).roundToInt() }, { it.left })
        )
    }

    /**
     * Greedy CTC decoder for PaddleOCR recognition output (`[timeSteps][vocabSize]`).
     * Index 0 is always the CTC blank token; dictionary entries map to `1..dict.size`;
     * if `vocabSize > dict.size + 1`, the final slot maps to ASCII space `" "`.
     */
    fun decodeCtc(
        logits: Array<FloatArray>,
        dictionary: List<String>,
        minConfidence: Float = 0.15f
    ): DecodedText {
        if (logits.isEmpty() || dictionary.isEmpty()) return DecodedText("", 0f)
        val sb = StringBuilder()
        var lastIndex = -1
        var confSum = 0f
        var charCount = 0

        for (step in logits) {
            if (step.isEmpty()) continue
            var bestIdx = 0
            var bestVal = step[0]
            var minVal = step[0]
            for (v in 1 until step.size) {
                val cur = step[v]
                if (cur > bestVal) {
                    bestVal = cur
                    bestIdx = v
                }
                if (cur < minVal) minVal = cur
            }
            if (bestIdx != 0 && bestIdx != lastIndex) {
                val dictIdx = bestIdx - 1
                val token = when {
                    dictIdx in dictionary.indices -> dictionary[dictIdx]
                    dictIdx == dictionary.size -> " "
                    else -> null
                }
                if (token != null) {
                    sb.append(token)
                    // Handle both post-Softmax probabilities [0..1] and raw pre-Softmax logits cleanly
                    val prob = if (minVal >= -0.001f && bestVal <= 1.001f) {
                        bestVal.coerceIn(0f, 1f)
                    } else {
                        var sumExp = 0.0
                        for (v in step) {
                            sumExp += exp((v - bestVal).toDouble().coerceAtLeast(-50.0))
                        }
                        if (sumExp > 0.0) (1.0 / sumExp).toFloat().coerceIn(0f, 1f) else 0f
                    }
                    confSum += prob
                    charCount++
                }
            }
            lastIndex = bestIdx
        }

        val avgConf = if (charCount > 0) confSum / charCount else 0f
        val text = sb.toString().trim()
        return if (avgConf >= minConfidence && text.isNotEmpty()) {
            DecodedText(text, avgConf)
        } else {
            DecodedText("", avgConf)
        }
    }

    fun roundUpToMultipleOf32(value: Int, minVal: Int = 32, maxVal: Int = 960): Int {
        val clamped = value.coerceIn(minVal, maxVal)
        val rem = clamped % 32
        val rounded = if (rem == 0) clamped else clamped + (32 - rem)
        return min(rounded, maxVal - (maxVal % 32))
    }
}
