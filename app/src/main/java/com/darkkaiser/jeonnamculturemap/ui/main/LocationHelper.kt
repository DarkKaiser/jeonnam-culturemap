package com.darkkaiser.jeonnamculturemap.ui.main

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 코루틴 취소에 안전하게 연동되는 현재 위치 단발 조회 헬퍼.
 * lastLocation 우선 조회 후 비어 있으면 getCurrentLocation으로 폴백하며,
 * 코루틴이 취소되면 진행 중인 GPS CancellationTokenSource도 함께 취소한다.
 */
@SuppressLint("MissingPermission")
suspend fun fetchCurrentLocationOrNull(context: Context): Location? {
    val fused = LocationServices.getFusedLocationProviderClient(context)
    val cached = fused.awaitLastLocationOrNull()
    if (cached != null) return cached
    currentCoroutineContext().ensureActive()
    return fused.awaitCurrentLocationOrNull()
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
private suspend fun FusedLocationProviderClient.awaitCurrentLocationOrNull(): Location? =
    suspendCancellableCoroutine { cont ->
        val tokenSource = CancellationTokenSource()
        cont.invokeOnCancellation { tokenSource.cancel() }
        getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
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
