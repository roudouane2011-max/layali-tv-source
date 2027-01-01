using System.Windows;
using LibVLCSharp.Shared;

namespace Layali.Desktop;

public partial class MainWindow : Window
{
    private LibVLC? _libVlc;
    private MediaPlayer? _mediaPlayer;
    private Media? _currentMedia;

    public MainWindow()
    {
        InitializeComponent();

        try
        {
            Core.Initialize();
            _libVlc = new LibVLC("--no-video-title-show");
            _mediaPlayer = new MediaPlayer(_libVlc);
            VideoSurface.MediaPlayer = _mediaPlayer;
            EngineStatusText.Text = $"LibVLC initialized · {Core.Version}";
            PlaybackStatusText.Text = "Player engine initialized";
        }
        catch (Exception ex)
        {
            EngineStatusText.Text = "Engine initialization failed";
            PlaybackStatusText.Text = ex.Message;
            MessageBox.Show(this, ex.Message, "LAYALI TV — Player initialization", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void PlayButton_Click(object sender, RoutedEventArgs e)
    {
        if (_libVlc is null || _mediaPlayer is null)
        {
            PlaybackStatusText.Text = "The playback engine is unavailable.";
            return;
        }

        var input = MediaUrlTextBox.Text.Trim();
        if (!Uri.TryCreate(input, UriKind.Absolute, out var uri) ||
            (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps))
        {
            PlaybackStatusText.Text = "Enter a valid HTTP or HTTPS media URL.";
            return;
        }

        try
        {
            _mediaPlayer.Stop();
            _currentMedia?.Dispose();
            _currentMedia = new Media(_libVlc, uri);
            var started = _mediaPlayer.Play(_currentMedia);
            PlaybackStatusText.Text = started
                ? "Playback request sent to LibVLC."
                : "LibVLC did not start playback. Check the stream and network.";
        }
        catch (Exception ex)
        {
            PlaybackStatusText.Text = $"Playback error: {ex.Message}";
        }
    }

    private void StopButton_Click(object sender, RoutedEventArgs e)
    {
        _mediaPlayer?.Stop();
        _currentMedia?.Dispose();
        _currentMedia = null;
        PlaybackStatusText.Text = "Playback stopped.";
    }

    protected override void OnClosed(EventArgs e)
    {
        _mediaPlayer?.Stop();
        VideoSurface.MediaPlayer = null;
        _currentMedia?.Dispose();
        _mediaPlayer?.Dispose();
        _libVlc?.Dispose();
        base.OnClosed(e);
    }
}
