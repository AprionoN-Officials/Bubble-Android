using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using BubbleDesktop.Models;
using Microsoft.Win32;

namespace BubbleDesktop.Services;

public static class ThemeService
{
    private const string PersonalizeKey = @"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize";
    private const int DwmwaUseImmersiveDarkMode = 20;

    [DllImport("dwmapi.dll", PreserveSig = true)]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    public static bool IsDarkActive { get; private set; }
    public static ThemeAccentPreset ActiveAccent { get; private set; } = ThemeAccentPreset.BubbleBlue;

    public static void ApplyTheme(ThemePreference preference, ThemeAccentPreset accent = ThemeAccentPreset.BubbleBlue)
    {
        bool useDark = preference switch
        {
            ThemePreference.Dark => true,
            ThemePreference.Light => false,
            _ => IsWindowsDarkModeEnabled()
        };

        IsDarkActive = useDark;
        ActiveAccent = accent;

        var themeUri = new Uri(
            useDark ? "Themes/DarkTheme.xaml" : "Themes/LightTheme.xaml",
            UriKind.Relative);
        var sharedUri = new Uri("Themes/SharedStyles.xaml", UriKind.Relative);

        var accentDict = BuildAccentDictionary(accent, useDark);

        var dicts = System.Windows.Application.Current.Resources.MergedDictionaries;
        dicts.Clear();
        dicts.Add(new ResourceDictionary { Source = themeUri });
        dicts.Add(accentDict);
        dicts.Add(new ResourceDictionary { Source = sharedUri });

        foreach (Window win in System.Windows.Application.Current.Windows)
        {
            ApplyWindowTitleBarTheme(win);
        }
    }

    private static ResourceDictionary BuildAccentDictionary(ThemeAccentPreset accent, bool isDark)
    {
        var (primary, onPrimary, container, onContainer) = (accent, isDark) switch
        {
            // Light palettes (WCAG AA contrast verified)
            (ThemeAccentPreset.Emerald, false) => ("#0F766E", "#FFFFFF", "#CCFBF1", "#134E4A"),
            (ThemeAccentPreset.Violet, false) => ("#6D28D9", "#FFFFFF", "#EDE9FE", "#3B0764"),
            (ThemeAccentPreset.Rose, false) => ("#BE123C", "#FFFFFF", "#FFE4E6", "#4C0519"),
            (ThemeAccentPreset.Amber, false) => ("#B45309", "#FFFFFF", "#FEF3C7", "#451A03"),
            (_, false) => ("#1976D2", "#FFFFFF", "#D3E3FD", "#041E49"),

            // Dark palettes (M3 Expressive high-legibility tones)
            (ThemeAccentPreset.Emerald, true) => ("#5EEAD4", "#042F2E", "#115E59", "#CCFBF1"),
            (ThemeAccentPreset.Violet, true) => ("#C4B5FD", "#2E1065", "#4C1D95", "#EDE9FE"),
            (ThemeAccentPreset.Rose, true) => ("#FDA4AF", "#4C0519", "#881337", "#FFE4E6"),
            (ThemeAccentPreset.Amber, true) => ("#FCD34D", "#451A03", "#78350F", "#FEF3C7"),
            (_, true) => ("#8AB4F8", "#062E6F", "#004A77", "#C2E7FF")
        };

        var dict = new ResourceDictionary();
        dict["ColorPrimary"] = CreateBrush(primary);
        dict["ColorOnPrimary"] = CreateBrush(onPrimary);
        dict["ColorPrimaryContainer"] = CreateBrush(container);
        dict["ColorOnPrimaryContainer"] = CreateBrush(onContainer);
        return dict;
    }

    private static SolidColorBrush CreateBrush(string hex)
    {
        var color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(hex);
        var brush = new SolidColorBrush(color);
        brush.Freeze();
        return brush;
    }

    public static void ApplyWindowTitleBarTheme(Window window)
    {
        var hwnd = new WindowInteropHelper(window).Handle;
        if (hwnd == IntPtr.Zero) return;

        int useDark = IsDarkActive ? 1 : 0;
        _ = DwmSetWindowAttribute(hwnd, DwmwaUseImmersiveDarkMode, ref useDark, sizeof(int));
    }

    public static bool IsWindowsDarkModeEnabled()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(PersonalizeKey);
            if (key?.GetValue("AppsUseLightTheme") is int value)
            {
                return value == 0;
            }
        }
        catch
        {
            // Default to dark theme if registry lookup is unavailable.
        }
        return true;
    }
}
