package com.ninemroom.app.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import org.json.JSONObject
import java.util.Locale

data class ForegroundApp(
    val packageName: String,
    val id: String,
    val name: String,
    val category: String,
)

class ForegroundAppReader(private val context: Context) {
    private var lastApp: ForegroundApp? = null

    private val catalogMap: Map<String, ForegroundApp> by lazy {
        loadCatalog(context.applicationContext)
    }

    private val launcherPackage: String? by lazy {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
    }

    private fun isLauncher(packageName: String): Boolean {
        if (packageName == launcherPackage) return true
        val lower = packageName.lowercase(Locale.US)
        return lower.contains("launcher") ||
            lower == "com.android.launcher3" ||
            lower == "com.oplus.launcher" ||
            lower == "com.miui.home" ||
            lower == "com.bbk.launcher2" ||
            lower == "com.huawei.android.launcher" ||
            lower == "com.hihonor.android.launcher" ||
            lower == "com.sec.android.app.launcher"
    }

    fun hasPermission(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun current(): ForegroundApp? {
        if (!hasPermission()) return null
        val manager = context.getSystemService(UsageStatsManager::class.java)
        val end = System.currentTimeMillis()
        val events = manager.queryEvents(end - 60_000, end)
        val event = UsageEvents.Event()
        var packageName: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isForeground = event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
            if (isForeground) {
                packageName = event.packageName
            }
        }

        if (packageName == null) {
            packageName = lastApp?.packageName ?: latestUsedPackage(manager, end)
        }
        val name = packageName ?: return lastApp
        return resolve(name).also { lastApp = it }
    }

    private fun latestUsedPackage(manager: UsageStatsManager, end: Long): String? {
        return runCatching {
            manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                end - 24 * 60 * 60 * 1000,
                end,
            ).filter { it.lastTimeUsed > 0 }
                .maxByOrNull { it.lastTimeUsed }
                ?.packageName
        }.getOrNull()
    }

    fun resolvePackage(name: String): ForegroundApp = resolve(name)

    fun inferCategoryByName(appId: String, name: String): String {
        val byId = catalogMap[appId.lowercase(Locale.US)]
        if (byId != null && byId.category != "other") return byId.category
        return inferFromHeuristics(appId, name)
    }

    private fun resolve(name: String): ForegroundApp {
        if (isLauncher(name)) {
            return ForegroundApp(
                packageName = name,
                id = "desktop",
                name = "桌面",
                category = "other",
            )
        }

        // Layer 1: 跨端共享目录 shared/app-catalog/catalog.json + 内置核心映射（大小写无关）
        val mapped = catalogMap[name.lowercase(Locale.US)]
        if (mapped != null) {
            return mapped.copy(packageName = name)
        }

        val appInfo = runCatching {
            context.packageManager.getApplicationInfo(name, 0)
        }.getOrNull()

        val label = runCatching {
            if (appInfo != null) context.packageManager.getApplicationLabel(appInfo).toString() else "其他应用"
        }.getOrDefault("其他应用")

        // Layer 2: Android 系统原生 ApplicationInfo.category (API 26+)
        val systemCategory = inferFromSystemCategory(appInfo)

        // Layer 3: 包名 + 应用名称关键词启发式规则兜底
        val category = systemCategory ?: inferFromHeuristics(name, label)

        return ForegroundApp(
            packageName = name,
            id = "other",
            name = label,
            category = category,
        )
    }

    private fun inferFromSystemCategory(info: ApplicationInfo?): String? {
        if (info == null) return null
        return when (info.category) {
            ApplicationInfo.CATEGORY_GAME -> "game"
            ApplicationInfo.CATEGORY_AUDIO,
            ApplicationInfo.CATEGORY_VIDEO,
            ApplicationInfo.CATEGORY_IMAGE,
            -> "media"
            ApplicationInfo.CATEGORY_SOCIAL -> "social"
            ApplicationInfo.CATEGORY_NEWS -> "reading"
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> "writing"
            ApplicationInfo.CATEGORY_MAPS -> "life"
            else -> null
        }
    }

    private fun inferFromHeuristics(packageName: String, label: String): String {
        val text = "${packageName.lowercase(Locale.US)} ${label.lowercase(Locale.US)}"

        if (containsAny(
                text,
                "antigravity", "cursor", "claude", "chatgpt", "deepseek", "gemini", "doubao", "kimi",
                "yuanbao", "tongyi", "termux", "acode", "github", "gitlab", "ssh", "terminal", "code",
                "compiler", "python", "jupyter", "豆包", "元宝", "通义", "文心", "编程", "代码",
            )
        ) {
            return "coding"
        }

        if (containsAny(
                text,
                "browser", "chrome", "firefox", "edge", "brave", "opera", "vivaldi", "quark", "via",
                "浏览器", "夸克", "百度",
            )
        ) {
            return "browsing"
        }

        if (containsAny(
                text,
                "tmgp", "mihoyo", "hoyoverse", "hypergryph", "kurogame", "yostar", "nexon", "riotgames",
                "supercell", "minecraft", "roblox", "taptap", "game", "原神", "星穹", "绝区零", "鸣潮",
                "方舟", "王者", "和平精英", "游戏", "手游", "麻将", "棋牌",
            )
        ) {
            return "game"
        }

        if (containsAny(
                text,
                "wechat", "weixin", "tencent.mm", "mobileqq", "telegram", "discord", "weibo", "twitter",
                "reddit", "tieba", "coolapk", "douban", "whatsapp", "instagram", "facebook", "social",
                "forum", "chat", "微信", "qq", "微博", "贴吧", "酷安", "豆瓣", "米游社", "小黑盒", "nga",
                "社交", "社区", "论坛", "聊天",
            )
        ) {
            return "social"
        }

        if (containsAny(
                text,
                "music", "video", "player", "movie", "cinema", "live", "tv", "radio", "podcast", "fm",
                "bili", "douyin", "tiktok", "kuaishou", "xiaohongshu", "iqiyi", "youku", "spotify",
                "音乐", "视频", "直播", "影视", "电影", "播客", "听书", "电台", "相机", "相册", "图库",
                "抖音", "快手", "小红书", "哔哩", "b站", "爱奇艺", "优酷", "芒果",
            )
        ) {
            return "media"
        }

        if (containsAny(
                text,
                "zoom", "teams", "wemeet", "dingtalk", "feishu", "lark", "wework", "slack", "mail",
                "outlook", "gmail", "meeting", "腾讯会议", "钉钉", "飞书", "企业微信", "会议", "邮箱", "办公",
            )
        ) {
            return "meeting"
        }

        if (containsAny(
                text,
                "book", "read", "reader", "pdf", "epub", "kindle", "novel", "comic", "manga", "anki",
                "zotero", "dict", "duolingo", "study", "learn", "course", "mooc", "zhihu", "weread",
                "知乎", "阅读", "读书", "小说", "漫画", "词典", "单词", "学习", "题库", "背词", "网课", "百科",
            )
        ) {
            return "reading"
        }

        if (containsAny(
                text,
                "note", "memo", "wps", "office", "docs", "sheet", "slide", "notion", "obsidian",
                "markdown", "mind", "xmind", "draw", "edit", "write", "calendar", "todo", "task",
                "笔记", "便签", "备忘", "文档", "表格", "脑图", "写作", "日记", "待办", "剪辑", "修图", "剪映",
            )
        ) {
            return "writing"
        }

        if (containsAny(
                text,
                "alipay", "taobao", "idlefish", "jingdong", "pinduoduo", "meituan", "ele", "dianping",
                "amap", "baidumap", "didi", "ctrip", "cainiao", "bank", "wallet", "shop", "mall", "map",
                "支付宝", "淘宝", "闲鱼", "京东", "拼多多", "得物", "美团", "饿了么", "点评", "高德",
                "地图", "导航", "滴滴", "打车", "出行", "12306", "携程", "飞猪", "菜鸟", "顺丰", "快递",
                "银行", "钱包", "支付", "商城", "购物", "外卖", "公交", "地铁", "天气", "盒马", "瑞幸", "星巴克",
            )
        ) {
            return "life"
        }

        return "other"
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean =
        keywords.any { text.contains(it) }

    companion object {
        @Volatile
        private var cachedCatalog: Map<String, ForegroundApp>? = null

        private val coreFallback = mapOf(
            "com.tencent.mm" to ForegroundApp("com.tencent.mm", "wechat", "微信", "social"),
            "com.tencent.mobileqq" to ForegroundApp("com.tencent.mobileqq", "qq", "QQ", "social"),
            "com.tencent.tim" to ForegroundApp("com.tencent.tim", "tim", "TIM", "social"),
            "org.telegram.messenger" to ForegroundApp("org.telegram.messenger", "telegram", "Telegram", "social"),
            "com.discord" to ForegroundApp("com.discord", "discord", "Discord", "social"),
            "com.sina.weibo" to ForegroundApp("com.sina.weibo", "weibo", "微博", "social"),
            "tv.danmaku.bili" to ForegroundApp("tv.danmaku.bili", "bilibili", "哔哩哔哩", "media"),
            "com.ss.android.ugc.aweme" to ForegroundApp("com.ss.android.ugc.aweme", "douyin", "抖音", "media"),
            "com.xingin.xhs" to ForegroundApp("com.xingin.xhs", "xiaohongshu", "小红书", "media"),
            "com.netease.cloudmusic" to ForegroundApp("com.netease.cloudmusic", "cloudmusic", "网易云音乐", "media"),
            "com.tencent.qqmusic" to ForegroundApp("com.tencent.qqmusic", "qqmusic", "QQ 音乐", "media"),
            "com.zhihu.android" to ForegroundApp("com.zhihu.android", "zhihu", "知乎", "reading"),
            "com.tencent.weread" to ForegroundApp("com.tencent.weread", "weread", "微信读书", "reading"),
            "com.eg.android.alipaygphone" to ForegroundApp("com.eg.android.AlipayGphone", "alipay", "支付宝", "life"),
            "com.taobao.taobao" to ForegroundApp("com.taobao.taobao", "taobao", "淘宝", "life"),
            "com.jingdong.app.mall" to ForegroundApp("com.jingdong.app.mall", "jd", "京东", "life"),
            "com.xunmeng.pinduoduo" to ForegroundApp("com.xunmeng.pinduoduo", "pdd", "拼多多", "life"),
            "com.sankuai.meituan" to ForegroundApp("com.sankuai.meituan", "meituan", "美团", "life"),
            "com.autonavi.minimap" to ForegroundApp("com.autonavi.minimap", "amap", "高德地图", "life"),
            "com.android.chrome" to ForegroundApp("com.android.chrome", "chrome", "Chrome", "browsing"),
            "com.microsoft.emmx" to ForegroundApp("com.microsoft.emmx", "edge", "Microsoft Edge", "browsing"),
            "com.quark.browser" to ForegroundApp("com.quark.browser", "quark", "夸克", "browsing"),
        )

        private fun loadCatalog(context: Context): Map<String, ForegroundApp> {
            cachedCatalog?.let { return it }
            val parsed = HashMap<String, ForegroundApp>(coreFallback)
            runCatching {
                val raw = context.assets.open("catalog.json").bufferedReader().use { it.readText() }
                val apps = JSONObject(raw).optJSONArray("apps") ?: return@runCatching
                for (i in 0 until apps.length()) {
                    val obj = apps.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim().ifBlank { id }
                    val category = obj.optString("category").trim().ifBlank { "other" }
                    val aliases = obj.optJSONObject("aliases")?.optJSONArray("android") ?: continue
                    for (j in 0 until aliases.length()) {
                        val pkg = aliases.optString(j).trim()
                        if (pkg.isNotBlank()) {
                            parsed[pkg.lowercase(Locale.US)] = ForegroundApp(pkg, id, name, category)
                        }
                    }
                }
            }
            cachedCatalog = parsed
            return parsed
        }
    }
}
