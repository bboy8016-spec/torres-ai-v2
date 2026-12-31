package com.mstick4.torresai.local

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.mstick4.torresai.util.TextUtil

/**
 * 한국어 앱 별칭 → 패키지/런처 인텐트 실행기.
 * 내장 레지스트리 + 기기에 설치된 앱 라벨 동적 조회를 함께 사용합니다.
 */
object AppLauncher {

    data class AppAlias(
        val name: String,
        val aliases: List<String>,
        val packageName: String = "",
        val action: String = ""
    )

    val builtInApps: List<AppAlias> = listOf(
        AppAlias(
            "카카오내비",
            listOf("카카오내비", "카카오네비", "카카오내비게이션", "카카오네비게이션", "카카오내비앱"),
            "com.locnall.KimGiSa"
        ),
        AppAlias("티맵", listOf("티맵", "t맵", "tmap", "티맵내비", "티맵앱"), "com.skt.tmap.ku"),
        AppAlias("네이버지도", listOf("네이버지도", "네이버맵", "네이버지도앱"), "com.nhn.android.nmap"),
        AppAlias("유튜브 뮤직", listOf("유튜브뮤직", "유튜브뮤직앱"), "com.google.android.apps.youtube.music"),
        AppAlias("유튜브", listOf("유튜브", "youtube", "유튜브앱"), "com.google.android.youtube"),
        AppAlias("멜론", listOf("멜론", "멜론앱", "melon"), "com.iloen.melon"),
        AppAlias(
            "설정",
            listOf("설정", "세팅", "환경설정", "폰설정", "안드로이드설정", "시스템설정"),
            action = Settings.ACTION_SETTINGS
        )
    )

    /** 긴 별칭 우선 정렬 (예: "유튜브 뮤직" > "유튜브") */
    fun allAliasesSorted(): List<String> =
        builtInApps
            .flatMap { it.aliases }
            .map { TextUtil.compact(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }

    fun findByAliasInText(compactText: String): AppAlias? {
        val entries = builtInApps
            .flatMap { app -> app.aliases.map { TextUtil.compact(it) to app } }
            .sortedByDescending { it.first.length }
        return entries.firstOrNull { compactText.contains(it.first) }?.second
    }

    fun findByAliasText(query: String): AppAlias? {
        val q = TextUtil.compact(query)
        if (q.isEmpty()) return null
        val entries = builtInApps
            .flatMap { app -> app.aliases.map { TextUtil.compact(it) to app } }
            .sortedByDescending { it.first.length }
        return entries.firstOrNull { it.first == q || q.contains(it.first) || it.first.contains(q) }?.second
    }

    fun launchApp(context: Context, app: AppAlias): Boolean {
        return try {
            val intent: Intent = if (app.action.isNotEmpty()) {
                Intent(app.action)
            } else {
                context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return false
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** target: 앱 이름("카카오내비") 또는 패키지명("com.locnall.KimGiSa") */
    fun launchByTarget(context: Context, rawTarget: String): Pair<Boolean, String> {
        val target = rawTarget.trim()
        if (target.isEmpty()) return Pair(false, "실행할 앱 이름이 없습니다.")

        val pm = context.packageManager
        if (target.contains('.')) {
            val byPkg = pm.getLaunchIntentForPackage(target)
            if (byPkg != null) {
                return try {
                    byPkg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(byPkg)
                    Pair(true, "$target 앱을 실행했습니다.")
                } catch (t: Throwable) {
                    Pair(false, "$target 앱을 실행하지 못했습니다.")
                }
            }
        }

        val builtIn = findByAliasText(target)
        if (builtIn != null) {
            val ok = launchApp(context, builtIn)
            return if (ok) {
                Pair(true, "${builtIn.name}을(를) 실행했습니다.")
            } else {
                Pair(false, "${builtIn.name} 앱이 설치되어 있지 않거나 실행할 수 없습니다.")
            }
        }

        // 기기에 설치된 앱 라벨 동적 조회 (예: "카카오톡 열어줘", "배달의민족 틀어줘")
        val q = TextUtil.compact(target)
        if (q.isEmpty()) return Pair(false, "'$target' 앱을 찾지 못했습니다.")
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())
        for (ri in resolved) {
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault("")
            val pkg = ri.activityInfo?.packageName ?: continue
            val compactLabel = TextUtil.compact(label)
            if (compactLabel.length >= 2 &&
                (compactLabel == q || compactLabel.contains(q) || q.contains(compactLabel))
            ) {
                val intent = pm.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    return try {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                        Pair(true, "$label 앱을 실행했습니다.")
                    } catch (t: Throwable) {
                        Pair(false, "$label 앱을 실행하지 못했습니다.")
                    }
                }
            }
        }
        return Pair(false, "'$target' 앱을 찾지 못했습니다.")
    }
}
