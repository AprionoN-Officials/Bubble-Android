using System.Drawing;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using BubbleDesktop.Models;
using BubbleDesktop.Services;

namespace BubbleDesktop.Views;

public enum OverlayOutcome
{
    Cancelled,
    Search,
    CopyImage,
    OpenSettings
}

public partial class SelectionOverlay : Window
{
    private enum DragMode { None, Creating, Moving, ResizeTL, ResizeTR, ResizeBL, ResizeBR }

    private readonly ScreenSnapshot _snapshot;
    private readonly AppSettings _settings;
    private readonly SolidColorBrush _accentBrush;

    private DragMode _dragMode = DragMode.None;
    private System.Windows.Point _startPoint;
    private Rect _activeDipRect = Rect.Empty;
    private Rect _dragStartRect = Rect.Empty;
    private readonly List<System.Windows.Point> _lassoPoints = new();
    private bool _isAdjusting;
    private bool _initializing = true;

    public Rectangle? SelectedPixelRect { get; private set; }
    public OverlayOutcome Outcome { get; private set; } = OverlayOutcome.Cancelled;
    public string SelectedEngineId { get; private set; }

    public SelectionOverlay(ScreenSnapshot snapshot, AppSettings settings)
    {
        InitializeComponent();
        _snapshot = snapshot;
        _settings = settings;
        SelectedEngineId = settings.ResolveEngine(settings.SelectedEngineId).Id;
        ScreenshotImage.Source = snapshot.OverlayBackground;

        _accentBrush = ParseAccentBrush(settings.SelectionAccentHex);
        ApplyVisualCustomization();

        ShapePicker.SelectedIndex = settings.SelectionShape switch
        {
            SelectionShape.Ellipse => 1,
            SelectionShape.Freeform => 2,
            _ => 0
        };

        EnginePicker.ItemsSource = settings.GetAllEngines();
        EnginePicker.SelectedValue = SelectedEngineId;
        _initializing = false;

        Loaded += OnLoaded;
    }

    private static SolidColorBrush ParseAccentBrush(string hex)
    {
        try
        {
            var color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(hex);
            return new SolidColorBrush(color);
        }
        catch
        {
            return new SolidColorBrush(System.Windows.Media.Color.FromRgb(0x21, 0x96, 0xF3));
        }
    }

    private void ApplyVisualCustomization()
    {
        byte alpha = (byte)Math.Clamp(Math.Round(_settings.OverlayDimOpacity * 255), 51, 204);
        ScrimPath.Fill = new SolidColorBrush(System.Windows.Media.Color.FromArgb(alpha, 0x0A, 0x0E, 0x17));

        SelectionOutlinePath.Stroke = _accentBrush;
        CornerTL.Stroke = _accentBrush;
        CornerTR.Stroke = _accentBrush;
        CornerBL.Stroke = _accentBrush;
        CornerBR.Stroke = _accentBrush;
        LassoLine.Stroke = _accentBrush;

        HandleTL.Stroke = _accentBrush;
        HandleTR.Stroke = _accentBrush;
        HandleBL.Stroke = _accentBrush;
        HandleBR.Stroke = _accentBrush;

        if (_settings.ToolbarPosition == OverlayToolbarPosition.Bottom)
        {
            TopToolbar.VerticalAlignment = VerticalAlignment.Bottom;
            TopToolbar.Margin = new Thickness(0, 0, 0, 24);
        }
        else
        {
            TopToolbar.VerticalAlignment = VerticalAlignment.Top;
            TopToolbar.Margin = new Thickness(0, 20, 0, 0);
        }
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        var source = PresentationSource.FromVisual(this);
        var fromDevice = source?.CompositionTarget?.TransformFromDevice ?? Matrix.Identity;

        var topLeft = fromDevice.Transform(new System.Windows.Point(_snapshot.VirtualBounds.Left, _snapshot.VirtualBounds.Top));
        var bottomRight = fromDevice.Transform(new System.Windows.Point(_snapshot.VirtualBounds.Right, _snapshot.VirtualBounds.Bottom));

        Left = topLeft.X;
        Top = topLeft.Y;
        Width = Math.Max(100, bottomRight.X - topLeft.X);
        Height = Math.Max(100, bottomRight.Y - topLeft.Y);

        ResetSelectionState();
        Activate();
        Focus();
    }

    private void ResetSelectionState()
    {
        _isAdjusting = false;
        _dragMode = DragMode.None;
        _activeDipRect = Rect.Empty;
        _lassoPoints.Clear();
        LassoLine.Points.Clear();
        LassoLine.Visibility = Visibility.Collapsed;

        ScrimPath.Data = new RectangleGeometry(new Rect(0, 0, ActualWidth, ActualHeight));
        SelectionOutlinePath.Visibility = Visibility.Collapsed;
        SetCornerVisibility(Visibility.Collapsed);
        SetHandleVisibility(Visibility.Collapsed);
        SizeBadge.Visibility = Visibility.Collapsed;
        ConfirmBar.Visibility = Visibility.Collapsed;
        TopToolbar.Opacity = 1.0;
    }

    private void UpdateSelectionVisuals(Rect rect)
    {
        _activeDipRect = rect;
        var full = new RectangleGeometry(new Rect(0, 0, ActualWidth, ActualHeight));
        Geometry cutout = _settings.SelectionShape == SelectionShape.Ellipse
            ? new EllipseGeometry(rect)
            : new RectangleGeometry(rect, 4, 4);

        ScrimPath.Data = new CombinedGeometry(GeometryCombineMode.Exclude, full, cutout);

        if (_settings.SelectionShape == SelectionShape.Ellipse ||
            _settings.FrameStyle == SelectionFrameStyle.FullBorder)
        {
            SelectionOutlinePath.Data = cutout;
            SelectionOutlinePath.StrokeThickness = 2;
            SelectionOutlinePath.Opacity = 1.0;
            SelectionOutlinePath.Visibility = Visibility.Visible;
            SetCornerVisibility(Visibility.Collapsed);
        }
        else
        {
            // Viewfinder corner brackets + subtle guide outline
            SelectionOutlinePath.Data = cutout;
            SelectionOutlinePath.StrokeThickness = 1;
            SelectionOutlinePath.Opacity = 0.45;
            SelectionOutlinePath.Visibility = Visibility.Visible;
            DrawViewfinderCorners(rect);
            SetCornerVisibility(Visibility.Visible);
        }

        if (_isAdjusting)
        {
            PositionHandles(rect);
            SetHandleVisibility(Visibility.Visible);
            PositionConfirmBar(rect);
            ConfirmBar.Visibility = Visibility.Visible;
        }
        else
        {
            SetHandleVisibility(Visibility.Collapsed);
            ConfirmBar.Visibility = Visibility.Collapsed;
        }

        if (_settings.ShowSelectionDimensions && rect.Width >= 8 && rect.Height >= 8)
        {
            var pixelRect = ToPixelRect(rect);
            SizeBadge.Visibility = Visibility.Visible;
            SizeText.Text = $"{pixelRect.Width} × {pixelRect.Height}";

            double badgeTop = Math.Max(8, rect.Top - 32);
            if (rect.Top < 40)
            {
                badgeTop = Math.Min(ActualHeight - 36, rect.Bottom + 8);
            }
            Canvas.SetLeft(SizeBadge, Math.Max(8, rect.Left));
            Canvas.SetTop(SizeBadge, badgeTop);
        }
        else
        {
            SizeBadge.Visibility = Visibility.Collapsed;
        }
    }

    private void DrawViewfinderCorners(Rect rect)
    {
        double len = Math.Min(22, Math.Min(rect.Width / 2.5, rect.Height / 2.5));
        len = Math.Max(6, len);

        CornerTL.Data = BuildCornerGeometry(
            new System.Windows.Point(rect.Left, rect.Top + len),
            new System.Windows.Point(rect.Left, rect.Top),
            new System.Windows.Point(rect.Left + len, rect.Top));

        CornerTR.Data = BuildCornerGeometry(
            new System.Windows.Point(rect.Right - len, rect.Top),
            new System.Windows.Point(rect.Right, rect.Top),
            new System.Windows.Point(rect.Right, rect.Top + len));

        CornerBL.Data = BuildCornerGeometry(
            new System.Windows.Point(rect.Left, rect.Bottom - len),
            new System.Windows.Point(rect.Left, rect.Bottom),
            new System.Windows.Point(rect.Left + len, rect.Bottom));

        CornerBR.Data = BuildCornerGeometry(
            new System.Windows.Point(rect.Right - len, rect.Bottom),
            new System.Windows.Point(rect.Right, rect.Bottom),
            new System.Windows.Point(rect.Right, rect.Bottom - len));
    }

    private static StreamGeometry BuildCornerGeometry(
        System.Windows.Point p1,
        System.Windows.Point p2,
        System.Windows.Point p3)
    {
        var geometry = new StreamGeometry();
        using (var ctx = geometry.Open())
        {
            ctx.BeginFigure(p1, isFilled: false, isClosed: false);
            ctx.LineTo(p2, isStroked: true, isSmoothJoin: true);
            ctx.LineTo(p3, isStroked: true, isSmoothJoin: true);
        }
        geometry.Freeze();
        return geometry;
    }

    public void RunVisualSelfTest()
    {
        var testRect = new Rect(101.4, 137.6, 224.8, 162.3);
        foreach (var shape in Enum.GetValues<SelectionShape>())
        {
            _settings.SelectionShape = shape;
            foreach (var style in Enum.GetValues<SelectionFrameStyle>())
            {
                _settings.FrameStyle = style;
                _isAdjusting = false;
                UpdateSelectionVisuals(testRect);
                _isAdjusting = true;
                UpdateSelectionVisuals(testRect);
            }
        }
        ResetSelectionState();
    }

    private void PositionHandles(Rect rect)
    {
        Canvas.SetLeft(HandleTL, rect.Left - 6); Canvas.SetTop(HandleTL, rect.Top - 6);
        Canvas.SetLeft(HandleTR, rect.Right - 6); Canvas.SetTop(HandleTR, rect.Top - 6);
        Canvas.SetLeft(HandleBL, rect.Left - 6); Canvas.SetTop(HandleBL, rect.Bottom - 6);
        Canvas.SetLeft(HandleBR, rect.Right - 6); Canvas.SetTop(HandleBR, rect.Bottom - 6);
    }

    private void PositionConfirmBar(Rect rect)
    {
        ConfirmBar.Measure(new System.Windows.Size(double.PositiveInfinity, double.PositiveInfinity));
        double barW = ConfirmBar.DesiredSize.Width;
        double barH = ConfirmBar.DesiredSize.Height;

        double topSafe = _settings.ToolbarPosition == OverlayToolbarPosition.Top ? 74 : 12;
        double bottomSafe = _settings.ToolbarPosition == OverlayToolbarPosition.Bottom ? ActualHeight - 78 : ActualHeight - 12;

        double left = Math.Clamp(rect.Left + (rect.Width - barW) / 2, 12, Math.Max(12, ActualWidth - barW - 12));
        double top = rect.Bottom + 12;
        if (top + barH > bottomSafe)
        {
            top = Math.Max(topSafe, rect.Top - barH - 12);
        }
        Canvas.SetLeft(ConfirmBar, left);
        Canvas.SetTop(ConfirmBar, Math.Clamp(top, topSafe, Math.Max(topSafe, bottomSafe - barH)));
    }

    private void SetCornerVisibility(Visibility v)
    {
        CornerTL.Visibility = v;
        CornerTR.Visibility = v;
        CornerBL.Visibility = v;
        CornerBR.Visibility = v;
    }

    private void SetHandleVisibility(Visibility v)
    {
        HandleTL.Visibility = v;
        HandleTR.Visibility = v;
        HandleBL.Visibility = v;
        HandleBR.Visibility = v;
    }

    private Rectangle ToPixelRect(Rect dipRect)
    {
        double scaleX = _snapshot.FullBitmap.Width / Math.Max(1.0, ActualWidth);
        double scaleY = _snapshot.FullBitmap.Height / Math.Max(1.0, ActualHeight);

        int x = (int)Math.Round(dipRect.Left * scaleX);
        int y = (int)Math.Round(dipRect.Top * scaleY);
        int w = (int)Math.Round(dipRect.Width * scaleX);
        int h = (int)Math.Round(dipRect.Height * scaleY);

        return new Rectangle(x, y, w, h);
    }

    private DragMode HitTestAdjustMode(System.Windows.Point p)
    {
        const double hit = 14;
        if ((p - _activeDipRect.TopLeft).Length <= hit) return DragMode.ResizeTL;
        if ((p - _activeDipRect.TopRight).Length <= hit) return DragMode.ResizeTR;
        if ((p - _activeDipRect.BottomLeft).Length <= hit) return DragMode.ResizeBL;
        if ((p - _activeDipRect.BottomRight).Length <= hit) return DragMode.ResizeBR;
        if (_activeDipRect.Contains(p)) return DragMode.Moving;
        return DragMode.Creating;
    }

    private void RootGrid_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (TopToolbar.IsMouseOver || ConfirmBar.IsMouseOver ||
            ShapePicker.IsDropDownOpen || EnginePicker.IsDropDownOpen)
        {
            return;
        }

        _startPoint = e.GetPosition(RootGrid);

        if (_isAdjusting)
        {
            _dragMode = HitTestAdjustMode(_startPoint);
            _dragStartRect = _activeDipRect;
            if (_dragMode == DragMode.Creating)
            {
                _isAdjusting = false;
                ConfirmBar.Visibility = Visibility.Collapsed;
                SetHandleVisibility(Visibility.Collapsed);
            }
        }
        else
        {
            _dragMode = DragMode.Creating;
        }

        TopToolbar.Opacity = 0.25;
        RootGrid.CaptureMouse();

        if (_dragMode == DragMode.Creating)
        {
            if (_settings.SelectionShape == SelectionShape.Freeform)
            {
                _lassoPoints.Clear();
                _lassoPoints.Add(_startPoint);
                LassoLine.Points.Clear();
                LassoLine.Points.Add(_startPoint);
                LassoLine.Visibility = Visibility.Visible;
            }
            else
            {
                LassoLine.Visibility = Visibility.Collapsed;
                UpdateSelectionVisuals(new Rect(_startPoint, _startPoint));
            }
        }
    }

    private void RootGrid_MouseMove(object sender, System.Windows.Input.MouseEventArgs e)
    {
        var current = e.GetPosition(RootGrid);

        if (_dragMode == DragMode.None)
        {
            if (_isAdjusting && !TopToolbar.IsMouseOver && !ConfirmBar.IsMouseOver)
            {
                var mode = HitTestAdjustMode(current);
                Cursor = mode switch
                {
                    DragMode.ResizeTL or DragMode.ResizeBR => System.Windows.Input.Cursors.SizeNWSE,
                    DragMode.ResizeTR or DragMode.ResizeBL => System.Windows.Input.Cursors.SizeNESW,
                    DragMode.Moving => System.Windows.Input.Cursors.SizeAll,
                    _ => System.Windows.Input.Cursors.Cross
                };
            }
            else
            {
                Cursor = System.Windows.Input.Cursors.Cross;
            }
            return;
        }

        if (_dragMode == DragMode.Creating)
        {
            if (_settings.SelectionShape == SelectionShape.Freeform)
            {
                _lassoPoints.Add(current);
                LassoLine.Points.Add(current);
                var bounds = ComputeBounds(_lassoPoints);
                UpdateSelectionVisuals(bounds);
            }
            else
            {
                UpdateSelectionVisuals(MakeNormalizedRect(_startPoint, current));
            }
            return;
        }

        double dx = current.X - _startPoint.X;
        double dy = current.Y - _startPoint.Y;
        var r = _dragStartRect;

        switch (_dragMode)
        {
            case DragMode.Moving:
            {
                double nx = Math.Clamp(r.Left + dx, 0, Math.Max(0, ActualWidth - r.Width));
                double ny = Math.Clamp(r.Top + dy, 0, Math.Max(0, ActualHeight - r.Height));
                UpdateSelectionVisuals(new Rect(nx, ny, r.Width, r.Height));
                break;
            }
            case DragMode.ResizeTL:
                UpdateSelectionVisuals(MakeNormalizedRect(current, r.BottomRight));
                break;
            case DragMode.ResizeTR:
                UpdateSelectionVisuals(MakeNormalizedRect(current, r.BottomLeft));
                break;
            case DragMode.ResizeBL:
                UpdateSelectionVisuals(MakeNormalizedRect(current, r.TopRight));
                break;
            case DragMode.ResizeBR:
                UpdateSelectionVisuals(MakeNormalizedRect(current, r.TopLeft));
                break;
        }
    }

    private void RootGrid_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if (_dragMode == DragMode.None) return;

        var finishedMode = _dragMode;
        _dragMode = DragMode.None;
        TopToolbar.Opacity = 1.0;
        RootGrid.ReleaseMouseCapture();
        LassoLine.Visibility = Visibility.Collapsed;

        var pixelRect = ToPixelRect(_activeDipRect);
        if (pixelRect.Width < 16 || pixelRect.Height < 16)
        {
            ResetSelectionState();
            return;
        }

        if (finishedMode == DragMode.Creating && _settings.SnapConfirmMode == SnapConfirmMode.Instant)
        {
            CommitOutcome(OverlayOutcome.Search);
        }
        else
        {
            _isAdjusting = true;
            UpdateSelectionVisuals(_activeDipRect);
        }
    }

    private void CommitOutcome(OverlayOutcome outcome)
    {
        var pixelRect = ToPixelRect(_activeDipRect);
        if (pixelRect.Width < 16 || pixelRect.Height < 16)
        {
            ResetSelectionState();
            return;
        }

        SelectedPixelRect = pixelRect;
        Outcome = outcome;
        DialogResult = true;
        Close();
    }

    private void ConfirmSearchBtn_Click(object sender, RoutedEventArgs e) => CommitOutcome(OverlayOutcome.Search);

    private void ConfirmCopyBtn_Click(object sender, RoutedEventArgs e) => CommitOutcome(OverlayOutcome.CopyImage);

    private void ConfirmResetBtn_Click(object sender, RoutedEventArgs e) => ResetSelectionState();

    private void RootGrid_MouseRightButtonUp(object sender, MouseButtonEventArgs e) => CancelSelection();

    private void ShapePicker_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;
        if (ShapePicker.SelectedItem is ComboBoxItem item &&
            Enum.TryParse<SelectionShape>(item.Tag?.ToString(), out var shape))
        {
            _settings.SelectionShape = shape;
            _settings.Save();
            if (!_activeDipRect.IsEmpty)
            {
                UpdateSelectionVisuals(_activeDipRect);
            }
        }
    }

    private void EnginePicker_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_initializing) return;
        if (EnginePicker.SelectedValue is string engineId && !string.IsNullOrWhiteSpace(engineId))
        {
            SelectedEngineId = engineId;
            _settings.SelectedEngineId = engineId;
            _settings.Save();
        }
    }

    private void SettingsBtn_Click(object sender, RoutedEventArgs e)
    {
        Outcome = OverlayOutcome.OpenSettings;
        SelectedPixelRect = null;
        DialogResult = false;
        Close();
    }

    private void CancelBtn_Click(object sender, RoutedEventArgs e) => CancelSelection();

    private void Window_KeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.Escape)
        {
            e.Handled = true;
            CancelSelection();
        }
        else if (e.Key == Key.Enter && _isAdjusting && !_activeDipRect.IsEmpty)
        {
            e.Handled = true;
            CommitOutcome(OverlayOutcome.Search);
        }
    }

    private void CancelSelection()
    {
        if (_dragMode != DragMode.None)
        {
            _dragMode = DragMode.None;
            TopToolbar.Opacity = 1.0;
            RootGrid.ReleaseMouseCapture();
        }
        SelectedPixelRect = null;
        Outcome = OverlayOutcome.Cancelled;
        DialogResult = false;
        Close();
    }

    private static Rect MakeNormalizedRect(System.Windows.Point a, System.Windows.Point b)
    {
        double x = Math.Min(a.X, b.X);
        double y = Math.Min(a.Y, b.Y);
        double w = Math.Abs(a.X - b.X);
        double h = Math.Abs(a.Y - b.Y);
        return new Rect(x, y, w, h);
    }

    private static Rect ComputeBounds(List<System.Windows.Point> pts)
    {
        double minX = double.MaxValue, minY = double.MaxValue;
        double maxX = double.MinValue, maxY = double.MinValue;
        foreach (var p in pts)
        {
            if (p.X < minX) minX = p.X;
            if (p.Y < minY) minY = p.Y;
            if (p.X > maxX) maxX = p.X;
            if (p.Y > maxY) maxY = p.Y;
        }
        return new Rect(minX, minY, Math.Max(1, maxX - minX), Math.Max(1, maxY - minY));
    }
}
