using System.Text.Json;

namespace NineMRoom.Client.Core;

public sealed record AppMatch(string Id, string Name, string Category);

public sealed class AppCatalog
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNameCaseInsensitive = true
    };

    private readonly Dictionary<string, AppMatch> _aliases = new(StringComparer.OrdinalIgnoreCase);
    private readonly Dictionary<string, string> _displayNames = new(StringComparer.OrdinalIgnoreCase);

    public int Count { get; private set; }

    public static AppCatalog Load(string path)
    {
        var catalog = new AppCatalog();
        if (!File.Exists(path))
        {
            return catalog;
        }

        var file = JsonSerializer.Deserialize<CatalogFile>(File.ReadAllText(path), JsonOptions);
        if (file is null)
        {
            return catalog;
        }

        foreach (var app in file.Apps)
        {
            var match = new AppMatch(app.Id, app.Name, string.IsNullOrWhiteSpace(app.Category) ? "other" : app.Category);
            catalog._displayNames[app.Id] = app.Name;
            foreach (var alias in app.Aliases.Windows.Concat(app.Aliases.Android))
            {
                if (!string.IsNullOrWhiteSpace(alias))
                {
                    catalog._aliases[alias] = match;
                }
            }

            catalog.Count++;
        }

        return catalog;
    }

    public string DisplayName(string appId) =>
        _displayNames.TryGetValue(appId, out var name) ? name : appId;

    public AppMatch Match(string processName, string executablePath = "")
    {
        var key = processName.Trim();
        if (_aliases.TryGetValue(key, out var match))
        {
            return match;
        }

        if (!key.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) && _aliases.TryGetValue(key + ".exe", out match))
        {
            return match;
        }

        var inferred = InferCategory(key, executablePath);
        return new AppMatch(key.ToLowerInvariant(), key, inferred);
    }

    public static string InferCategory(string identifier, string executablePath = "")
    {
        var id = (identifier ?? string.Empty).Trim().ToLowerInvariant();
        var path = (executablePath ?? string.Empty).Trim().ToLowerInvariant().Replace('/', '\\');

        if (id is "unknown" or "protected" or "applicationframehost" or "explorer" or "shellexperiencehost" or "searchhost")
        {
            return "other";
        }

        // 1. 先按安装路径强特征识别（Steam/Epic/WeGame 游戏库、JetBrains/IDE 目录等）
        if (path.Length > 0)
        {
            if (ContainsAny(path,
                @"\steamapps\common\", @"\epic games\", @"\wegameapps\", @"\riot games\",
                @"\mihoyo\", @"\hoyoverse\", @"\ubisoft\", @"\battle.net\", @"\ea games\", @"\gog galaxy\games\"))
            {
                return "game";
            }

            if (ContainsAny(path,
                @"\jetbrains\", @"\microsoft visual studio\", @"\antigravity\", @"\cursor\",
                @"\windsurf\", @"\trae\", @"\android studio\", @"\docker\", @"\git\", @"\vscode\"))
            {
                return "coding";
            }

            if (ContainsAny(path, @"\microsoft office\", @"\wps office\", @"\kingsoft\wps", @"\adobe\"))
            {
                return "writing";
            }
        }

        // 2. 按进程名/包名/显示名关键词启发式兜底
        var combined = $"{id} {Path.GetFileNameWithoutExtension(path)}";

        if (ContainsAny(combined,
            "antigravity", "vscode", "cursor", "windsurf", "trae", "zed", "claude", "copilot", "deepseek",
            "studio", "rider", "idea", "pycharm", "webstorm", "clion", "goland", "datagrip", "phpstorm",
            "devenv", "sublime", "neovim", "nvim", "terminal", "powershell", "pwsh", "git", "bash", "zsh",
            "xshell", "finalshell", "mobaxterm", "putty", "tabby", "wezterm", "warp", "postman", "apifox",
            "insomnia", "docker", "navicat", "dbeaver", "wireshark", "fiddler", "reqable", "matlab",
            "unity", "unreal", "godot", "python", "node", "dotnet", "gradle", "cmake", "compiler", "ide"))
        {
            return "coding";
        }

        if (ContainsAny(combined,
            "browser", "chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "quark", "ucmobile", "safari"))
        {
            return "browsing";
        }

        if (ContainsAny(combined,
            "-win64-shipping", "-win32-shipping", "game", "steam", "epicgames", "wegame", "battlenet",
            "genshin", "yuanshen", "starrail", "zenless", "wuthering", "arknights", "minecraft", "roblox",
            "valorant", "league", "dota", "csgo", "cs2", "mahjong", "majsoul", "eldenring", "cyberpunk", "osu"))
        {
            return "game";
        }

        if (ContainsAny(combined,
            "music", "player", "video", "movie", "cinema", "live", "radio", "podcast", "spotify", "bili",
            "youtube", "douyin", "tiktok", "kuaishou", "xiaohongshu", "iqiyi", "youku", "netflix", "twitch",
            "vlc", "mpv", "potplayer", "kugou", "kuwo", "ximalaya", "foobar", "aimp"))
        {
            return "media";
        }

        if (ContainsAny(combined,
            "wechat", "weixin", "qq", "telegram", "discord", "weibo", "twitter", "reddit", "tieba",
            "whatsapp", "line", "instagram", "facebook", "messenger", "coolapk", "douban", "miyoushe",
            "heybox", "nga", "chat", "social", "forum"))
        {
            return "social";
        }

        if (ContainsAny(combined,
            "zoom", "teams", "wemeet", "dingtalk", "feishu", "lark", "wxwork", "wework", "slack",
            "webex", "classin", "outlook", "thunderbird", "mail", "meeting"))
        {
            return "meeting";
        }

        if (ContainsAny(combined,
            "pdf", "epub", "book", "read", "kindle", "sumatra", "acrobat", "foxit", "caj", "calibre",
            "zotero", "anki", "weread", "zhihu", "qidian", "dict", "eudic", "youdao", "duolingo", "learn", "study"))
        {
            return "reading";
        }

        if (ContainsAny(combined,
            "word", "excel", "powerpnt", "wps", "office", "onenote", "obsidian", "notion", "typora",
            "logseq", "yuque", "xmind", "mindmaster", "draw.io", "texstudio", "latex", "figma", "blender",
            "photoshop", "premiere", "afterfx", "jianying", "note", "memo", "write", "editor", "markdown"))
        {
            return "writing";
        }

        if (ContainsAny(combined,
            "alipay", "taobao", "idlefish", "jingdong", "pinduoduo", "meituan", "eleme", "dianping",
            "amap", "baidumap", "didi", "12306", "ctrip", "cainiao", "bank", "wallet", "shop", "mall"))
        {
            return "life";
        }

        return "other";
    }

    private static bool ContainsAny(string text, params string[] keywords)
    {
        foreach (var kw in keywords)
        {
            if (text.Contains(kw, StringComparison.Ordinal))
            {
                return true;
            }
        }

        return false;
    }

    private sealed class CatalogFile
    {
        public int Version { get; set; }
        public List<AppFile> Apps { get; set; } = new();
    }

    private sealed class AppFile
    {
        public string Id { get; set; } = string.Empty;
        public string Name { get; set; } = string.Empty;
        public string Category { get; set; } = "other";
        public AliasFile Aliases { get; set; } = new();
    }

    private sealed class AliasFile
    {
        public string[] Windows { get; set; } = Array.Empty<string>();
        public string[] Android { get; set; } = Array.Empty<string>();
    }
}
