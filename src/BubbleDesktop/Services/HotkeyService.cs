using System.Runtime.InteropServices;
using System.Windows.Input;
using System.Windows.Interop;

namespace BubbleDesktop.Services;

public sealed class HotkeyService : IDisposable
{
    private const int WmHotkey = 0x0312;
    private const int HotkeyId = 0xB0B1;

    private const uint ModAlt = 0x0001;
    private const uint ModControl = 0x0002;
    private const uint ModShift = 0x0004;
    private const uint ModWin = 0x0008;
    private const uint ModNoRepeat = 0x4000;

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);

    private readonly HwndSource _hwndSource;
    private bool _isRegistered;
    private bool _disposed;

    public event EventHandler? HotkeyPressed;

    public HotkeyService()
    {
        var parameters = new HwndSourceParameters("BubbleDesktopHotkeySink")
        {
            Width = 0,
            Height = 0,
            PositionX = 0,
            PositionY = 0,
            WindowStyle = 0
        };

        _hwndSource = new HwndSource(parameters);
        _hwndSource.AddHook(WndProc);
    }

    public bool TryRegister(ModifierKeys modifiers, Key key)
    {
        Unregister();

        if (key == Key.None)
        {
            return false;
        }

        uint nativeModifiers = ModNoRepeat;
        if (modifiers.HasFlag(ModifierKeys.Alt)) nativeModifiers |= ModAlt;
        if (modifiers.HasFlag(ModifierKeys.Control)) nativeModifiers |= ModControl;
        if (modifiers.HasFlag(ModifierKeys.Shift)) nativeModifiers |= ModShift;
        if (modifiers.HasFlag(ModifierKeys.Windows)) nativeModifiers |= ModWin;

        uint vk = (uint)KeyInterop.VirtualKeyFromKey(key);
        _isRegistered = RegisterHotKey(_hwndSource.Handle, HotkeyId, nativeModifiers, vk);
        return _isRegistered;
    }

    public void Unregister()
    {
        if (_isRegistered && _hwndSource.Handle != IntPtr.Zero)
        {
            UnregisterHotKey(_hwndSource.Handle, HotkeyId);
            _isRegistered = false;
        }
    }

    private IntPtr WndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (msg == WmHotkey && wParam.ToInt32() == HotkeyId)
        {
            handled = true;
            HotkeyPressed?.Invoke(this, EventArgs.Empty);
        }
        return IntPtr.Zero;
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        Unregister();
        _hwndSource.RemoveHook(WndProc);
        _hwndSource.Dispose();
    }
}
