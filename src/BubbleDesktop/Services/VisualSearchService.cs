using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Web;
using BubbleDesktop.Models;
using Microsoft.Web.WebView2.Core;

namespace BubbleDesktop.Services;

public static class VisualSearchService
{
    public const string LensUploadEndpoint = "https://lens.google.com/v3/upload";
    public const string LensHomeUrl = "https://lens.google.com/";
    public const string YandexUploadEndpoint = "https://yandex.com/images-apphost/image-download?cbird=111&images_avatars_size=preview&images_avatars_namespace=images-cbir";
    public const string YandexHomeUrl = "https://yandex.com/images/";
    public const string TinEyeHomeUrl = "https://tineye.com/";
    public const string BingUploadEndpoint = "https://www.bing.com/images/search?view=detailv2&iss=sbiupload&FORM=SBIHMP";
    public const string BingHomeUrl = "https://www.bing.com/visualsearch";

    private static readonly HttpClient ApiClient = CreateApiClient();

    private static HttpClient CreateApiClient()
    {
        var handler = new HttpClientHandler
        {
            AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate
        };
        var client = new HttpClient(handler)
        {
            Timeout = TimeSpan.FromSeconds(18)
        };
        client.DefaultRequestHeaders.TryAddWithoutValidation(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        return client;
    }

    public static (CoreWebView2WebResourceRequest Request, MemoryStream Stream) CreateGoogleLensUploadRequest(
        CoreWebView2Environment environment,
        byte[] jpegBytes)
    {
        var url = $"{LensUploadEndpoint}?st={DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}";
        return CreateMultipartFileRequest(environment, url, "encoded_image", "bubble-capture.jpg", jpegBytes);
    }

    public static (CoreWebView2WebResourceRequest Request, MemoryStream Stream) CreateBingUploadRequest(
        CoreWebView2Environment environment,
        byte[] jpegBytes)
    {
        var boundary = "----BubbleDesktopBingBoundary" + Guid.NewGuid().ToString("N");
        var base64 = Convert.ToBase64String(jpegBytes);
        var ms = new MemoryStream();

        void WriteUtf8(string text)
        {
            var bytes = Encoding.UTF8.GetBytes(text);
            ms.Write(bytes, 0, bytes.Length);
        }

        WriteUtf8($"--{boundary}\r\n");
        WriteUtf8("Content-Disposition: form-data; name=\"imageBin\"\r\n\r\n");
        WriteUtf8(base64);
        WriteUtf8("\r\n");
        WriteUtf8($"--{boundary}--\r\n");
        ms.Position = 0;

        var headers = $"Content-Type: multipart/form-data; boundary={boundary}";
        var request = environment.CreateWebResourceRequest(BingUploadEndpoint, "POST", ms, headers);
        return (request, ms);
    }

    public static (CoreWebView2WebResourceRequest Request, MemoryStream Stream) CreateCustomMultipartUploadRequest(
        CoreWebView2Environment environment,
        CustomSearchEngine engine,
        byte[] jpegBytes)
    {
        var field = string.IsNullOrWhiteSpace(engine.FormFieldName) ? "file" : engine.FormFieldName.Trim();
        return CreateMultipartFileRequest(environment, engine.Url.Trim(), field, "bubble-capture.jpg", jpegBytes);
    }

    public static async Task<string> UploadToYandexAndGetSearchUrlAsync(
        byte[] jpegBytes,
        CancellationToken cancellationToken = default)
    {
        using var content = new ByteArrayContent(jpegBytes);
        content.Headers.ContentType = MediaTypeHeaderValue.Parse("image/jpeg");

        using var response = await ApiClient.PostAsync(YandexUploadEndpoint, content, cancellationToken);
        response.EnsureSuccessStatusCode();

        var json = await response.Content.ReadAsStringAsync(cancellationToken);
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;

        var cbirId = root.TryGetProperty("cbir_id", out var idProp) ? idProp.GetString() : null;
        var imageUrl = root.TryGetProperty("url", out var urlProp) ? urlProp.GetString() : null;

        if (string.IsNullOrWhiteSpace(imageUrl))
        {
            throw new InvalidOperationException("Yandex did not return an uploaded image URL.");
        }

        var query = $"rpt=imageview&url={Uri.EscapeDataString(imageUrl)}";
        if (!string.IsNullOrWhiteSpace(cbirId))
        {
            query += $"&cbir_id={Uri.EscapeDataString(cbirId)}";
        }
        return $"https://yandex.com/images/search?{query}";
    }

    public static string BuildWebFileInputInjectScript(byte[] jpegBytes, bool autoSubmitForm = false)
    {
        var b64 = Convert.ToBase64String(jpegBytes);
        var submitFlag = autoSubmitForm ? "true" : "false";
        return $$"""
        (function() {
            const input = document.querySelector('input[type="file"]');
            if (!input) return 'NO_INPUT';
            const bin = atob('{{b64}}');
            const arr = new Uint8Array(bin.length);
            for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
            const file = new File([arr], 'bubble-capture.jpg', { type: 'image/jpeg' });
            const dt = new DataTransfer();
            dt.items.add(file);
            input.files = dt.files;
            input.dispatchEvent(new Event('input', { bubbles: true }));
            input.dispatchEvent(new Event('change', { bubbles: true }));
            if ({{submitFlag}} && input.form) {
                setTimeout(() => {
                    try {
                        const submitBtn = input.form.querySelector('button[type="submit"], input[type="submit"]');
                        if (submitBtn) submitBtn.click();
                        else input.form.submit();
                    } catch (_) {}
                }, 350);
            }
            return 'SUBMITTED';
        })();
        """;
    }

    public static string? TryRewriteGoogleLensTabUrl(string uri, GoogleLensDefaultTab preferredTab)
    {
        if (preferredTab == GoogleLensDefaultTab.All)
        {
            return null;
        }

        if (!Uri.TryCreate(uri, UriKind.Absolute, out var parsed))
        {
            return null;
        }

        if (!parsed.Host.Contains("google.", StringComparison.OrdinalIgnoreCase) ||
            !parsed.AbsolutePath.Equals("/search", StringComparison.OrdinalIgnoreCase))
        {
            return null;
        }

        var query = HttpUtility.ParseQueryString(parsed.Query);
        if (string.IsNullOrEmpty(query["vsrid"]))
        {
            return null;
        }

        string desiredUdm = preferredTab switch
        {
            GoogleLensDefaultTab.VisualMatches => "44",
            GoogleLensDefaultTab.ExactMatches => "48",
            _ => "26"
        };

        if (string.Equals(query["udm"], desiredUdm, StringComparison.Ordinal))
        {
            return null;
        }

        query["udm"] = desiredUdm;

        var builder = new UriBuilder(parsed)
        {
            Query = query.ToString()
        };
        return builder.Uri.AbsoluteUri;
    }

    private static (CoreWebView2WebResourceRequest Request, MemoryStream Stream) CreateMultipartFileRequest(
        CoreWebView2Environment environment,
        string url,
        string fieldName,
        string fileName,
        byte[] jpegBytes)
    {
        var boundary = "----BubbleDesktopBoundary" + Guid.NewGuid().ToString("N");
        var ms = new MemoryStream();

        void WriteUtf8(string text)
        {
            var bytes = Encoding.UTF8.GetBytes(text);
            ms.Write(bytes, 0, bytes.Length);
        }

        WriteUtf8($"--{boundary}\r\n");
        WriteUtf8($"Content-Disposition: form-data; name=\"{fieldName}\"; filename=\"{fileName}\"\r\n");
        WriteUtf8("Content-Type: image/jpeg\r\n\r\n");
        ms.Write(jpegBytes, 0, jpegBytes.Length);
        WriteUtf8("\r\n");
        WriteUtf8($"--{boundary}--\r\n");
        ms.Position = 0;

        var headers = $"Content-Type: multipart/form-data; boundary={boundary}";
        var request = environment.CreateWebResourceRequest(url, "POST", ms, headers);
        return (request, ms);
    }
}
