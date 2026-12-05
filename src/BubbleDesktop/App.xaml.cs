using System.Drawing;
using System.IO;
using System.Threading;
using System.Windows;
using System.Windows.Forms;
using System.Windows.Input;
using BubbleDesktop.Models;
using BubbleDesktop.Services;
using BubbleDesktop.Views;

namespace BubbleDesktop;

public partial class App : System.Windows.Application
{
    private Mutex? _singleInstanceMutex;
    private NotifyIcon? _trayIcon;
    private AppSettings _settings = null!;
    private HotkeyService? _hotkeyService;
    private ResultPanel? _resultPanel;
    private SettingsWindow? _settingsWindow;
    private bool _isCapturing;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        if (e.Args.Any(a => string.Equals(a, "--self-test", StringComparison.OrdinalIgnoreCase)))
        {
            int code = RunSelfTest();
            Shutdown(code);
            return;
        }

        _singleInstanceMutex = new Mutex(true, "BubbleDesktop_SingleInstance_Mutex", out bool createdNew);
        if (!createdNew)
        {
            Shutdown();
            return;
        }

        _settings = AppSettings.Load();
        ThemeService.ApplyTheme(_settings.Theme, _settings.ThemeAccent);

        InitializeTrayIcon();
        InitializeWindows();
        InitializeHotkey();
    }

    private int RunSelfTest()
    {
        var logPath = Path.Combine(Path.GetTempPath(), "bubble-desktop-selftest.log");
        try
        {
            var testSettings = new AppSettings();
            foreach (var accent in Enum.GetValues<ThemeAccentPreset>())
            {
                ThemeService.ApplyTheme(ThemePreference.Dark, accent);
                ThemeService.ApplyTheme(ThemePreference.Light, accent);
            }
            ThemeService.ApplyTheme(ThemePreference.Dark, ThemeAccentPreset.BubbleBlue);

            // 1. Test SettingsWindow instantiation, control sync & Live Snap Preview across all modes
            var settingsWin = new SettingsWindow(testSettings, (_, _) => true, () => { }, () => { });
            settingsWin.SyncFromSettings();
            foreach (var shape in Enum.GetValues<SelectionShape>())
            {
                testSettings.SelectionShape = shape;
                testSettings.SnapConfirmMode = SnapConfirmMode.AdjustAndConfirm;
                settingsWin.UpdateSnapPreview();
            }

            // 2. Test ResultPanel instantiation & theme refresh
            var panel = new ResultPanel(testSettings);
            panel.RefreshAppearance();

            // 3. Test SelectionOverlay geometry across all shapes/styles under current OS locale (e.g. id-ID)
            using (var bmp = new Bitmap(800, 600))
            using (var snap = new ScreenSnapshot(bmp, new Rectangle(0, 0, 800, 600), ScreenCaptureService.ToFrozenBitmapSource(bmp)))
            {
                var overlay = new SelectionOverlay(snap, testSettings)
                {
                    Width = 800,
                    Height = 600
                };
                overlay.Measure(new System.Windows.Size(800, 600));
                overlay.Arrange(new Rect(0, 0, 800, 600));
                overlay.RunVisualSelfTest();
                _ = snap.CropToJpeg(new Rectangle(100, 100, 200, 150), out _);
            }

            // 4. Test Google Lens tab URL rewriting
            const string sampleLensUrl = "https://www.google.com/search?vsrid=abc123&udm=26&hl=id";
            var visualUrl = VisualSearchService.TryRewriteGoogleLensTabUrl(sampleLensUrl, GoogleLensDefaultTab.VisualMatches);
            var exactUrl = VisualSearchService.TryRewriteGoogleLensTabUrl(sampleLensUrl, GoogleLensDefaultTab.ExactMatches);
            if (visualUrl == null || !visualUrl.Contains("udm=44") || exactUrl == null || !exactUrl.Contains("udm=48"))
            {
                throw new InvalidOperationException("Google Lens tab URL rewrite failed.");
            }

            // 5. Test JSON Export/Import round-trip
            var tmpJson = Path.Combine(Path.GetTempPath(), "bubble-desktop-test-settings.json");
            testSettings.CustomEngines.Add(new CustomSearchEngine { Name = "SauceNAO", Url = "https://saucenao.com/" });
            testSettings.ExportToFile(tmpJson);
            var imported = AppSettings.ImportFromFile(tmpJson);
            File.Delete(tmpJson);
            if (imported.CustomEngines.Count != 1)
            {
                throw new InvalidOperationException("Settings JSON round-trip failed.");
            }

            panel.ForceClose();
            File.WriteAllText(logPath, "SELF_TEST_PASS");
            return 0;
        }
        catch (Exception ex)
        {
            File.WriteAllText(logPath, "SELF_TEST_FAIL: " + ex);
            return 1;
        }
    }

    private void InitializeTrayIcon()
    {
        Icon? appIcon = null;
        try
        {
            var iconStream = GetResourceStream(new Uri("Assets/bubble-logo.ico", UriKind.Relative))?.Stream;
            if (iconStream != null)
            {
                appIcon = new Icon(iconStream);
            }
        }
        catch
        {
            appIcon = SystemIcons.Application;
        }

        var menu = new ContextMenuStrip();
        menu.Items.Add("Capture & Search (Google Lens)", null, (_, _) => TriggerCapture());
        menu.Items.Add("Open Last Result Panel", null, (_, _) => _resultPanel?.Show());
        menu.Items.Add("Settings", null, (_, _) => ShowSettings());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Exit Bubble Desktop", null, (_, _) => ExitApplication());

        _trayIcon = new NotifyIcon
        {
            Icon = appIcon ?? SystemIcons.Application,
            Text = FormatTrayTooltip(_settings.FormatHotkeyDisplay()),
            ContextMenuStrip = menu,
            Visible = true
        };
        _trayIcon.DoubleClick += (_, _) => TriggerCapture();
        _trayIcon.ShowBalloonTip(
            3500,
            "Bubble Desktop is ready",
            $"Press {_settings.FormatHotkeyDisplay()} to select an area and search with Google Lens.",
            ToolTipIcon.Info);
    }

    private void InitializeWindows()
    {
        _resultPanel = new ResultPanel(_settings);
        _resultPanel.RequestNewCapture += (_, _) => TriggerCapture();
        _resultPanel.RequestOpenSettings += (_, _) => ShowSettings();

        _settingsWindow = new SettingsWindow(
            _settings,
            UpdateHotkey,
            () => _resultPanel.RefreshAppearance(),
            TriggerCapture);
    }

    private void InitializeHotkey()
    {
        _hotkeyService = new HotkeyService();
        _hotkeyService.HotkeyPressed += (_, _) => Dispatcher.Invoke(TriggerCapture);

        bool registered = _hotkeyService.TryRegister(_settings.HotkeyModifiers, _settings.HotkeyKey);
        if (!registered)
        {
            _settingsWindow?.SetHotkeyStatus(
                $"Could not register {_settings.FormatHotkeyDisplay()}. Pick another shortcut below.",
                true);
            ShowSettings();
        }
    }

    private bool UpdateHotkey(ModifierKeys modifiers, Key key)
    {
        if (_hotkeyService == null) return false;

        if (_hotkeyService.TryRegister(modifiers, key))
        {
            _settings.HotkeyModifiers = modifiers;
            _settings.HotkeyKey = key;
            _settings.Save();

            if (_trayIcon != null)
            {
                _trayIcon.Text = FormatTrayTooltip(_settings.FormatHotkeyDisplay());
            }
            _resultPanel?.RefreshAppearance();
            return true;
        }

        // Restore previous hotkey on conflict
        _hotkeyService.TryRegister(_settings.HotkeyModifiers, _settings.HotkeyKey);
        return false;
    }

    private async void TriggerCapture()
    {
        if (_isCapturing) return;
        _isCapturing = true;

        try
        {
            bool panelWasVisible = _resultPanel?.IsVisible == true;
            if (panelWasVisible && _settings.HidePanelWhileSnipping)
            {
                _resultPanel!.Hide();
                await Task.Delay(90);
            }

            using var snapshot = ScreenCaptureService.CaptureVirtualScreen();
            var overlay = new SelectionOverlay(snapshot, _settings);
            bool? confirmed = overlay.ShowDialog();

            if (overlay.Outcome == OverlayOutcome.OpenSettings)
            {
                if (panelWasVisible && _settings.HidePanelWhileSnipping)
                {
                    _resultPanel!.Show();
                }
                ShowSettings();
                return;
            }

            if (confirmed == true && overlay.SelectedPixelRect is { } pixelRect)
            {
                byte[] jpegBytes = snapshot.CropToJpeg(pixelRect, out var thumbnail);

                if (overlay.Outcome == OverlayOutcome.CopyImage)
                {
                    bool copied = ResultPanel.TryCopyImageToClipboard(thumbnail);
                    _trayIcon?.ShowBalloonTip(
                        2200,
                        "Bubble Desktop",
                        copied ? "Cropped image copied to clipboard." : "Clipboard is busy — please try again.",
                        copied ? ToolTipIcon.Info : ToolTipIcon.Warning);
                    if (panelWasVisible && _settings.HidePanelWhileSnipping)
                    {
                        _resultPanel!.Show();
                    }
                    return;
                }

                var screenCropRect = new Rectangle(
                    snapshot.VirtualBounds.Left + pixelRect.X,
                    snapshot.VirtualBounds.Top + pixelRect.Y,
                    pixelRect.Width,
                    pixelRect.Height);

                await _resultPanel!.SearchImageAsync(jpegBytes, thumbnail, overlay.SelectedEngineId, screenCropRect);
            }
            else if (panelWasVisible && _settings.HidePanelWhileSnipping)
            {
                _resultPanel!.Show();
            }
        }
        catch (Exception ex)
        {
            System.Windows.MessageBox.Show(
                $"Screen capture failed: {ex.Message}",
                "Bubble Desktop",
                MessageBoxButton.OK,
                MessageBoxImage.Warning);
        }
        finally
        {
            _isCapturing = false;
        }
    }

    private static string FormatTrayTooltip(string hotkey)
    {
        var text = $"Bubble Desktop ({hotkey})";
        return text.Length <= 63 ? text : text[..60] + "...";
    }

    private void ShowSettings()
    {
        if (_settingsWindow == null) return;
        _settingsWindow.SyncFromSettings();
        _settingsWindow.Show();
        if (_settingsWindow.WindowState == WindowState.Minimized)
        {
            _settingsWindow.WindowState = WindowState.Normal;
        }
        // Temporarily lift above pinned ResultPanel so Settings never hides behind it.
        _settingsWindow.Topmost = true;
        _settingsWindow.Activate();
        _settingsWindow.Topmost = false;
    }

    private void ExitApplication()
    {
        _hotkeyService?.Dispose();
        if (_trayIcon != null)
        {
            _trayIcon.Visible = false;
            _trayIcon.Dispose();
        }
        _resultPanel?.ForceClose();
        _singleInstanceMutex?.ReleaseMutex();
        _singleInstanceMutex?.Dispose();
        Shutdown();
    }
}
