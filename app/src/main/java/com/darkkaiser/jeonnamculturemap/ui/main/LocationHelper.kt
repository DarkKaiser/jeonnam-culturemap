package com.darkkaiser.jeonnamculturemap.ui.main

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.SystemClock
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val SILENT_CACHE_MAX_AGE_MS = 5L * 60L * 1000L
private const val FALLBACK_CACHE_MAX_AGE_MS = 15L * 60L * 1000L
private const val HIGH_ACCURACY_TIMEOUT_MS = 6_000L
private const val BALANCED_ACCURACY_TIMEOUT_MS = 4_000L
private const val SILENT_FETCH_TIMEOUT_MS = 6_000L

/**
 * 코루틴 취소에 안전하게 연동되는 현재 위치 단발 조회 헬퍼.
 * - `forceFresh = false`(자동 조용한 조회): 5분 이내 캐시가 있으면 즉시 반환하고, 만료됐으면 균형 정밀도로 조회한다.
 * - `forceFresh = true`(사용자 명시적 요청): 고정밀도 GPS 조회를 타임아웃 내 시도한 뒤 실내/신호 약함 시 균형 정밀도 및 최근 캐시로 폴백한다.
 */
@SuppressLint("MissingPermission")
suspend fun fetchCurrentLocationOrNull(
    context: Context,
    forceFresh: Boolean = false,
): Location? {
    val fused = LocationServices.getFusedLocationProviderClient(context.applicationContext)
    val cached = safeLocationCall { fused.awaitLastLocationOrNull() }
    if (!forceFresh && cached != null && isLocationFresh(cached, SILENT_CACHE_MAX_AGE_MS)) {
        return cached
    }

    currentCoroutineContext().ensureActive()
    val fresh = if (forceFresh) {
        withTimeoutOrNull(HIGH_ACCURACY_TIMEOUT_MS) {
            safeLocationCall { fused.awaitCurrentLocationOrNull(Priority.PRIORITY_HIGH_ACCURACY) }
        } ?: run {
            currentCoroutineContext().ensureActive()
            withTimeoutOrNull(BALANCED_ACCURACY_TIMEOUT_MS) {
                safeLocationCall { fused.awaitCurrentLocationOrNull(Priority.PRIORITY_BALANCED_POWER_ACCURACY) }
            }
        }
    } else {
        withTimeoutOrNull(SILENT_FETCH_TIMEOUT_MS) {
            safeLocationCall { fused.awaitCurrentLocationOrNull(Priority.PRIORITY_BALANCED_POWER_ACCURACY) }
        }
    }

    if (fresh != null) return fresh
    return cached?.takeIf { isLocationFresh(it, FALLBACK_CACHE_MAX_AGE_MS) }
}

private inline fun safeLocationCall(block: () -> Location?): Location? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: SecurityException) {
    null
} catch (_: Exception) {
    null
}

private fun isLocationFresh(
    location: Location,
    maxAgeMillis: Long,
): Boolean = isLocationFresh(
    elapsedRealtimeNanos = location.elapsedRealtimeNanos,
    timeMillis = location.time,
    maxAgeMillis = maxAgeMillis,
    nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
    nowWallMillis = System.currentTimeMillis(),
)

internal fun isLocationFresh(
    elapsedRealtimeNanos: Long,
    timeMillis: Long,
    maxAgeMillis: Long,
    nowElapsedNanos: Long,
    nowWallMillis: Long,
): Boolean {
    if (maxAgeMillis < 0L) return false
    if (elapsedRealtimeNanos > 0L && nowElapsedNanos > 0L) {
        val ageNanos = nowElapsedNanos - elapsedRealtimeNanos
        return ageNanos in 0L..(maxAgeMillis * 1_000_000L)
    }
    if (timeMillis > 0L && nowWallMillis > 0L) {
        val ageMillis = nowWallMillis - timeMillis
        return ageMillis in 0L..maxAgeMillis
    }
    return false
}

@SuppressLint("MissingPermission")
private suspend fun FusedLocationProviderClient.awaitLastLocationOrNull(): Location? =
    suspendCancellableCoroutine { cont ->
        lastLocation
            .addOnSuccessListener { loc ->
                if (cont.isActive) cont.resume(loc)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
            .addOnCanceledListener {
                if (cont.isActive) cont.resume(null)
            }
    }

@SuppressLint("MissingPermission")
private suspend fun FusedLocationProviderClient.awaitCurrentLocationOrNull(
    priority: Int,
): Location? =
    suspendCancellableCoroutine { cont ->
        val tokenSource = CancellationTokenSource()
        cont.invokeOnCancellation { tokenSource.cancel() }
        getCurrentLocation(priority, tokenSource.token)
            .addOnSuccessListener { loc ->
                if (cont.isActive) cont.resume(loc)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
            .addOnCanceledListener {
                if (cont.isActive) cont.resume(null)
            }
    }
