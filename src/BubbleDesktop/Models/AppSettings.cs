using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Windows.Input;

namespace BubbleDesktop.Models;

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum ThemePreference
{
    System,
    Light,
    Dark
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum ThemeAccentPreset
{
    BubbleBlue,
    Emerald,
    Violet,
    Rose,
    Amber
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum GoogleLensDefaultTab
{
    VisualMatches,
    ExactMatches,
    All
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum CustomEngineUploadMode
{
    WebFileInput,
    MultipartPost
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum SelectionShape
{
    Rectangle,
    Ellipse,
    Freeform
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum SnapConfirmMode
{
    Instant,
    AdjustAndConfirm
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum SelectionFrameStyle
{
    ViewfinderCorners,
    FullBorder
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum OverlayToolbarPosition
{
    Top,
    Bottom
}

[JsonConverter(typeof(JsonStringEnumConverter))]
public enum PanelDockSide
{
    Right,
    Left,
    NearSelection
}

public sealed class CustomSearchEngine
{
    public string Id { get; set; } = "custom_" + Guid.NewGuid().ToString("N")[..8];
    public string Name { get; set; } = string.Empty;
    public string Url { get; set; } = string.Empty;
    public CustomEngineUploadMode UploadMode { get; set; } = CustomEngineUploadMode.WebFileInput;
    public string FormFieldName { get; set; } = "file";
}

public sealed record SearchEngineOption(
    string Id,
    string DisplayName,
    bool IsCustom,
    CustomSearchEngine? CustomEngine = null);

public sealed class AppSettings
{
    public const string EngineGoogleLens = "google_lens";
    public const string EngineYandex = "yandex";
    public const string EngineTinEye = "tineye";
    public const string EngineBing = "bing";

    // General
    public ModifierKeys HotkeyModifiers { get; set; } = ModifierKeys.Alt | ModifierKeys.Shift;
    public Key HotkeyKey { get; set; } = Key.S;
    public ThemePreference Theme { get; set; } = ThemePreference.System;
    public ThemeAccentPreset ThemeAccent { get; set; } = ThemeAccentPreset.BubbleBlue;
    public bool PanelAlwaysOnTop { get; set; } = true;
    public PanelDockSide PanelDock { get; set; } = PanelDockSide.NearSelection;
    public bool StartWithWindows { get; set; } = false;

    // Visual Search
    public string SelectedEngineId { get; set; } = EngineGoogleLens;
    public GoogleLensDefaultTab GoogleLensTab { get; set; } = GoogleLensDefaultTab.VisualMatches;
    public List<CustomSearchEngine> CustomEngines { get; set; } = new();

    // Selection & Snap Customization
    public SelectionShape SelectionShape { get; set; } = SelectionShape.Rectangle;
    public SnapConfirmMode SnapConfirmMode { get; set; } = SnapConfirmMode.AdjustAndConfirm;
    public SelectionFrameStyle FrameStyle { get; set; } = SelectionFrameStyle.FullBorder;
    public string SelectionAccentHex { get; set; } = "#2196F3";
    public double OverlayDimOpacity { get; set; } = 0.8;
    public OverlayToolbarPosition ToolbarPosition { get; set; } = OverlayToolbarPosition.Top;
    public bool ShowSelectionDimensions { get; set; } = true;
    public bool HidePanelWhileSnipping { get; set; } = true;

    private static string SettingsFilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "BubbleDesktop",
        "settings.json");

    public static AppSettings Load()
    {
        try
        {
            if (File.Exists(SettingsFilePath))
            {
                var json = File.ReadAllText(SettingsFilePath);
                var loaded = JsonSerializer.Deserialize<AppSettings>(json) ?? new AppSettings();
                loaded.Normalize();
                return loaded;
            }
        }
        catch
        {
            // Fall back cleanly to defaults if settings JSON is unreadable.
        }
        return new AppSettings();
    }

    public void Normalize()
    {
        CustomEngines ??= new List<CustomSearchEngine>();
        if (string.IsNullOrWhiteSpace(SelectedEngineId))
        {
            SelectedEngineId = EngineGoogleLens;
        }
        if (string.IsNullOrWhiteSpace(SelectionAccentHex))
        {
            SelectionAccentHex = "#2196F3";
        }
        OverlayDimOpacity = Math.Clamp(OverlayDimOpacity, 0.20, 0.80);
    }

    public void Save()
    {
        try
        {
            Normalize();
            var dir = Path.GetDirectoryName(SettingsFilePath);
            if (!string.IsNullOrEmpty(dir))
            {
                Directory.CreateDirectory(dir);
            }
            var json = JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(SettingsFilePath, json);
        }
        catch
        {
            // Ignore disk write failures so settings still apply in session.
        }
    }

    public void ExportToFile(string filePath)
    {
        Normalize();
        var json = JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true });
        File.WriteAllText(filePath, json);
    }

    public static AppSettings ImportFromFile(string filePath)
    {
        var json = File.ReadAllText(filePath);
        var loaded = JsonSerializer.Deserialize<AppSettings>(json)
                     ?? throw new InvalidDataException("Invalid Bubble settings JSON file.");
        loaded.Normalize();
        return loaded;
    }

    public void CopyFrom(AppSettings source)
    {
        HotkeyModifiers = source.HotkeyModifiers;
        HotkeyKey = source.HotkeyKey;
        Theme = source.Theme;
        ThemeAccent = source.ThemeAccent;
        PanelAlwaysOnTop = source.PanelAlwaysOnTop;
        PanelDock = source.PanelDock;
        StartWithWindows = source.StartWithWindows;
        SelectedEngineId = source.SelectedEngineId;
        GoogleLensTab = source.GoogleLensTab;
        CustomEngines = new List<CustomSearchEngine>(source.CustomEngines);
        SelectionShape = source.SelectionShape;
        SnapConfirmMode = source.SnapConfirmMode;
        FrameStyle = source.FrameStyle;
        SelectionAccentHex = source.SelectionAccentHex;
        OverlayDimOpacity = source.OverlayDimOpacity;
        ToolbarPosition = source.ToolbarPosition;
        ShowSelectionDimensions = source.ShowSelectionDimensions;
        HidePanelWhileSnipping = source.HidePanelWhileSnipping;
        Normalize();
    }

    public List<SearchEngineOption> GetAllEngines()
    {
        var list = new List<SearchEngineOption>
        {
            new(EngineGoogleLens, "Google Lens", false),
            new(EngineYandex, "Yandex Images", false),
            new(EngineTinEye, "TinEye", false),
            new(EngineBing, "Bing Visual Search", false)
        };

        foreach (var custom in CustomEngines)
        {
            if (!string.IsNullOrWhiteSpace(custom.Id) && !string.IsNullOrWhiteSpace(custom.Name))
            {
                list.Add(new SearchEngineOption(custom.Id, custom.Name, true, custom));
            }
        }
        return list;
    }

    public SearchEngineOption ResolveEngine(string? engineId)
    {
        var all = GetAllEngines();
        return all.FirstOrDefault(e => string.Equals(e.Id, engineId, StringComparison.OrdinalIgnoreCase))
               ?? all[0];
    }

    public string FormatHotkeyDisplay()
    {
        var parts = new List<string>();
        if (HotkeyModifiers.HasFlag(ModifierKeys.Control)) parts.Add("Ctrl");
        if (HotkeyModifiers.HasFlag(ModifierKeys.Alt)) parts.Add("Alt");
        if (HotkeyModifiers.HasFlag(ModifierKeys.Shift)) parts.Add("Shift");
        if (HotkeyModifiers.HasFlag(ModifierKeys.Windows)) parts.Add("Win");
        parts.Add(HotkeyKey.ToString());
        return string.Join(" + ", parts);
    }

    public static string GetGoogleLensTabDisplayName(GoogleLensDefaultTab tab) => tab switch
    {
        GoogleLensDefaultTab.VisualMatches => "Visual matches",
        GoogleLensDefaultTab.ExactMatches => "Exact matches",
        GoogleLensDefaultTab.All => "All (with AI Overview)",
        _ => "Visual matches"
    };
}
