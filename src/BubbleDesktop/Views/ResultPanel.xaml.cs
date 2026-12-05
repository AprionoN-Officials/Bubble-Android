using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Forms;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using BubbleDesktop.Models;
using BubbleDesktop.Services;
using Microsoft.Web.WebView2.Core;

namespace BubbleDesktop.Views;

public partial class ResultPanel : Window
{
    private const int DwmwaWindowCornerPreference = 33;
    private const int DwmwcpRound = 2;

    [DllImport("dwmapi.dll", PreserveSig = true)]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    private readonly AppSettings _settings;
    private CoreWebView2Environment? _webViewEnvironment;
    private bool _isWebViewReady;
    private byte[]? _lastJpegBytes;
    private BitmapSource? _lastThumbnail;
    private MemoryStream? _activeUploadStream;
    private SearchEngineOption _activeEngine;
    private bool _shouldApplyPreferredLensTab;
    private byte[]? _pendingWebFileInputBytes;
    private bool _pendingWebFileAutoSubmit;
    private CancellationTokenSource? _uploadCts;
    private bool _syncingEngineCombo;
    private string _currentUrl = VisualSearchService.LensHomeUrl;
    private bool _allowClose;

    public event EventHandler? RequestNewCapture;
    public event EventHandler? RequestOpenSettings;

    public ResultPanel(AppSettings settings)
    {
        InitializeComponent();
        _settings = settings;
        _activeEngine = settings.ResolveEngine(settings.SelectedEngineId);

        PinToggle.IsChecked = _settings.PanelAlwaysOnTop;
        Topmost = _settings.PanelAlwaysOnTop;
        HotkeyChipText.Text = _settings.FormatHotkeyDisplay();
        SyncEngineCombo(_activeEngine.Id);

        SourceInitialized += OnSourceInitialized;
    }

    private void OnSourceInitialized(object? sender, EventArgs e)
    {
        var hwnd = new WindowInteropHelper(this).Handle;
        int preference = DwmwcpRound;
        _ = DwmSetWindowAttribute(hwnd, DwmwaWindowCornerPreference, ref preference, sizeof(int));
        ThemeService.ApplyWindowTitleBarTheme(this);
    }

    public async Task SearchImageAsync(
        byte[] jpegBytes,
        BitmapSource thumbnail,
        string engineId,
        System.Drawing.Rectangle? sourceRect = null)
    {
        _lastJpegBytes = jpegBytes;
        _lastThumbnail = thumbnail;
        _activeEngine = _settings.ResolveEngine(engineId);
        SyncEngineCombo(_activeEngine.Id);

        CropThumbnailImage.Source = thumbnail;
        HotkeyChipText.Text = _settings.FormatHotkeyDisplay();
        ErrorOverlay.Visibility = Visibility.Collapsed;
        SetLoadingState($"Sending cropped image to {_activeEngine.DisplayName}...");

        PositionPanelSmartly(sourceRect);
        ShowAndAnimate();

        await RunSearchAsync(jpegBytes, _activeEngine);
    }

    public void RefreshAppearance()
    {
        HotkeyChipText.Text = _settings.FormatHotkeyDisplay();
        PinToggle.IsChecked = _settings.PanelAlwaysOnTop;
        Topmost = _settings.PanelAlwaysOnTop;
        _activeEngine = _settings.ResolveEngine(_settings.SelectedEngineId);
        SyncEngineCombo(_activeEngine.Id);
        ApplyWebViewTheme();
    }

    public void ForceClose()
    {
        _allowClose = true;
        _uploadCts?.Cancel();
        _uploadCts?.Dispose();
        _activeUploadStream?.Dispose();
        Close();
    }

    private void SyncEngineCombo(string selectedId)
    {
        _syncingEngineCombo = true;
        PanelEngineCombo.ItemsSource = _settings.GetAllEngines();
        PanelEngineCombo.SelectedValue = _settings.ResolveEngine(selectedId).Id;
        _syncingEngineCombo = false;
    }

    private void ApplyWebViewTheme()
    {
        LensWebView.DefaultBackgroundColor = ThemeService.IsDarkActive
            ? System.Drawing.Color.FromArgb(0x1E, 0x1F, 0x20)
            : System.Drawing.Color.FromArgb(0xFA, 0xF9, 0xF6);

        if (_isWebViewReady && LensWebView.CoreWebView2 != null)
        {
            LensWebView.CoreWebView2.Profile.PreferredColorScheme = ThemeService.IsDarkActive
                ? CoreWebView2PreferredColorScheme.Dark
                : CoreWebView2PreferredColorScheme.Light;
        }
    }

    private async Task EnsureWebViewInitializedAsync()
    {
        if (_isWebViewReady) return;

        try
        {
            var userDataFolder = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "BubbleDesktop",
                "WebView2");
            Directory.CreateDirectory(userDataFolder);

            _webViewEnvironment ??= await CoreWebView2Environment.CreateAsync(null, userDataFolder);
            await LensWebView.EnsureCoreWebView2Async(_webViewEnvironment);

            var core = LensWebView.CoreWebView2;
            ApplyWebViewTheme();
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = true;
            core.Settings.IsStatusBarEnabled = false;

            core.NavigationStarting += Core_NavigationStarting;
            core.NavigationCompleted += Core_NavigationCompleted;
            core.NewWindowRequested += Core_NewWindowRequested;

            _isWebViewReady = true;
            UpdateResponsiveLayout();
        }
        catch (Exception ex)
        {
            ShowErrorState($"WebView2 could not initialize: {ex.Message}");
        }
    }

    private async Task RunSearchAsync(byte[] jpegBytes, SearchEngineOption engine)
    {
        _uploadCts?.Cancel();
        _uploadCts?.Dispose();
        _uploadCts = new CancellationTokenSource();
        var ct = _uploadCts.Token;
        _pendingWebFileInputBytes = null;
        _pendingWebFileAutoSubmit = false;

        try
        {
            ErrorOverlay.Visibility = Visibility.Collapsed;
            SetLoadingState($"Uploading selection to {engine.DisplayName}...");

            await EnsureWebViewInitializedAsync();
            if (ct.IsCancellationRequested || !_isWebViewReady || _webViewEnvironment == null || LensWebView.CoreWebView2 == null)
            {
                return;
            }

            bool isLens = string.Equals(engine.Id, AppSettings.EngineGoogleLens, StringComparison.OrdinalIgnoreCase);
            _shouldApplyPreferredLensTab = isLens && _settings.GoogleLensTab != GoogleLensDefaultTab.All;

            if (isLens)
            {
                _activeUploadStream?.Dispose();
                var (request, stream) = VisualSearchService.CreateGoogleLensUploadRequest(_webViewEnvironment, jpegBytes);
                _activeUploadStream = stream;
                LensWebView.CoreWebView2.NavigateWithWebResourceRequest(request);
                return;
            }

            if (string.Equals(engine.Id, AppSettings.EngineBing, StringComparison.OrdinalIgnoreCase))
            {
                _activeUploadStream?.Dispose();
                var (request, stream) = VisualSearchService.CreateBingUploadRequest(_webViewEnvironment, jpegBytes);
                _activeUploadStream = stream;
                LensWebView.CoreWebView2.NavigateWithWebResourceRequest(request);
                return;
            }

            if (string.Equals(engine.Id, AppSettings.EngineYandex, StringComparison.OrdinalIgnoreCase))
            {
                var yandexUrl = await VisualSearchService.UploadToYandexAndGetSearchUrlAsync(jpegBytes, ct);
                if (ct.IsCancellationRequested) return;
                _currentUrl = yandexUrl;
                SetLoadingState("Loading Yandex Images results...");
                LensWebView.CoreWebView2.Navigate(yandexUrl);
                return;
            }

            if (string.Equals(engine.Id, AppSettings.EngineTinEye, StringComparison.OrdinalIgnoreCase))
            {
                _pendingWebFileInputBytes = jpegBytes;
                _pendingWebFileAutoSubmit = false;
                _currentUrl = VisualSearchService.TinEyeHomeUrl;
                SetLoadingState("Opening TinEye to upload image...");
                LensWebView.CoreWebView2.Navigate(VisualSearchService.TinEyeHomeUrl);
                return;
            }

            // Custom engine handling
            if (engine.CustomEngine is { } custom)
            {
                if (custom.UploadMode == CustomEngineUploadMode.MultipartPost)
                {
                    _activeUploadStream?.Dispose();
                    var (request, stream) = VisualSearchService.CreateCustomMultipartUploadRequest(_webViewEnvironment, custom, jpegBytes);
                    _activeUploadStream = stream;
                    LensWebView.CoreWebView2.NavigateWithWebResourceRequest(request);
                }
                else
                {
                    _pendingWebFileInputBytes = jpegBytes;
                    _pendingWebFileAutoSubmit = true;
                    _currentUrl = custom.Url;
                    SetLoadingState($"Opening {custom.Name} to upload image...");
                    LensWebView.CoreWebView2.Navigate(custom.Url);
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Superseded by a newer search.
        }
        catch (Exception ex)
        {
            ShowErrorState($"Failed to reach {engine.DisplayName}: {ex.Message}");
        }
    }

    private void Core_NavigationStarting(object? sender, CoreWebView2NavigationStartingEventArgs e)
    {
        _currentUrl = e.Uri;

        if (_shouldApplyPreferredLensTab &&
            string.Equals(_activeEngine.Id, AppSettings.EngineGoogleLens, StringComparison.OrdinalIgnoreCase))
        {
            var rewritten = VisualSearchService.TryRewriteGoogleLensTabUrl(e.Uri, _settings.GoogleLensTab);
            if (!string.IsNullOrEmpty(rewritten))
            {
                _shouldApplyPreferredLensTab = false;
                e.Cancel = true;
                _currentUrl = rewritten;
                LensWebView.CoreWebView2?.Navigate(rewritten);
                return;
            }
        }

        SetLoadingState($"Loading {_activeEngine.DisplayName} results...");
    }

    private async void Core_NavigationCompleted(object? sender, CoreWebView2NavigationCompletedEventArgs e)
    {
        LoadProgressBar.Visibility = Visibility.Collapsed;

        if (!e.IsSuccess)
        {
            if (e.WebErrorStatus == CoreWebView2WebErrorStatus.OperationCanceled)
            {
                return;
            }

            ShowErrorState($"Unable to load page ({e.WebErrorStatus}). Check your internet connection and retry.");
            return;
        }

        _currentUrl = LensWebView.CoreWebView2?.Source ?? _currentUrl;
        ErrorOverlay.Visibility = Visibility.Collapsed;

        if (_pendingWebFileInputBytes != null)
        {
            var bytesToSend = _pendingWebFileInputBytes;
            var autoSubmit = _pendingWebFileAutoSubmit;
            _pendingWebFileInputBytes = null;
            _pendingWebFileAutoSubmit = false;

            try
            {
                SetLoadingState($"Submitting image to {_activeEngine.DisplayName}...");
                var script = VisualSearchService.BuildWebFileInputInjectScript(bytesToSend, autoSubmit);
                await LensWebView.CoreWebView2!.ExecuteScriptAsync(script);
                return;
            }
            catch
            {
                // Allow manual interaction if site DOM differs.
            }
        }

        StatusTitleText.Text = $"{_activeEngine.DisplayName} Results";
        StatusDetailText.Text = string.Equals(_activeEngine.Id, AppSettings.EngineGoogleLens, StringComparison.OrdinalIgnoreCase)
            ? $"Default tab: {AppSettings.GetGoogleLensTabDisplayName(_settings.GoogleLensTab)}"
            : "Ready inside Bubble panel";
    }

    private void Core_NewWindowRequested(object? sender, CoreWebView2NewWindowRequestedEventArgs e)
    {
        e.Handled = true;
        if (!string.IsNullOrWhiteSpace(e.Uri))
        {
            OpenExternalUri(e.Uri);
        }
    }

    private void SetLoadingState(string detail)
    {
        StatusTitleText.Text = $"{_activeEngine.DisplayName} Search";
        StatusDetailText.Text = detail;
        LoadProgressBar.Visibility = Visibility.Visible;
    }

    private void ShowErrorState(string message)
    {
        LoadProgressBar.Visibility = Visibility.Collapsed;
        StatusTitleText.Text = "Search Interrupted";
        StatusDetailText.Text = "Offline or upload failed";
        ErrorMessageText.Text = message;
        ErrorOverlay.Visibility = Visibility.Visible;
    }

    private void PositionPanelSmartly(System.Drawing.Rectangle? sourceRect)
    {
        var cursorPoint = System.Windows.Forms.Control.MousePosition;
        var screen = sourceRect.HasValue
            ? Screen.FromRectangle(sourceRect.Value)
            : Screen.FromPoint(cursorPoint);

        var source = PresentationSource.FromVisual(this);
        var fromDevice = source?.CompositionTarget?.TransformFromDevice ?? Matrix.Identity;

        var workTopLeft = fromDevice.Transform(new System.Windows.Point(screen.WorkingArea.Left, screen.WorkingArea.Top));
        var workBottomRight = fromDevice.Transform(new System.Windows.Point(screen.WorkingArea.Right, screen.WorkingArea.Bottom));

        double workWidth = workBottomRight.X - workTopLeft.X;
        double workHeight = workBottomRight.Y - workTopLeft.Y;

        double targetWidth = Math.Clamp(workWidth * 0.36, 460, 620);
        targetWidth = Math.Min(targetWidth, Math.Max(MinWidth, workWidth - 32));

        double targetHeight = Math.Clamp(workHeight * 0.86, 540, 860);
        targetHeight = Math.Min(targetHeight, Math.Max(MinHeight, workHeight - 32));

        Width = targetWidth;
        Height = targetHeight;

        double targetLeft;
        switch (_settings.PanelDock)
        {
            case PanelDockSide.Left:
                targetLeft = workTopLeft.X + 20;
                break;

            case PanelDockSide.NearSelection when sourceRect.HasValue:
            {
                var cropTopLeft = fromDevice.Transform(new System.Windows.Point(sourceRect.Value.Left, sourceRect.Value.Top));
                var cropRight = fromDevice.Transform(new System.Windows.Point(sourceRect.Value.Right, sourceRect.Value.Bottom)).X;
                if (cropRight + 16 + Width <= workBottomRight.X - 12)
                {
                    targetLeft = cropRight + 16;
                }
                else if (cropTopLeft.X - 16 - Width >= workTopLeft.X + 12)
                {
                    targetLeft = cropTopLeft.X - 16 - Width;
                }
                else
                {
                    targetLeft = Math.Max(workTopLeft.X + 16, workBottomRight.X - Width - 20);
                }
                break;
            }

            default:
                targetLeft = Math.Max(workTopLeft.X + 16, workBottomRight.X - Width - 20);
                break;
        }

        Left = targetLeft;
        Top = workTopLeft.Y + Math.Max(16, (workHeight - targetHeight) / 2);

        UpdateResponsiveLayout();
    }

    private void Window_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        UpdateResponsiveLayout();
    }

    private void UpdateResponsiveLayout()
    {
        if (HotkeyChipBorder != null)
        {
            HotkeyChipBorder.Visibility = ActualWidth < 460
                ? Visibility.Collapsed
                : Visibility.Visible;
        }

        if (_isWebViewReady && LensWebView != null)
        {
            LensWebView.ZoomFactor = ActualWidth < 500 ? 0.9 : 1.0;
        }
    }

    private void ShowAndAnimate()
    {
        if (WindowState == WindowState.Minimized)
        {
            WindowState = WindowState.Normal;
        }

        if (!IsVisible)
        {
            if (SystemParameters.ClientAreaAnimation)
            {
                Opacity = 0;
                Show();
                var fade = new DoubleAnimation(0, 1, TimeSpan.FromMilliseconds(180))
                {
                    EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }
                };
                BeginAnimation(OpacityProperty, fade);
            }
            else
            {
                Opacity = 1;
                Show();
            }
        }

        Activate();
    }

    private void Header_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    private void PinToggle_Changed(object sender, RoutedEventArgs e)
    {
        bool pinned = PinToggle.IsChecked == true;
        Topmost = pinned;
        _settings.PanelAlwaysOnTop = pinned;
        _settings.Save();
    }

    private void SnipAgainButton_Click(object sender, RoutedEventArgs e)
    {
        RequestNewCapture?.Invoke(this, EventArgs.Empty);
    }

    private void SettingsHeaderButton_Click(object sender, RoutedEventArgs e)
    {
        RequestOpenSettings?.Invoke(this, EventArgs.Empty);
    }

    private async void PanelEngineCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_syncingEngineCombo) return;

        if (PanelEngineCombo.SelectedValue is string engineId && !string.IsNullOrWhiteSpace(engineId))
        {
            _activeEngine = _settings.ResolveEngine(engineId);
            _settings.SelectedEngineId = _activeEngine.Id;
            _settings.Save();

            if (_lastJpegBytes != null)
            {
                await RunSearchAsync(_lastJpegBytes, _activeEngine);
            }
        }
    }

    private void CopyImageButton_Click(object sender, RoutedEventArgs e)
    {
        if (_lastThumbnail == null) return;
        if (TryCopyImageToClipboard(_lastThumbnail))
        {
            StatusDetailText.Text = "Cropped image copied to clipboard";
        }
        else
        {
            StatusDetailText.Text = "Clipboard is busy — try again";
        }
    }

    public static bool TryCopyImageToClipboard(BitmapSource image)
    {
        for (int attempt = 0; attempt < 3; attempt++)
        {
            try
            {
                System.Windows.Clipboard.SetImage(image);
                return true;
            }
            catch
            {
                Thread.Sleep(50);
            }
        }
        return false;
    }

    private async void RetryButton_Click(object sender, RoutedEventArgs e)
    {
        if (_lastJpegBytes != null)
        {
            await RunSearchAsync(_lastJpegBytes, _activeEngine);
        }
    }

    private void OpenBrowserButton_Click(object sender, RoutedEventArgs e)
    {
        OpenExternalUri(_currentUrl);
    }

    private void MinimizeButton_Click(object sender, RoutedEventArgs e)
    {
        WindowState = WindowState.Minimized;
    }

    private void CloseButton_Click(object sender, RoutedEventArgs e)
    {
        Hide();
    }

    private void Window_KeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.Escape)
        {
            e.Handled = true;
            Hide();
        }
    }

    private void Window_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (!_allowClose)
        {
            e.Cancel = true;
            Hide();
        }
    }

    private static void OpenExternalUri(string uri)
    {
        try
        {
            Process.Start(new ProcessStartInfo(uri) { UseShellExecute = true });
        }
        catch
        {
            // Ignore browser launch failures cleanly.
        }
    }
}
