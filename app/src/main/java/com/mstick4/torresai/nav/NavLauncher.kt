package com.mstick4.torresai.nav

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import com.mstick4.torresai.data.AppPrefs
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 내비게이션 실행 모듈: 티맵 · 카카오내비 · 네이버지도.
 *
 * 지원 스킴 (2026-12 기준 조사):
 *  - 티맵        : 검색  tmap://search?name={검색어}
 *                 길안내 tmap://route?referrer=com.skt.Tmap&goalname={이름}&goalx={경도}&goaly={위도}
 *  - 네이버지도   : 검색  nmap://search?query={검색어}&appname={패키지}
 *                 자동차 길찾기 nmap://route/car?dlat={위도}&dlng={경도}&dname={이름}&appname={패키지}
 *                 (직행 내비게이션 nmap://navigation?... 변형도 존재)
 *  - 카카오내비   : 공식 URL 스킴을 지원하지 않는다고 안내(2025)되어,
 *                 좌표가 있으면 kakaonavi-sdk://navigate?param={JSON} 시도 → 실패 시 geo: 대체.
 *                 검색어만 있으면 카카오내비 앱을 열어 준다.
 *
 * 즉, "검색어만"으로는 각 앱의 검색 결과 화면이 열리고, 목적지 "좌표(위도·경도)"가 있어야
 * 곧바로 경로 안내 화면을 띄울 수 있습니다. (나중에 휴대폰 → M-Stick 4 주소 전달 기능이
 * 좌표를 함께 넘겨주면 launchByCoords()를 그대로 호출하면 됩니다.)
 */
object NavLauncher {

    private const val TAG = "TorresNav"

    const val APP_TMAP = "tmap"
    const val APP_KAKAO = "kakao"
    const val APP_NAVER = "naver"

    private const val PKG_TMAP = "com.skt.tmap.ku"
    private const val PKG_TMAP_LEGACY = "com.skt.skaf.l001mtm091"
    private const val PKG_KAKAO = "com.locnall.KimGiSa"
    private const val PKG_NAVER = "com.nhn.android.nmap"
    private const val APP_NAME = "com.mstick4.torresai2"

    data class NavResult(val launched: Boolean, val message: String)

    fun labelOf(appKey: String): String = when (normalizeApp(appKey)) {
        APP_TMAP -> "티맵"
        APP_KAKAO -> "카카오내비"
        APP_NAVER -> "네이버지도"
        else -> "티맵"
    }

    /** "티맵", "카카오내비", "네이버지도" 같은 자유 텍스트를 내부 키로 정규화 */
    fun normalizeApp(raw: String?): String {
        val t = (raw ?: "").trim().lowercase().replace(" ", "")
        if (t.isEmpty()) return ""
        return when {
            t.contains("티맵") || t.contains("tmap") || t.contains("t맵") -> APP_TMAP
            t.contains("카카오") || t.contains("kakao") || t.contains("김기사") -> APP_KAKAO
            t.contains("네이버") || t.contains("naver") || t.contains("nmap") -> APP_NAVER
            else -> ""
        }
    }

    /** 발화에 앱 지정이 없으면 설정의 기본 내비 앱(기본값 티맵)을 사용 */
    fun resolveApp(context: Context, appPreference: String?): String {
        val fromParam = normalizeApp(appPreference)
        if (fromParam.isNotEmpty()) return fromParam
        val fromPrefs = normalizeApp(AppPrefs.get(context).defaultNavApp)
        return if (fromPrefs.isNotEmpty()) fromPrefs else APP_TMAP
    }

    /**
     * 검색어(목적지 이름/주소)로 내비 앱 호출.
     * - 티맵/네이버: 앱의 검색 결과 화면이 열림 (사용자가 결과를 눌러야 길안내 시작)
     * - 카카오내비: 검색어 자동 입력 스킴이 없어 앱만 열림
     * - 선택 앱이 없으면 설치된 다른 내비 앱 → geo: 기본 지도 검색 순으로 대체
     */
    fun launchByQuery(context: Context, query: String, appPreference: String? = null): NavResult {
        val q = query.trim()
        if (q.isEmpty()) return NavResult(false, "목적지가 비어 있습니다.")
        val app = resolveApp(context, appPreference)
        val appLabel = labelOf(app)

        val primary = queryIntent(app, q)
        if (primary != null && launchIntent(context, primary)) {
            return NavResult(true, "${appLabel}에서 '$q'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요.")
        }

        if (app == APP_KAKAO) {
            val pkg = firstInstalledPackage(context, listOf(PKG_KAKAO))
            if (pkg != null) {
                val open = context.packageManager.getLaunchIntentForPackage(pkg)
                if (open != null && launchIntent(context, open)) {
                    return NavResult(
                        true,
                        "카카오내비를 열었습니다. 검색창에서 '$q'을(를) 찾아 주세요. (카카오내비는 주소 자동 입력 URL 스킴을 공식 지원하지 않습니다)"
                    )
                }
            }
        }

        // 다른 설치된 내비 앱으로 대체 시도
        val other = tryQueryOnOtherApps(context, q, exclude = app)
        if (other != null) return other

        // 마지막: geo: 기본 지도 앱 검색
        val geo = launchGeoSearch(context, q)
        if (geo.launched) {
            return NavResult(true, "${geo.message} ($appLabel 앱 호출 실패로 기본 지도로 대체)")
        }
        return NavResult(false, "$appLabel 호출에 실패했고 지도 앱 검색도 실행하지 못했습니다.")
    }

    /**
     * 좌표(위도/경도)로 경로 안내 화면 열기.
     * 티맵 tmap://route, 네이버 nmap://route/car, 카카오 kakaonavi-sdk://navigate(param JSON) 시도.
     * 실패 시 geo: 위경도로 지도 앱 열기.
     */
    fun launchByCoords(
        context: Context,
        name: String,
        lat: Double,
        lon: Double,
        appPreference: String? = null
    ): NavResult {
        val app = resolveApp(context, appPreference)
        val appLabel = labelOf(app)
        val primary = coordsIntent(app, name, lat, lon)
        if (primary != null && launchIntent(context, primary)) {
            return NavResult(true, "${appLabel}로 '$name' 경로 안내를 실행했습니다.")
        }
        val geoUri = Uri.parse("geo:$lat,$lon?q=${Uri.encode("$lat,$lon($name)")}")
        if (launchIntent(context, Intent(Intent.ACTION_VIEW, geoUri))) {
            return NavResult(true, "기본 지도 앱으로 '$name' 위치를 열었습니다. ($appLabel 직접 경로 호출은 실패)")
        }
        return NavResult(false, "길안내를 실행하지 못했습니다. 지도 앱이 설치되어 있는지 확인해 주세요.")
    }

    /** 해당 내비 앱을 그냥 실행 (예: "티맵 켜줘") */
    fun openNavApp(context: Context, appPreference: String? = null): NavResult {
        val app = resolveApp(context, appPreference)
        val label = labelOf(app)
        val pkg = firstInstalledPackage(context, packagesFor(app))
            ?: return NavResult(false, "$label 앱이 설치되어 있지 않습니다.")
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return NavResult(false, "$label 앱을 열 수 없습니다.")
        return if (launchIntent(context, launch)) {
            NavResult(true, "$label 앱을 열었습니다.")
        } else {
            NavResult(false, "$label 앱을 열지 못했습니다.")
        }
    }

    // ---------- 내부 구현 ----------

    private fun queryIntent(app: String, q: String): Intent? {
        val encoded = Uri.encode(q)
        return when (app) {
            APP_TMAP -> Intent(Intent.ACTION_VIEW, Uri.parse("tmap://search?name=$encoded"))
                .setPackage(PKG_TMAP)
            APP_NAVER -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse("nmap://search?query=$encoded&appname=$APP_NAME")
            ).setPackage(PKG_NAVER).addCategory(Intent.CATEGORY_BROWSABLE)
            else -> null // 카카오내비는 검색어 전달 스킴 없음
        }
    }

    private fun coordsIntent(app: String, name: String, lat: Double, lon: Double): Intent? {
        val encodedName = Uri.encode(name)
        return when (app) {
            APP_TMAP -> {
                // Android 티맵 형식: x=경도, y=위도
                val uri = Uri.parse("tmap://route?referrer=com.skt.Tmap&goalname=$encodedName&goalx=$lon&goaly=$lat")
                Intent(Intent.ACTION_VIEW, uri).setPackage(PKG_TMAP)
            }
            APP_NAVER -> {
                val uri = Uri.parse("nmap://route/car?dlat=$lat&dlng=$lon&dname=$encodedName&appname=$APP_NAME")
                Intent(Intent.ACTION_VIEW, uri).setPackage(PKG_NAVER).addCategory(Intent.CATEGORY_BROWSABLE)
            }
            APP_KAKAO -> buildKakaoNaviIntent(name, lat, lon)
            else -> null
        }
    }

    private fun buildKakaoNaviIntent(name: String, lat: Double, lon: Double): Intent {
        val param = JSONObject().apply {
            put(
                "destination",
                JSONObject().apply {
                    put("name", name)
                    put("x", lon)
                    put("y", lat)
                }
            )
            put(
                "option",
                JSONObject().apply {
                    put("coord_type", "wgs84")
                }
            )
        }.toString()
        val encoded = URLEncoder.encode(param, "UTF-8")
        return Intent(Intent.ACTION_VIEW, Uri.parse("kakaonavi-sdk://navigate?param=$encoded"))
            .setPackage(PKG_KAKAO)
    }

    private fun tryQueryOnOtherApps(context: Context, q: String, exclude: String): NavResult? {
        for (app in listOf(APP_TMAP, APP_NAVER)) {
            if (app == exclude) continue
            val intent = queryIntent(app, q) ?: continue
            if (launchIntent(context, intent)) {
                return NavResult(
                    true,
                    "${labelOf(app)}에서 '$q'을(를) 검색했습니다. 결과에서 목적지를 눌러 길안내를 시작하세요."
                )
            }
        }
        return null
    }

    private fun launchGeoSearch(context: Context, query: String): NavResult {
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        return if (launchIntent(context, Intent(Intent.ACTION_VIEW, uri))) {
            NavResult(true, "기본 지도 앱에서 '$query'을(를) 검색했습니다.")
        } else {
            NavResult(false, "'$query' 검색을 실행할 지도 앱을 찾지 못했습니다.")
        }
    }

    private fun launchIntent(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (t: ActivityNotFoundException) {
            Log.w(TAG, "내비 인텐트 처리 실패: ${intent.data}", t)
            false
        } catch (t: Throwable) {
            Log.w(TAG, "내비 인텐트 오류: ${intent.data}", t)
            false
        }
    }

    private fun packagesFor(app: String): List<String> = when (app) {
        APP_TMAP -> listOf(PKG_TMAP, PKG_TMAP_LEGACY)
        APP_KAKAO -> listOf(PKG_KAKAO)
        APP_NAVER -> listOf(PKG_NAVER)
        else -> emptyList()
    }

    private fun firstInstalledPackage(context: Context, packages: List<String>): String? {
        val pm = context.packageManager
        for (pkg in packages) {
            try {
                pm.getPackageInfo(pkg, 0)
                return pkg
            } catch (t: PackageManager.NameNotFoundException) {
                // 다음 후보 확인
            }
        }
        return null
    }
}
