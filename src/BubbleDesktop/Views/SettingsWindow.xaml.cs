using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using BubbleDesktop.Models;
using BubbleDesktop.Services;

namespace BubbleDesktop.Views;

public partial class SettingsWindow : Window
{
    private readonly AppSettings _settings;
    private readonly Func<ModifierKeys, Key, bool> _onHotkeyChanged;
    private readonly Action _onSettingsVisualChanged;
    private readonly Action _onCaptureNow;
    private bool _initializing = true;

    public SettingsWindow(
        AppSettings settings,
        Func<ModifierKeys, Key, bool> onHotkeyChanged,
        Action onSettingsVisualChanged,
        Action onCaptureNow)
    {
        InitializeComponent();
        _settings = settings;
        _onHotkeyChanged = onHotkeyChanged;
        _onSettingsVisualChanged = onSettingsVisualChanged;
        _onCaptureNow = onCaptureNow;

        SourceInitialized += (_, _) => ThemeService.ApplyWindowTitleBarTheme(this);
        CustomModeCombo.SelectedIndex = 0;
        LoadControlsFromSettings();
    }

    public void SyncFromSettings()
    {
        LoadControlsFromSettings();
    }

    private void LoadControlsFromSettings()
    {
        _initializing = true;

        HotkeyBox.Text = _settings.FormatHotkeyDisplay();
        ThemeCombo.SelectedIndex = _settings.Theme switch
        {
            ThemePreference.Light => 1,
            ThemePreference.Dark => 2,
            _ => 0
        };

        SwatchBlue.IsChecked = _settings.ThemeAccent == ThemeAccentPreset.BubbleBlue;
        SwatchEmerald.IsChecked = _settings.ThemeAccent == ThemeAccentPreset.Emerald;
        SwatchViolet.IsChecked = _settings.ThemeAccent == ThemeAccentPreset.Violet;
        SwatchRose.IsChecked = _settings.ThemeAccent == ThemeAccentPreset.Rose;
        SwatchAmber.IsChecked = _settings.ThemeAccent == ThemeAccentPreset.Amber;
        AlwaysOnTopCheck.IsChecked = _settings.PanelAlwaysOnTop;
        StartWithWindowsCheck.IsChecked = _settings.StartWithWindows;
        PanelDockCombo.SelectedIndex = _settings.PanelDock switch
        {
            PanelDockSide.Left => 1,
            PanelDockSide.NearSelection => 2,
            _ => 0
        };

        SelectionShapeCombo.SelectedIndex = _settings.SelectionShape switch
        {
            SelectionShape.Ellipse => 1,
            SelectionShape.Freeform => 2,
            _ => 0
        };
        ConfirmModeCombo.SelectedIndex = _settings.SnapConfirmMode == SnapConfirmMode.AdjustAndConfirm ? 1 : 0;
        FrameStyleCombo.SelectedIndex = _settings.FrameStyle == SelectionFrameStyle.FullBorder ? 1 : 0;
        ToolbarPositionCombo.SelectedIndex = _settings.ToolbarPosition == OverlayToolbarPosition.Bottom ? 1 : 0;

        AccentColorCombo.SelectedIndex = _settings.SelectionAccentHex.ToUpperInvariant() switch
        {
            "#14B8A6" => 1,
            "#8B5CF6" => 2,
            "#F59E0B" => 3,
            "#F9FAFB" => 4,
            _ => 0
        };

        int dimPercent = (int)Math.Round(_settings.OverlayDimOpacity * 100);
        DimOpacitySlider.Value = Math.Clamp(dimPercent, 20, 80);
        DimOpacityValueText.Text = $"{(int)DimOpacitySlider.Value}%";

        ShowDimensionsCheck.IsChecked = _settings.ShowSelectionDimensions;
        HidePanelWhileSnippingCheck.IsChecked = _settings.HidePanelWhileSnipping;

        RefreshEngineControls();

        GoogleLensTabCombo.SelectedIndex = _settings.GoogleLensTab switch
        {
            GoogleLensDefaultTab.ExactMatches => 1,
            GoogleLensDefaultTab.All => 2,
            _ => 0
        };
        UpdateGoogleLensCardVisibility();

        _initializing = false;
        UpdateSnapPreview();
    }

    private void RefreshEngineControls()
    {
        var allEngines = _settings.GetAllEngines();
        EngineCombo.ItemsSource = allEngines;
        EngineCombo.SelectedValue = _settings.ResolveEngine(_settings.SelectedEngineId).Id;

        CustomEnginesList.ItemsSource = null;
        CustomEnginesList.ItemsSource = _settings.CustomEngines;
        EmptyCustomEnginesText.Visibility = _settings.CustomEngines.Count == 0
            ? Visibility.Visible
            : Visibility.Collapsed;
    }

    public void SetHotkeyStatus(string message, bool isError)
    {
        HotkeyStatusText.Text = message;
        HotkeyStatusText.SetResourceReference(
            TextBlock.ForegroundProperty,
            isError ? "ColorError" : "ColorOnSurfaceVariant");
    }

    private void Nav_Checked(object sender, RoutedEventArgs e)
    {
        if (SectionGeneral == null) return;

        SectionGeneral.Visibility = NavGeneral.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
        SectionSelection.Visibility = NavSelection.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
        SectionVisualSearch.Visibility = NavVisualSearch.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
        SectionAbout.Visibility = NavAbout.IsChecked == true ? Visibility.Visible : Visibility.Collapsed;
    }

    private void HotkeyBox_PreviewKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        e.Handled = true;

        var key = e.Key == Key.System ? e.SystemKey : e.Key;
        if (key is Key.LeftCtrl or Key.RightCtrl or Key.LeftAlt or Key.RightAlt
            or Key.LeftShift or Key.RightShift or Key.LWin or Key.RWin)
        {
            return;
        }

        var modifiers = Keyboard.Modifiers;
        if (modifiers == ModifierKeys.None)
        {
            SetHotkeyStatus("Include at least one modifier key (Ctrl, Alt, or Shift).", true);
            return;
        }

        if (_onHotkeyChanged(modifiers, key))
        {
            HotkeyBox.Text = _settings.FormatHotkeyDisplay();
            SetHotkeyStatus($"Shortcut updated to {_settings.FormatHotkeyDisplay()}.", false);
        }
        else
        {
            SetHotkeyStatus("Shortcut is already used by another app. Try a different combination.", true);
        }
    }

    private void ThemeCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;

        if (ThemeCombo.SelectedItem is ComboBoxItem item &&
            Enum.TryParse<ThemePreference>(item.Tag?.ToString(), out var pref))
        {
            _settings.Theme = pref;
            _settings.Save();
            ThemeService.ApplyTheme(pref, _settings.ThemeAccent);
            _onSettingsVisualChanged();
        }
    }

    private void AppAccent_Checked(object sender, RoutedEventArgs e)
    {
        if (_initializing) return;

        if (sender is System.Windows.Controls.RadioButton rb &&
            Enum.TryParse<ThemeAccentPreset>(rb.Tag?.ToString(), out var accent))
        {
            _settings.ThemeAccent = accent;
            _settings.Save();
            ThemeService.ApplyTheme(_settings.Theme, accent);
            _onSettingsVisualChanged();
        }
    }

    private void GeneralToggle_Changed(object sender, RoutedEventArgs e)
    {
        if (_initializing) return;
        _settings.PanelAlwaysOnTop = AlwaysOnTopCheck.IsChecked == true;
        _settings.Save();
        _onSettingsVisualChanged();
    }

    private void PanelDockCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;
        if (PanelDockCombo.SelectedItem is ComboBoxItem item &&
            Enum.TryParse<PanelDockSide>(item.Tag?.ToString(), out var dock))
        {
            _settings.PanelDock = dock;
            _settings.Save();
        }
    }

    private void StartWithWindowsCheck_Changed(object sender, RoutedEventArgs e)
    {
        if (_initializing) return;
        bool enable = StartWithWindowsCheck.IsChecked == true;
        if (StartupService.SetStartWithWindows(enable))
        {
            _settings.StartWithWindows = enable;
            _settings.Save();
        }
        else
        {
            _initializing = true;
            StartWithWindowsCheck.IsChecked = !enable;
            _initializing = false;
        }
    }

    private void SelectionCustomization_Changed(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;

        if (SelectionShapeCombo.SelectedItem is ComboBoxItem shapeItem &&
            Enum.TryParse<SelectionShape>(shapeItem.Tag?.ToString(), out var shape))
        {
            _settings.SelectionShape = shape;
        }

        if (ConfirmModeCombo.SelectedItem is ComboBoxItem confirmItem &&
            Enum.TryParse<SnapConfirmMode>(confirmItem.Tag?.ToString(), out var mode))
        {
            _settings.SnapConfirmMode = mode;
        }

        if (FrameStyleCombo.SelectedItem is ComboBoxItem frameItem &&
            Enum.TryParse<SelectionFrameStyle>(frameItem.Tag?.ToString(), out var frame))
        {
            _settings.FrameStyle = frame;
        }

        if (ToolbarPositionCombo.SelectedItem is ComboBoxItem posItem &&
            Enum.TryParse<OverlayToolbarPosition>(posItem.Tag?.ToString(), out var pos))
        {
            _settings.ToolbarPosition = pos;
        }

        if (AccentColorCombo.SelectedItem is ComboBoxItem colorItem &&
            colorItem.Tag is string hex && !string.IsNullOrWhiteSpace(hex))
        {
            _settings.SelectionAccentHex = hex;
        }

        _settings.Save();
        UpdateSnapPreview();
    }

    private void DimOpacitySlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (DimOpacityValueText != null)
        {
            DimOpacityValueText.Text = $"{(int)Math.Round(e.NewValue)}%";
        }
        if (_initializing) return;
        _settings.OverlayDimOpacity = Math.Clamp(e.NewValue / 100.0, 0.20, 0.80);
        _settings.Save();
        UpdateSnapPreview();
    }

    private void PreviewStage_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        UpdateSnapPreview();
    }

    public void UpdateSnapPreview()
    {
        if (PreviewStage == null || PreviewScrim == null) return;

        double w = PreviewStage.ActualWidth > 40 ? PreviewStage.ActualWidth : 440;
        double h = PreviewStage.ActualHeight > 40 ? PreviewStage.ActualHeight : 196;

        byte alpha = (byte)Math.Clamp(Math.Round(_settings.OverlayDimOpacity * 255), 51, 204);
        PreviewScrim.Fill = new System.Windows.Media.SolidColorBrush(
            System.Windows.Media.Color.FromArgb(alpha, 0x0A, 0x0E, 0x17));

        System.Windows.Media.SolidColorBrush accentBrush;
        try
        {
            var c = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(_settings.SelectionAccentHex);
            accentBrush = new System.Windows.Media.SolidColorBrush(c);
        }
        catch
        {
            accentBrush = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(0x21, 0x96, 0xF3));
        }

        double boxW = Math.Min(190, w * 0.46);
        double boxH = Math.Min(92, h * 0.48);
        double boxLeft = (w - boxW) / 2.0;
        double boxTop = _settings.ToolbarPosition == OverlayToolbarPosition.Top
            ? (h - boxH) / 2.0 + 4
            : (h - boxH) / 2.0 - 8;
        var rect = new Rect(boxLeft, boxTop, boxW, boxH);

        var full = new System.Windows.Media.RectangleGeometry(new Rect(0, 0, w, h));
        System.Windows.Media.Geometry cutout = _settings.SelectionShape switch
        {
            SelectionShape.Ellipse => new System.Windows.Media.EllipseGeometry(rect),
            SelectionShape.Freeform => BuildFreeformSampleGeometry(rect),
            _ => new System.Windows.Media.RectangleGeometry(rect, 4, 4)
        };

        PreviewScrim.Data = new System.Windows.Media.CombinedGeometry(
            System.Windows.Media.GeometryCombineMode.Exclude, full, cutout);

        PreviewOutline.Stroke = accentBrush;
        PreviewCornerTL.Stroke = accentBrush;
        PreviewCornerTR.Stroke = accentBrush;
        PreviewCornerBL.Stroke = accentBrush;
        PreviewCornerBR.Stroke = accentBrush;

        bool useCorners = _settings.SelectionShape == SelectionShape.Rectangle &&
                          _settings.FrameStyle == SelectionFrameStyle.ViewfinderCorners;

        PreviewOutline.Data = cutout;
        PreviewOutline.StrokeDashArray = _settings.SelectionShape == SelectionShape.Freeform
            ? new System.Windows.Media.DoubleCollection { 4, 3 }
            : null;
        PreviewOutline.StrokeThickness = useCorners ? 1 : 2;
        PreviewOutline.Opacity = useCorners ? 0.45 : 1.0;

        if (useCorners)
        {
            const double len = 14;
            PreviewCornerTL.Data = MakePreviewCorner(new(rect.Left, rect.Top + len), new(rect.Left, rect.Top), new(rect.Left + len, rect.Top));
            PreviewCornerTR.Data = MakePreviewCorner(new(rect.Right - len, rect.Top), new(rect.Right, rect.Top), new(rect.Right, rect.Top + len));
            PreviewCornerBL.Data = MakePreviewCorner(new(rect.Left, rect.Bottom - len), new(rect.Left, rect.Bottom), new(rect.Left + len, rect.Bottom));
            PreviewCornerBR.Data = MakePreviewCorner(new(rect.Right - len, rect.Bottom), new(rect.Right, rect.Bottom), new(rect.Right, rect.Bottom - len));
            PreviewCornerTL.Visibility = Visibility.Visible;
            PreviewCornerTR.Visibility = Visibility.Visible;
            PreviewCornerBL.Visibility = Visibility.Visible;
            PreviewCornerBR.Visibility = Visibility.Visible;
        }
        else
        {
            PreviewCornerTL.Visibility = Visibility.Collapsed;
            PreviewCornerTR.Visibility = Visibility.Collapsed;
            PreviewCornerBL.Visibility = Visibility.Collapsed;
            PreviewCornerBR.Visibility = Visibility.Collapsed;
        }

        // Dimensions badge
        PreviewDimBadge.Visibility = _settings.ShowSelectionDimensions ? Visibility.Visible : Visibility.Collapsed;
        Canvas.SetLeft(PreviewDimBadge, rect.Left);
        Canvas.SetTop(PreviewDimBadge, Math.Max(6, rect.Top - 22));

        // Confirm bar (Adjust & Confirm mode)
        PreviewConfirmBar.Visibility = _settings.SnapConfirmMode == SnapConfirmMode.AdjustAndConfirm
            ? Visibility.Visible
            : Visibility.Collapsed;
        Canvas.SetLeft(PreviewConfirmBar, rect.Left + (rect.Width - 96) / 2.0);
        Canvas.SetTop(PreviewConfirmBar, Math.Min(h - 32, rect.Bottom + 6));

        // Toolbar position
        if (_settings.ToolbarPosition == OverlayToolbarPosition.Bottom)
        {
            PreviewToolbar.VerticalAlignment = VerticalAlignment.Bottom;
            PreviewToolbar.Margin = new Thickness(0, 0, 0, 8);
        }
        else
        {
            PreviewToolbar.VerticalAlignment = VerticalAlignment.Top;
            PreviewToolbar.Margin = new Thickness(0, 8, 0, 0);
        }

        PreviewSummaryText.Text = $"{_settings.SelectionShape} · {(_settings.FrameStyle == SelectionFrameStyle.ViewfinderCorners ? "Viewfinder" : "Full Border")} · {(_settings.SnapConfirmMode == SnapConfirmMode.Instant ? "Instant" : "Adjust")}";
    }

    private static System.Windows.Media.StreamGeometry MakePreviewCorner(
        System.Windows.Point p1, System.Windows.Point p2, System.Windows.Point p3)
    {
        var g = new System.Windows.Media.StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(p1, false, false);
            ctx.LineTo(p2, true, true);
            ctx.LineTo(p3, true, true);
        }
        g.Freeze();
        return g;
    }

    private static System.Windows.Media.StreamGeometry BuildFreeformSampleGeometry(Rect r)
    {
        var g = new System.Windows.Media.StreamGeometry();
        using (var ctx = g.Open())
        {
            ctx.BeginFigure(new System.Windows.Point(r.Left + r.Width * 0.12, r.Top + r.Height * 0.2), true, true);
            ctx.PolyLineTo(new[]
            {
                new System.Windows.Point(r.Left + r.Width * 0.55, r.Top + r.Height * 0.05),
                new System.Windows.Point(r.Right - r.Width * 0.05, r.Top + r.Height * 0.30),
                new System.Windows.Point(r.Right - r.Width * 0.10, r.Bottom - r.Height * 0.12),
                new System.Windows.Point(r.Left + r.Width * 0.38, r.Bottom - r.Height * 0.04),
                new System.Windows.Point(r.Left + r.Width * 0.04, r.Top + r.Height * 0.65)
            }, true, true);
        }
        g.Freeze();
        return g;
    }

    private void ExportSettings_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new Microsoft.Win32.SaveFileDialog
        {
            Title = "Export Bubble Desktop Settings",
            Filter = "JSON Files (*.json)|*.json",
            FileName = "bubble-desktop-settings.json"
        };

        if (dialog.ShowDialog() == true)
        {
            try
            {
                _settings.ExportToFile(dialog.FileName);
                ShowBackupStatus($"Settings exported to {System.IO.Path.GetFileName(dialog.FileName)}.", false);
            }
            catch (Exception ex)
            {
                ShowBackupStatus($"Export failed: {ex.Message}", true);
            }
        }
    }

    private void ImportSettings_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "Import Bubble Desktop Settings",
            Filter = "JSON Files (*.json)|*.json"
        };

        if (dialog.ShowDialog() == true)
        {
            try
            {
                var imported = AppSettings.ImportFromFile(dialog.FileName);
                _settings.CopyFrom(imported);
                _settings.Save();

                ThemeService.ApplyTheme(_settings.Theme, _settings.ThemeAccent);
                StartupService.SetStartWithWindows(_settings.StartWithWindows);
                _onHotkeyChanged(_settings.HotkeyModifiers, _settings.HotkeyKey);
                LoadControlsFromSettings();
                _onSettingsVisualChanged();

                ShowBackupStatus("Settings imported and applied successfully.", false);
            }
            catch (Exception ex)
            {
                ShowBackupStatus($"Import failed: {ex.Message}", true);
            }
        }
    }

    private void ShowBackupStatus(string message, bool isError)
    {
        BackupStatusText.Text = message;
        BackupStatusText.Visibility = Visibility.Visible;
        BackupStatusText.SetResourceReference(
            TextBlock.ForegroundProperty,
            isError ? "ColorError" : "ColorPrimary");
    }

    private void SelectionToggle_Changed(object sender, RoutedEventArgs e)
    {
        if (_initializing) return;
        _settings.ShowSelectionDimensions = ShowDimensionsCheck.IsChecked == true;
        _settings.HidePanelWhileSnipping = HidePanelWhileSnippingCheck.IsChecked == true;
        _settings.Save();
        UpdateSnapPreview();
    }

    private void EngineCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;

        if (EngineCombo.SelectedValue is string engineId && !string.IsNullOrWhiteSpace(engineId))
        {
            _settings.SelectedEngineId = engineId;
            _settings.Save();
            UpdateGoogleLensCardVisibility();
            _onSettingsVisualChanged();
        }
    }

    private void GoogleLensTabCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;

        if (GoogleLensTabCombo.SelectedItem is ComboBoxItem item &&
            Enum.TryParse<GoogleLensDefaultTab>(item.Tag?.ToString(), out var tab))
        {
            _settings.GoogleLensTab = tab;
            _settings.Save();
        }
    }

    private void CustomModeCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (CustomFieldPanel == null) return;
        var isMultipart = (CustomModeCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString() == "MultipartPost";
        CustomFieldPanel.Visibility = isMultipart ? Visibility.Visible : Visibility.Collapsed;
    }

    private void AddCustomEngine_Click(object sender, RoutedEventArgs e)
    {
        var name = CustomNameBox.Text.Trim();
        var url = CustomUrlBox.Text.Trim();
        var modeTag = (CustomModeCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
        var mode = modeTag == "MultipartPost"
            ? CustomEngineUploadMode.MultipartPost
            : CustomEngineUploadMode.WebFileInput;
        var fieldName = string.IsNullOrWhiteSpace(CustomFieldBox.Text) ? "file" : CustomFieldBox.Text.Trim();

        if (string.IsNullOrWhiteSpace(name))
        {
            ShowCustomFeedback("Please enter an engine name (for example: SauceNAO or Trace.moe).", true);
            return;
        }

        if (!Uri.TryCreate(url, UriKind.Absolute, out var parsed) ||
            (parsed.Scheme != Uri.UriSchemeHttps && parsed.Scheme != Uri.UriSchemeHttp))
        {
            ShowCustomFeedback("Please enter a valid URL starting with https:// or http://.", true);
            return;
        }

        var engine = new CustomSearchEngine
        {
            Name = name,
            Url = url,
            UploadMode = mode,
            FormFieldName = fieldName
        };

        _settings.CustomEngines.Add(engine);
        _settings.Save();

        _initializing = true;
        RefreshEngineControls();
        _initializing = false;

        CustomNameBox.Text = string.Empty;
        CustomUrlBox.Text = string.Empty;
        CustomFieldBox.Text = "file";
        ShowCustomFeedback($"Added \"{name}\". It is now available in all engine dropdowns.", false);
        _onSettingsVisualChanged();
    }

    private void DeleteCustomEngine_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not System.Windows.Controls.Button btn || btn.Tag is not string id) return;

        var removed = _settings.CustomEngines.RemoveAll(c => string.Equals(c.Id, id, StringComparison.OrdinalIgnoreCase));
        if (removed > 0)
        {
            if (string.Equals(_settings.SelectedEngineId, id, StringComparison.OrdinalIgnoreCase))
            {
                _settings.SelectedEngineId = AppSettings.EngineGoogleLens;
            }
            _settings.Save();

            _initializing = true;
            RefreshEngineControls();
            UpdateGoogleLensCardVisibility();
            _initializing = false;

            ShowCustomFeedback("Custom engine removed.", false);
            _onSettingsVisualChanged();
        }
    }

    private void ShowCustomFeedback(string message, bool isError)
    {
        CustomFormFeedback.Text = message;
        CustomFormFeedback.Visibility = Visibility.Visible;
        CustomFormFeedback.SetResourceReference(
            TextBlock.ForegroundProperty,
            isError ? "ColorError" : "ColorPrimary");
    }

    private void UpdateGoogleLensCardVisibility()
    {
        if (GoogleLensTabCard == null) return;
        GoogleLensTabCard.Visibility = string.Equals(_settings.SelectedEngineId, AppSettings.EngineGoogleLens, StringComparison.OrdinalIgnoreCase)
            ? Visibility.Visible
            : Visibility.Collapsed;
    }

    private void CaptureNowButton_Click(object sender, RoutedEventArgs e)
    {
        Hide();
        _onCaptureNow();
    }

    protected override void OnClosing(System.ComponentModel.CancelEventArgs e)
    {
        e.Cancel = true;
        Hide();
    }
}
