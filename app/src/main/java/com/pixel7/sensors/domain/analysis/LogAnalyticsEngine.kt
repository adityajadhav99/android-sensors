package com.pixel7.sensors.domain.analysis

import com.pixel7.sensors.domain.math.MagneticMath
import com.pixel7.sensors.domain.math.OrientationMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin numerical analytics, Haversine/ENU GPS projection, peak-preserving
 * min-max downsampling, and event detection for offline Pixel 7 telemetry logs.
 */
object LogAnalyticsEngine {

    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val RAD_TO_DEG_F = (180.0 / PI).toFloat()
    private const val ALTITUDE_HYSTERESIS_M = 0.5f
    private const val MAX_G_SCATTER_POINTS = 1_200

    fun analyze(log: ParsedTelemetryLog): LogAnalysisReport {
        val n = log.rowCount
        val t = log.relTimeSec
        val durationSec = if (n >= 2) (t[n - 1] - t[0]).coerceAtLeast(0.0) else 0.0
        val effectiveHz = if (n >= 2 && durationSec > 0.0) ((n - 1) / durationSec).toFloat() else 0f

        // 1. Sampling interval & gap diagnostics
        val dtSamples = ArrayList<Double>(minOf(n, 1024))
        var dtSumSec = 0.0
        var maxDtSec = 0.0
        var maxDtRow = 0
        for (i in 1 until n) {
            val dt = t[i] - t[i - 1]
            if (dt > 0.0) {
                dtSumSec += dt
                if (dt > maxDtSec) {
                    maxDtSec = dt
                    maxDtRow = i
                }
                if (dtSamples.size < 1024) dtSamples.add(dt)
            }
        }
        val meanDtMs = if (n > 1) ((dtSumSec / (n - 1)) * 1000.0).toFloat() else 0f
        val maxDtMs = (maxDtSec * 1000.0).toFloat()
        val medianDtSec = if (dtSamples.isNotEmpty()) {
            dtSamples.sort()
            dtSamples[dtSamples.size / 2]
        } else {
            0.02
        }
        val gapThresholdSec = maxOf(0.25, medianDtSec * 2.5)
        var gapCount = 0
        if (n > 1) {
            for (i in 1 until n) {
                if ((t[i] - t[i - 1]) > gapThresholdSec) gapCount++
            }
        }

        // 2. IMU Peaks & Magnetometer health
        var peakTotalG = 0f
        var peakTotalGRow = 0
        var peakLinAccel = 0f
        var peakGyroDeg = 0f
        var peakGyroRow = 0

        var magSum = 0.0
        var magCount = 0
        var magInterferenceCount = 0
        var worstMagNorm = 0f
        var worstMagDelta = -1f
        var worstMagRow = 0

        for (i in 0 until n) {
            val gVal = log.accelMagG[i]
            if (gVal.isFinite() && gVal > peakTotalG) {
                peakTotalG = gVal
                peakTotalGRow = i
            }

            val lax = log.linAccelX[i]
            val lay = log.linAccelY[i]
            val laz = log.linAccelZ[i]
            if (lax.isFinite() && lay.isFinite() && laz.isFinite()) {
                val lMag = sqrt(lax * lax + lay * lay + laz * laz)
                if (lMag > peakLinAccel) peakLinAccel = lMag
            }

            val gx = log.gyroXRad[i]
            val gy = log.gyroYRad[i]
            val gz = log.gyroZRad[i]
            if (gx.isFinite() && gy.isFinite() && gz.isFinite()) {
                val omegaDeg = sqrt(gx * gx + gy * gy + gz * gz) * RAD_TO_DEG_F
                if (omegaDeg > peakGyroDeg) {
                    peakGyroDeg = omegaDeg
                    peakGyroRow = i
                }
            }

            val magN = log.magNormUt[i]
            if (magN.isFinite()) {
                magSum += magN
                magCount++
                if (magN < MagneticMath.MIN_EARTH_FIELD_UT || magN > MagneticMath.MAX_EARTH_FIELD_UT) {
                    magInterferenceCount++
                    val delta = maxOf(
                        MagneticMath.MIN_EARTH_FIELD_UT - magN,
                        magN - MagneticMath.MAX_EARTH_FIELD_UT,
                    )
                    if (delta > worstMagDelta) {
                        worstMagDelta = delta
                        worstMagNorm = magN
                        worstMagRow = i
                    }
                }
            }
        }
        val meanMagNormUt = if (magCount > 0) (magSum / magCount).toFloat() else null
        val magInterferencePct = if (magCount > 0) (magInterferenceCount * 100f) / magCount else 0f

        // 3. Altitude & Barometer stats (prefer baroAltM for smooth gain/loss, fallback to GPS altitude)
        var minPress: Float? = null
        var maxPress: Float? = null
        var peakVarioAbs = 0f
        var peakVarioSigned = 0f
        var peakVarioRow = 0

        for (i in 0 until n) {
            val p = log.pressureHpa[i]
            if (p.isFinite()) {
                minPress = minPress?.let { minOf(it, p) } ?: p
                maxPress = maxPress?.let { maxOf(it, p) } ?: p
            }
            val v = log.variometerMps[i]
            if (v.isFinite() && abs(v) > peakVarioAbs) {
                peakVarioAbs = abs(v)
                peakVarioSigned = v
                peakVarioRow = i
            }
        }

        val altSource = if (log.hasBarometer && log.baroAltM.any { it.isFinite() }) {
            FloatArray(n) { i -> log.baroAltM[i] }
        } else {
            FloatArray(n) { i ->
                val ga = log.gpsAltWgs84M[i]
                if (ga.isFinite()) ga.toFloat() else Float.NaN
            }
        }
        var minAlt: Float? = null
        var maxAlt: Float? = null
        var elevGain = 0f
        var elevLoss = 0f
        var anchorAlt: Float? = null
        for (i in 0 until n) {
            val a = altSource[i]
            if (!a.isFinite()) continue
            minAlt = minAlt?.let { minOf(it, a) } ?: a
            maxAlt = maxAlt?.let { maxOf(it, a) } ?: a
            val prev = anchorAlt
            if (prev == null) {
                anchorAlt = a
            } else {
                val diff = a - prev
                if (diff >= ALTITUDE_HYSTERESIS_M) {
                    elevGain += diff
                    anchorAlt = a
                } else if (diff <= -ALTITUDE_HYSTERESIS_M) {
                    elevLoss += -diff
                    anchorAlt = a
                }
            }
        }

        // 4. GNSS Track, Distance, Speed, Satellites & L5 lock
        val hasGnssUpdatedFlag = log.gnssUpdated.any { it }
        val track = ArrayList<GpsTrackPoint>(minOf(n, 2048))
        var lat0 = Double.NaN
        var lon0 = Double.NaN
        var cosLat0 = 1.0

        var prevTrackLat = Double.NaN
        var prevTrackLon = Double.NaN
        var prevDistLat = Double.NaN
        var prevDistLon = Double.NaN
        var totalDistanceM = 0.0

        var maxSpeedMps = 0f
        var maxSpeedRow = 0
        var movingSpeedSum = 0.0
        var movingSpeedCount = 0

        var satsSum = 0.0
        var satsCount = 0
        var l5TrueCount = 0
        var hAccSum = 0.0
        var hAccCount = 0

        for (i in 0 until n) {
            val spd = resolvedSpeed(log, i)
            if (spd.isFinite()) {
                if (spd > maxSpeedMps) {
                    maxSpeedMps = spd
                    maxSpeedRow = i
                }
                if (spd >= 0.5f) {
                    movingSpeedSum += spd
                    movingSpeedCount++
                }
            }

            val lat = log.gpsLatDeg[i]
            val lon = log.gpsLonDeg[i]
            val validCoord = lat.isFinite() && lon.isFinite() && (abs(lat) > 1e-6 || abs(lon) > 1e-6)
            if (!validCoord) continue

            val shouldEmitTrack = when {
                !prevTrackLat.isFinite() -> true
                hasGnssUpdatedFlag -> log.gnssUpdated[i]
                else -> lat != prevTrackLat || lon != prevTrackLon
            }
            if (!shouldEmitTrack) continue

            prevTrackLat = lat
            prevTrackLon = lon

            if (!lat0.isFinite()) {
                lat0 = lat
                lon0 = lon
                cosLat0 = cos(Math.toRadians(lat0))
            }

            val eastM = Math.toRadians(lon - lon0) * cosLat0 * EARTH_RADIUS_METERS
            val northM = Math.toRadians(lat - lat0) * EARTH_RADIUS_METERS
            val altM = when {
                log.gpsAltWgs84M[i].isFinite() -> log.gpsAltWgs84M[i].toFloat()
                log.baroAltM[i].isFinite() -> log.baroAltM[i]
                else -> Float.NaN
            }
            val hAcc = log.gpsHorizAccM[i]
            val sats = log.gpsSatsUsed[i]
            val hasL5 = log.gpsHasL5[i]

            if (hAcc.isFinite()) {
                hAccSum += hAcc
                hAccCount++
            }
            if (sats.isFinite()) {
                satsSum += sats
                satsCount++
            }
            if (hasL5) l5TrueCount++

            if (prevDistLat.isFinite()) {
                val segDist = haversineMeters(prevDistLat, prevDistLon, lat, lon)
                val accAcceptable = !hAcc.isFinite() || hAcc <= 50f
                val movingOrRealStep = segDist >= 0.75 || (spd.isFinite() && spd >= 0.35f)
                if (accAcceptable && movingOrRealStep) {
                    totalDistanceM += segDist
                    prevDistLat = lat
                    prevDistLon = lon
                }
            } else {
                prevDistLat = lat
                prevDistLon = lon
            }

            track.add(
                GpsTrackPoint(
                    rowIndex = i,
                    relTimeSec = t[i],
                    eastMeters = eastM,
                    northMeters = northM,
                    latDeg = lat,
                    lonDeg = lon,
                    speedMps = if (spd.isFinite()) spd else 0f,
                    altitudeM = altM,
                    horizAccM = hAcc,
                    hasL5 = hasL5,
                ),
            )
        }

        val avgMovingSpeedMps = if (movingSpeedCount > 0) (movingSpeedSum / movingSpeedCount).toFloat() else 0f
        val meanSatsUsed = if (satsCount > 0) (satsSum / satsCount).toFloat() else null
        val l5LockPct = if (track.isNotEmpty()) (l5TrueCount * 100f) / track.size else 0f
        val meanHorizAccM = if (hAccCount > 0) (hAccSum / hAccCount).toFloat() else null

        // 5. Horizontal G-Force Friction Scatter (prefer linear accel, fallback to total accel)
        val gScatter = buildGForceScatter(log)

        // 6. Auto-detected Peak & Anomaly Events
        val events = buildDetectedEvents(
            log = log,
            peakTotalG = peakTotalG,
            peakTotalGRow = peakTotalGRow,
            maxSpeedMps = maxSpeedMps,
            maxSpeedRow = maxSpeedRow,
            peakGyroDeg = peakGyroDeg,
            peakGyroRow = peakGyroRow,
            peakVarioAbs = peakVarioAbs,
            peakVarioSigned = peakVarioSigned,
            peakVarioRow = peakVarioRow,
            magInterferencePct = magInterferencePct,
            worstMagNorm = worstMagNorm,
            worstMagRow = worstMagRow,
            gapCount = gapCount,
            maxDtMs = maxDtMs,
            maxDtRow = maxDtRow,
        )

        val summary = LogSummaryStats(
            durationSec = durationSec,
            effectiveHz = effectiveHz,
            meanDtMs = meanDtMs,
            maxDtMs = maxDtMs,
            gapCount = gapCount,
            totalDistanceM = totalDistanceM,
            maxSpeedMps = maxSpeedMps,
            avgMovingSpeedMps = avgMovingSpeedMps,
            peakTotalG = peakTotalG,
            peakLinearAccelMps2 = peakLinAccel,
            peakGyroDegPerSec = peakGyroDeg,
            minAltM = minAlt,
            maxAltM = maxAlt,
            elevationGainM = elevGain,
            elevationLossM = elevLoss,
            minPressureHpa = minPress,
            maxPressureHpa = maxPress,
            meanMagNormUt = meanMagNormUt,
            magInterferencePct = magInterferencePct,
            gnssFixCount = track.size,
            meanSatsUsed = meanSatsUsed,
            l5LockPct = l5LockPct,
            meanHorizAccM = meanHorizAccM,
        )

        return LogAnalysisReport(
            log = log,
            summary = summary,
            gpsTrack = track,
            gForceScatter = gScatter,
            events = events,
        )
    }

    fun haversineMeters(
        lat1Deg: Double,
        lon1Deg: Double,
        lat2Deg: Double,
        lon2Deg: Double,
    ): Double {
        val lat1 = Math.toRadians(lat1Deg)
        val lat2 = Math.toRadians(lat2Deg)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(lon2Deg - lon1Deg)
        val sinHalfLat = sin(dLat * 0.5)
        val sinHalfLon = sin(dLon * 0.5)
        val a = sinHalfLat * sinHalfLat + cos(lat1) * cos(lat2) * sinHalfLon * sinHalfLon
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    fun computeChannelStats(
        values: FloatArray,
        startIdx: Int,
        endIdx: Int,
        label: String,
        unit: String,
        scale: Float = 1f,
    ): ChannelStats? {
        if (values.isEmpty()) return null
        val s = startIdx.coerceIn(0, values.lastIndex)
        val e = endIdx.coerceIn(s, values.lastIndex)

        var count = 0
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY
        var sum = 0.0
        var sumSq = 0.0

        for (i in s..e) {
            val raw = values[i]
            if (!raw.isFinite()) continue
            val v = raw * scale
            count++
            if (v < minV) minV = v
            if (v > maxV) maxV = v
            sum += v
            sumSq += v.toDouble() * v.toDouble()
        }
        if (count == 0) return null

        val mean = (sum / count).toFloat()
        val rms = sqrt(sumSq / count).toFloat()
        val variance = ((sumSq / count) - (sum / count) * (sum / count)).coerceAtLeast(0.0)
        val stdDev = sqrt(variance).toFloat()

        return ChannelStats(
            label = label,
            unit = unit,
            validCount = count,
            min = minV,
            mean = mean,
            max = maxV,
            rms = rms,
            stdDev = stdDev,
        )
    }

    /**
     * Peak-preserving min-max envelope downsampling over [startIdx, endIdx].
     * Emits up to 2 points per time bucket (min and max in chronological order) so transient
     * spikes are preserved accurately regardless of total row count.
     */
    fun downsampleMinMax(
        times: DoubleArray,
        values: FloatArray,
        startIdx: Int,
        endIdx: Int,
        maxBuckets: Int = 220,
        scale: Float = 1f,
    ): List<PlotPoint> {
        if (times.isEmpty() || values.isEmpty()) return emptyList()
        val s = startIdx.coerceIn(0, times.lastIndex)
        val e = endIdx.coerceIn(s, times.lastIndex)
        val spanCount = e - s + 1
        val tStart = times[s]
        val tEnd = times[e]
        val tSpan = (tEnd - tStart).takeIf { it > 1e-9 } ?: spanCount.toDouble()

        if (spanCount <= maxBuckets * 2) {
            val out = ArrayList<PlotPoint>(spanCount)
            for (i in s..e) {
                val raw = values[i]
                if (!raw.isFinite()) continue
                val xFrac = if (tEnd > tStart) ((times[i] - tStart) / tSpan).toFloat().coerceIn(0f, 1f)
                else if (spanCount > 1) (i - s).toFloat() / (spanCount - 1)
                else 0.5f
                out.add(PlotPoint(xFrac = xFrac, yValue = raw * scale))
            }
            return out
        }

        val buckets = maxBuckets.coerceAtLeast(16)
        val bucketMinVal = FloatArray(buckets) { Float.POSITIVE_INFINITY }
        val bucketMaxVal = FloatArray(buckets) { Float.NEGATIVE_INFINITY }
        val bucketMinIdx = IntArray(buckets) { -1 }
        val bucketMaxIdx = IntArray(buckets) { -1 }

        for (i in s..e) {
            val raw = values[i]
            if (!raw.isFinite()) continue
            val v = raw * scale
            val frac = if (tEnd > tStart) ((times[i] - tStart) / tSpan) else ((i - s).toDouble() / spanCount)
            val b = (frac * (buckets - 1)).toInt().coerceIn(0, buckets - 1)
            if (v < bucketMinVal[b]) {
                bucketMinVal[b] = v
                bucketMinIdx[b] = i
            }
            if (v > bucketMaxVal[b]) {
                bucketMaxVal[b] = v
                bucketMaxIdx[b] = i
            }
        }

        val out = ArrayList<PlotPoint>(buckets * 2)
        for (b in 0 until buckets) {
            val iMin = bucketMinIdx[b]
            val iMax = bucketMaxIdx[b]
            if (iMin < 0 || iMax < 0) continue

            fun toX(idx: Int): Float = if (tEnd > tStart) {
                ((times[idx] - tStart) / tSpan).toFloat().coerceIn(0f, 1f)
            } else {
                ((idx - s).toFloat() / (spanCount - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
            }

            if (iMin == iMax) {
                out.add(PlotPoint(toX(iMin), bucketMinVal[b]))
            } else if (iMin < iMax) {
                out.add(PlotPoint(toX(iMin), bucketMinVal[b]))
                out.add(PlotPoint(toX(iMax), bucketMaxVal[b]))
            } else {
                out.add(PlotPoint(toX(iMax), bucketMaxVal[b]))
                out.add(PlotPoint(toX(iMin), bucketMinVal[b]))
            }
        }
        return out
    }

    fun findNearestRowIndex(
        times: DoubleArray,
        targetTimeSec: Double,
        startIdx: Int,
        endIdx: Int,
    ): Int {
        if (times.isEmpty()) return 0
        var lo = startIdx.coerceIn(0, times.lastIndex)
        var hi = endIdx.coerceIn(lo, times.lastIndex)
        if (targetTimeSec <= times[lo]) return lo
        if (targetTimeSec >= times[hi]) return hi

        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val mt = times[mid]
            when {
                mt < targetTimeSec -> lo = mid + 1
                mt > targetTimeSec -> hi = mid - 1
                else -> return mid
            }
        }
        val dLo = abs(times[lo] - targetTimeSec)
        val dHi = abs(times[hi] - targetTimeSec)
        return if (dLo <= dHi) lo else hi
    }

    fun findNearestGpsPointIndex(
        track: List<GpsTrackPoint>,
        targetTimeSec: Double,
    ): Int? {
        if (track.isEmpty()) return null
        var lo = 0
        var hi = track.lastIndex
        if (targetTimeSec <= track[lo].relTimeSec) return lo
        if (targetTimeSec >= track[hi].relTimeSec) return hi

        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val mt = track[mid].relTimeSec
            when {
                mt < targetTimeSec -> lo = mid + 1
                mt > targetTimeSec -> hi = mid - 1
                else -> return mid
            }
        }
        val dLo = abs(track[lo].relTimeSec - targetTimeSec)
        val dHi = abs(track[hi].relTimeSec - targetTimeSec)
        return if (dLo <= dHi) lo else hi
    }

    private fun resolvedSpeed(log: ParsedTelemetryLog, i: Int): Float {
        val filt = log.gpsSpeedFilteredMps[i]
        return if (filt.isFinite()) filt else log.gpsSpeedRawMps[i]
    }

    private fun buildGForceScatter(log: ParsedTelemetryLog): List<GForceScatterPoint> {
        val n = log.rowCount
        if (n == 0) return emptyList()
        val useLinear = log.hasLinearAccel
        val sx = if (useLinear) log.linAccelX else log.accelX
        val sy = if (useLinear) log.linAccelY else log.accelY

        val step = maxOf(1, n / MAX_G_SCATTER_POINTS)
        val out = ArrayList<GForceScatterPoint>(minOf(n, MAX_G_SCATTER_POINTS))
        var i = 0
        while (i < n) {
            val x = sx[i]
            val y = sy[i]
            if (x.isFinite() && y.isFinite()) {
                out.add(
                    GForceScatterPoint(
                        rowIndex = i,
                        xG = x / OrientationMath.STANDARD_GRAVITY,
                        yG = y / OrientationMath.STANDARD_GRAVITY,
                    ),
                )
            }
            i += step
        }
        return out
    }

    private fun buildDetectedEvents(
        log: ParsedTelemetryLog,
        peakTotalG: Float,
        peakTotalGRow: Int,
        maxSpeedMps: Float,
        maxSpeedRow: Int,
        peakGyroDeg: Float,
        peakGyroRow: Int,
        peakVarioAbs: Float,
        peakVarioSigned: Float,
        peakVarioRow: Int,
        magInterferencePct: Float,
        worstMagNorm: Float,
        worstMagRow: Int,
        gapCount: Int,
        maxDtMs: Float,
        maxDtRow: Int,
    ): List<DetectedLogEvent> {
        val events = ArrayList<DetectedLogEvent>(6)
        val t = log.relTimeSec

        if (log.hasAccel && peakTotalG > 0f) {
            events.add(
                DetectedLogEvent(
                    title = "Peak Total G-Load",
                    detail = String.format(java.util.Locale.US, "%.2f g at t=%.2fs", peakTotalG, t[peakTotalGRow]),
                    rowIndex = peakTotalGRow,
                    relTimeSec = t[peakTotalGRow],
                    signalGroup = AnalysisSignalGroup.ACCEL,
                ),
            )
        }
        if (log.hasGpsSpeed && maxSpeedMps > 0f) {
            events.add(
                DetectedLogEvent(
                    title = "Peak Ground Speed",
                    detail = String.format(java.util.Locale.US, "%.2f m/s (%.1f km/h) at t=%.2fs", maxSpeedMps, maxSpeedMps * 3.6f, t[maxSpeedRow]),
                    rowIndex = maxSpeedRow,
                    relTimeSec = t[maxSpeedRow],
                    signalGroup = AnalysisSignalGroup.SPEED_ALT,
                ),
            )
        }
        if (log.hasGyro && peakGyroDeg > 0f) {
            events.add(
                DetectedLogEvent(
                    title = "Peak Angular Rate",
                    detail = String.format(java.util.Locale.US, "%.1f °/s at t=%.2fs", peakGyroDeg, t[peakGyroRow]),
                    rowIndex = peakGyroRow,
                    relTimeSec = t[peakGyroRow],
                    signalGroup = AnalysisSignalGroup.GYRO,
                ),
            )
        }
        if (log.hasBarometer && peakVarioAbs > 0.1f) {
            val dir = if (peakVarioSigned >= 0f) "Climb" else "Sink"
            events.add(
                DetectedLogEvent(
                    title = "Peak Vertical $dir",
                    detail = String.format(java.util.Locale.US, "%+.2f m/s at t=%.2fs", peakVarioSigned, t[peakVarioRow]),
                    rowIndex = peakVarioRow,
                    relTimeSec = t[peakVarioRow],
                    signalGroup = AnalysisSignalGroup.BARO_ENV,
                ),
            )
        }
        if (magInterferencePct > 0f) {
            events.add(
                DetectedLogEvent(
                    title = "Magnetic Anomaly",
                    detail = String.format(
                        java.util.Locale.US,
                        "%.1f%% outside 20–75 µT (worst %.1f µT at t=%.2fs)",
                        magInterferencePct,
                        worstMagNorm,
                        t[worstMagRow],
                    ),
                    rowIndex = worstMagRow,
                    relTimeSec = t[worstMagRow],
                    signalGroup = AnalysisSignalGroup.MAG,
                    isWarning = true,
                ),
            )
        }
        if (gapCount > 0) {
            events.add(
                DetectedLogEvent(
                    title = "Sampling Timing Gap",
                    detail = String.format(
                        java.util.Locale.US,
                        "%d gap(s) detected (max dt %.0f ms at t=%.2fs)",
                        gapCount,
                        maxDtMs,
                        t[maxDtRow],
                    ),
                    rowIndex = maxDtRow,
                    relTimeSec = t[maxDtRow],
                    signalGroup = log.firstAvailableGroup(),
                    isWarning = true,
                ),
            )
        }
        return events
    }
}
