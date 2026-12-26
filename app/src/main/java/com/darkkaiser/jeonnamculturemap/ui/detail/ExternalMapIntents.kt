package com.darkkaiser.jeonnamculturemap.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode

object ExternalMapIntents {
    private const val NAVER_MAP_PACKAGE = "com.nhn.android.nmap"
    private const val KAKAO_MAP_PACKAGE = "net.daum.android.map"

    fun copyAddress(
        context: Context,
        address: String,
        onCopiedFeedback: ((String) -> Unit)? = null,
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("사용처 주소", address))
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            if (onCopiedFeedback != null) {
                onCopiedFeedback("주소가 복사되었습니다.")
            } else {
                Toast.makeText(context, "주소가 복사되었습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun dialPhone(
        context: Context,
        phone: String,
        onError: ((String) -> Unit)? = null,
    ) {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}"))
        runCatching { context.startActivity(intent) }
            .onFailure { notifyError(context, "전화 앱을 열 수 없습니다.", onError) }
    }

    internal fun isAllowedWebUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        return parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()
    }

    fun openWebUrl(
        context: Context,
        url: String,
        onError: ((String) -> Unit)? = null,
    ) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        if (!isAllowedWebUrl(trimmed)) {
            notifyError(context, "안전하지 않은 웹 주소 형식입니다.", onError)
            return
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)))
        }.onFailure {
            notifyError(context, "페이지를 열 수 있는 브라우저 앱이 없습니다.", onError)
        }
    }

    fun isNaverMapInstalled(context: Context): Boolean = isPackageInstalled(context, NAVER_MAP_PACKAGE)
    fun isKakaoMapInstalled(context: Context): Boolean = isPackageInstalled(context, KAKAO_MAP_PACKAGE)

    private fun isPackageInstalled(context: Context, packageName: String): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)

    fun openDirectionsWithPreference(
        context: Context,
        store: Store,
        preference: ExternalMapPreference,
        travelMode: TravelMode = TravelMode.CAR,
        onError: ((String) -> Unit)? = null,
    ) {
        when (preference) {
            ExternalMapPreference.KAKAO -> openKakaoDirections(context, store, travelMode, onError)
            ExternalMapPreference.NAVER -> openNaverDirections(context, store, travelMode, onError)
            ExternalMapPreference.BOTH -> {
                if (isKakaoMapInstalled(context)) {
                    openKakaoDirections(context, store, travelMode, onError)
                } else {
                    openNaverDirections(context, store, travelMode, onError)
                }
            }
        }
    }

    fun openNaverDirections(
        context: Context,
        store: Store,
        travelMode: TravelMode = TravelMode.CAR,
        onError: ((String) -> Unit)? = null,
    ) {
        val lat = store.latitude ?: return
        val lng = store.longitude ?: return
        val encodedName = Uri.encode(store.name)
        val appUri = Uri.parse(
            "nmap://route/${travelMode.naverPath}?dlat=$lat&dlng=$lng&dname=$encodedName&appname=${context.packageName}",
        )
        val webUri = Uri.parse("https://map.naver.com/p/search/$encodedName")
        launchWithFallback(context, appUri, webUri, onError)
    }

    fun openKakaoDirections(
        context: Context,
        store: Store,
        travelMode: TravelMode = TravelMode.CAR,
        onError: ((String) -> Unit)? = null,
    ) {
        val lat = store.latitude ?: return
        val lng = store.longitude ?: return
        val safeName = store.name.replace(",", " ").replace(Regex("\\s+"), " ").trim()
        val encodedName = Uri.encode(safeName)
        val appUri = Uri.parse("kakaomap://route?ep=$lat,$lng&by=${travelMode.kakaoBy}")
        val webUri = Uri.parse("https://map.kakao.com/link/to/$encodedName,$lat,$lng")
        launchWithFallback(context, appUri, webUri, onError)
    }

    fun openKakaoPlaceSearch(
        context: Context,
        store: Store,
        onError: ((String) -> Unit)? = null,
    ) {
        val keyword = Uri.encode("${store.sigungu} ${store.name}")
        launchWithFallback(
            context,
            Uri.parse("kakaomap://search?q=$keyword"),
            Uri.parse("https://map.kakao.com/link/search/$keyword"),
            onError,
        )
    }

    fun openNaverPlaceSearch(
        context: Context,
        store: Store,
        onError: ((String) -> Unit)? = null,
    ) {
        val keyword = Uri.encode("${store.sigungu} ${store.name}")
        launchWithFallback(
            context,
            Uri.parse("nmap://search?query=$keyword&appname=${context.packageName}"),
            Uri.parse("https://map.naver.com/p/search/$keyword"),
            onError,
        )
    }

    fun shareStore(
        context: Context,
        store: Store,
        onError: ((String) -> Unit)? = null,
    ) {
        val mapLink = if (store.latitude != null && store.longitude != null) {
            val safeName = store.name.replace(",", " ").trim()
            "https://map.kakao.com/link/map/${Uri.encode(safeName)},${store.latitude},${store.longitude}"
        } else {
            "https://map.kakao.com/link/search/${Uri.encode("${store.sigungu} ${store.name}")}"
        }
        val shareText = buildString {
            appendLine("[전남청년 문화복지카드 사용처]")
            appendLine("상호명: ${store.name}")
            appendLine("업종: ${store.category.displayName}" + if (store.rawCategory.isNotBlank()) " (${store.rawCategory})" else "")
            appendLine("지원 카드사: ${store.cardBadgeLabel}")
            appendLine("주소: ${store.address.ifBlank { store.sigungu }}")
            if (!store.phone.isNullOrBlank()) appendLine("전화: ${store.phone}")
            append("지도 보기: $mapLink")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, store.name)
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "사용처 정보 공유")) }
            .onFailure { notifyError(context, "공유할 수 있는 앱을 찾지 못했습니다.", onError) }
    }

    private fun launchWithFallback(
        context: Context,
        primaryUri: Uri,
        fallbackWebUri: Uri,
        onError: ((String) -> Unit)? = null,
    ) {
        val appIntent = Intent(Intent.ACTION_VIEW, primaryUri)
        if (appIntent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(appIntent) }
                .onFailure { openWebUrl(context, fallbackWebUri.toString(), onError) }
        } else {
            openWebUrl(context, fallbackWebUri.toString(), onError)
        }
    }

    private fun notifyError(
        context: Context,
        message: String,
        onError: ((String) -> Unit)?,
    ) {
        if (onError != null) {
            onError(message)
        } else {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
