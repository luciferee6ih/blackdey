package com.uacspoofer.mobile.runtime

/** Decode-size helpers so user pictures never land in RAM at camera resolution. */
object BitmapBudget {
    /** Largest power-of-two inSampleSize that keeps the longer side at or above [maxSide]. */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        var longer = maxOf(width, height)
        while (longer / 2 >= maxSide) {
            longer /= 2
            sample *= 2
        }
        return sample
    }
}
