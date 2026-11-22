package com.pixel7.sensors.domain.math

/**
 * Circular angle smoothing and bounded in-memory ring buffer utilities.
 */
object AngleFilter {

    /**
     * Shortest-arc exponential moving average across the 0/360 degree wraparound boundary.
     * Example: smoothHeadingDeg(358f, 2f, 0.5f) == 0.0f (never 180.0f).
     */
    fun smoothHeadingDeg(previousDeg: Float, targetDeg: Float, alpha: Float): Float {
        val clampedAlpha = alpha.coerceIn(0f, 1f)
        val delta = shortestAngleDeltaDeg(previousDeg, targetDeg)
        return OrientationMath.normalizeDegrees360(previousDeg + clampedAlpha * delta)
    }

    /** Signed shortest angular difference (target - current) in [-180, +180). */
    fun shortestAngleDeltaDeg(currentDeg: Float, targetDeg: Float): Float {
        return (((targetDeg - currentDeg) % 360f) + 540f) % 360f - 180f
    }

    fun smoothScalar(previous: Float, target: Float, alpha: Float): Float {
        val a = alpha.coerceIn(0f, 1f)
        return previous + a * (target - previous)
    }
}

/**
 * Fixed-capacity, bounded in-memory ring buffer for real-time telemetry traces.
 */
class FloatRingBuffer(val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val data = FloatArray(capacity)
    private var head = 0
    private var count = 0

    val size: Int
        get() = count

    fun push(value: Float) {
        data[head] = value
        head = (head + 1) % capacity
        if (count < capacity) {
            count++
        }
    }

    fun toOrderedList(): List<Float> {
        if (count == 0) return emptyList()
        val result = ArrayList<Float>(count)
        val start = if (count == capacity) head else 0
        for (i in 0 until count) {
            result.add(data[(start + i) % capacity])
        }
        return result
    }

    fun clear() {
        head = 0
        count = 0
    }
}
