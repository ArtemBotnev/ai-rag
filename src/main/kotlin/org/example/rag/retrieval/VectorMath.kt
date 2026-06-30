package org.example.rag.retrieval

import kotlin.math.sqrt

object VectorMath {
    fun minMaxNormalize(vector: List<Double>): List<Double> {
        if (vector.isEmpty()) return emptyList()
        val min = vector.min()
        val max = vector.max()
        if (max == min) return List(vector.size) { 0.0 }
        return vector.map { (it - min) / (max - min) }
    }

    fun cosineSimilarity(left: List<Double>, right: List<Double>): Double {
        if (left.isEmpty() || right.isEmpty() || left.size != right.size) return 0.0
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        for (i in left.indices) {
            dot += left[i] * right[i]
            leftNorm += left[i] * left[i]
            rightNorm += right[i] * right[i]
        }
        if (leftNorm == 0.0 || rightNorm == 0.0) return 0.0
        return dot / (sqrt(leftNorm) * sqrt(rightNorm))
    }
}
