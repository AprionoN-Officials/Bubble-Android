using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Windows;
using System.Windows.Forms;
using System.Windows.Interop;
using System.Windows.Media.Imaging;

namespace BubbleDesktop.Services;

public sealed class ScreenSnapshot : IDisposable
{
    public Bitmap FullBitmap { get; }
    public Rectangle VirtualBounds { get; }
    public BitmapSource OverlayBackground { get; }

    public ScreenSnapshot(Bitmap fullBitmap, Rectangle virtualBounds, BitmapSource overlayBackground)
    {
        FullBitmap = fullBitmap;
        VirtualBounds = virtualBounds;
        OverlayBackground = overlayBackground;
    }

    public byte[] CropToJpeg(Rectangle pixelCropRect, out BitmapSource previewThumbnail)
    {
        var clamped = Rectangle.Intersect(
            pixelCropRect,
            new Rectangle(0, 0, FullBitmap.Width, FullBitmap.Height));

        if (clamped.Width < 16 || clamped.Height < 16)
        {
            throw new ArgumentException("Selected region is too small.");
        }

        using var cropped = FullBitmap.Clone(clamped, PixelFormat.Format24bppRgb);
        previewThumbnail = ScreenCaptureService.ToFrozenBitmapSource(cropped);

        using var ms = new MemoryStream();
        var jpegEncoder = ImageCodecInfo.GetImageEncoders()
            .First(c => c.FormatID == ImageFormat.Jpeg.Guid);
        using var encoderParams = new EncoderParameters(1);
        encoderParams.Param[0] = new EncoderParameter(Encoder.Quality, 90L);
        cropped.Save(ms, jpegEncoder, encoderParams);
        return ms.ToArray();
    }

    public void Dispose()
    {
        FullBitmap.Dispose();
    }
}

public static class ScreenCaptureService
{
    public static ScreenSnapshot CaptureVirtualScreen()
    {
        var bounds = SystemInformation.VirtualScreen;
        var bitmap = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format32bppArgb);

        using (var g = Graphics.FromImage(bitmap))
        {
            g.CopyFromScreen(
                bounds.Left,
                bounds.Top,
                0,
                0,
                new System.Drawing.Size(bounds.Width, bounds.Height),
                CopyPixelOperation.SourceCopy);
        }

        var source = ToFrozenBitmapSource(bitmap);
        return new ScreenSnapshot(bitmap, bounds, source);
    }

    public static BitmapSource ToFrozenBitmapSource(Bitmap bitmap)
    {
        var hBitmap = bitmap.GetHbitmap();
        try
        {
            var source = Imaging.CreateBitmapSourceFromHBitmap(
                hBitmap,
                IntPtr.Zero,
                Int32Rect.Empty,
                BitmapSizeOptions.FromEmptyOptions());
            source.Freeze();
            return source;
        }
        finally
        {
            DeleteObject(hBitmap);
        }
    }

    [System.Runtime.InteropServices.DllImport("gdi32.dll")]
    private static extern bool DeleteObject(IntPtr hObject);
}
