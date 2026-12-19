using System.Windows;
using System.Windows.Media;
using MaterialDesignThemes.Wpf;
using Microsoft.Win32;
using MediaColor = System.Windows.Media.Color;
using WpfApplication = System.Windows.Application;

namespace NineMRoom.Client.App;

public static class ThemeService
{
    public const string ModeSystem = "system";
    public const string ModeLight = "light";
    public const string ModeDark = "dark";

    private static readonly Uri DarkTokensUri = new("pack://application:,,,/Themes/Tokens.xaml", UriKind.Absolute);
    private static readonly Uri LightTokensUri = new("pack://application:,,,/Themes/TokensLight.xaml", UriKind.Absolute);

    private static ResourceDictionary? _tokenDictionary;

    public static bool IsCurrentLight { get; private set; }

    public static string NormalizeMode(string? mode) => mode?.Trim().ToLowerInvariant() switch
    {
        ModeLight => ModeLight,
        ModeDark => ModeDark,
        _ => ModeSystem,
    };

    public static bool IsSystemLight()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            if (key?.GetValue("AppsUseLightTheme") is int value)
            {
                return value != 0;
            }
        }
        catch
        {
        }

        return false;
    }

    public static bool IsLight(string? themeMode) => NormalizeMode(themeMode) switch
    {
        ModeLight => true,
        ModeDark => false,
        _ => IsSystemLight(),
    };

    public static void Apply(string? themeMode)
    {
        var dictionaries = WpfApplication.Current.Resources.MergedDictionaries;
        if (_tokenDictionary is null)
        {
            _tokenDictionary = new ResourceDictionary { Source = DarkTokensUri };
            // BAML-loaded SolidColorBrushes are frozen; replace them with mutable instances
            // before M3 styles and views resolve them so in-place Color updates repaint live.
            var keys = _tokenDictionary.Keys.Cast<object>().ToList();
            foreach (var key in keys)
            {
                if (key is string s && s.StartsWith("Brush", StringComparison.Ordinal)
                    && _tokenDictionary[key] is SolidColorBrush b && b.IsFrozen)
                {
                    _tokenDictionary[key] = new SolidColorBrush(b.Color);
                }
            }

            dictionaries.Add(_tokenDictionary);
            dictionaries.Add(new ResourceDictionary
            {
                Source = new Uri("pack://application:,,,/Themes/M3.xaml", UriKind.Absolute)
            });
        }

        ApplyLive(themeMode);
    }

    public static void ApplyLive(string? themeMode)
    {
        var light = IsLight(themeMode);
        IsCurrentLight = light;

        NativeTheme.SetDarkMenus(!light);
        if (WpfApplication.Current is not null)
        {
            foreach (Window win in WpfApplication.Current.Windows)
            {
                WindowBackdrop.SetDarkMode(win, !light);
            }
        }

        try
        {
            var palette = new PaletteHelper();
            var current = palette.GetTheme();
            current.SetBaseTheme(light ? BaseTheme.Light : BaseTheme.Dark);
            palette.SetTheme(current);
        }
        catch (Exception ex)
        {
            LogService.Write($"theme palette update failed: {ex.Message}");
        }

        if (_tokenDictionary is null)
        {
            return;
        }

        var source = new ResourceDictionary { Source = light ? LightTokensUri : DarkTokensUri };
        foreach (var key in source.Keys.Cast<object>().ToList())
        {
            if (key is not string name)
            {
                continue;
            }

            if (name.StartsWith("Color", StringComparison.Ordinal) && source[key] is MediaColor color)
            {
                _tokenDictionary[key] = color;
            }
            else if (name.StartsWith("Brush", StringComparison.Ordinal) && source[key] is SolidColorBrush srcBrush)
            {
                if (_tokenDictionary.Contains(key) && _tokenDictionary[key] is SolidColorBrush existing && !existing.IsFrozen)
                {
                    existing.Color = srcBrush.Color;
                }
                else
                {
                    _tokenDictionary[key] = new SolidColorBrush(srcBrush.Color);
                }
            }
        }
    }
}
