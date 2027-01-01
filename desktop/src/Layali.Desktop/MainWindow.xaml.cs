using System.Collections.ObjectModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using LibVLCSharp.Shared;
using Microsoft.Win32;

namespace Layali.Desktop;

public partial class MainWindow : Window
{
    private readonly DesktopState _state;
    private readonly ObservableCollection<PlaylistSource> _sources = [];
    private readonly List<ChannelItem> _allChannels = [];
    private readonly ObservableCollection<ChannelItem> _visibleChannels = [];
    private readonly SupabaseSyncService _sync;
    private LibVLC? _libVlc;
    private MediaPlayer? _mediaPlayer;
    private Media? _currentMedia;
    private CancellationTokenSource? _operationCts;
    private bool _loading;

    public MainWindow()
    {
        InitializeComponent();
        _state = DesktopStore.Load();
        _sync = new SupabaseSyncService(_state);
        SourcesList.ItemsSource = _sources;
        ChannelGrid.ItemsSource = _visibleChannels;
        foreach (var source in _state.Sources) _sources.Add(source);
        try
        {
            Core.Initialize();
            _libVlc = new LibVLC("--no-video-title-show");
            _mediaPlayer = new MediaPlayer(_libVlc);
            VideoSurface.MediaPlayer = _mediaPlayer;
            EngineStatusText.Text = $"Video engine ready · LibVLC {_libVlc.Version}";
        }
        catch (Exception ex)
        {
            EngineStatusText.Text = "Video engine unavailable";
            PlaybackStatusText.Text = ex.Message;
        }
        UpdateAccountLabel();
        if (_sources.Count > 0) SourcesList.SelectedIndex = 0;
        FooterStatusText.Text = "Local library loaded · " + _sources.Count + " source(s)";
    }

    private async void AddSource_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new SourceDialog { Owner = this };
        if (dialog.ShowDialog() != true || dialog.Result is null) return;
        _sources.Add(dialog.Result); SaveSources(); SourcesList.SelectedItem = dialog.Result;
        await LoadSourceAsync(dialog.Result);
    }

    private async void ImportFile_Click(object sender, RoutedEventArgs e)
    {
        var picker = new OpenFileDialog { Filter = "M3U playlists (*.m3u;*.m3u8;*.txt)|*.m3u;*.m3u8;*.txt|All files (*.*)|*.*", Title = "Import an M3U playlist" };
        if (picker.ShowDialog(this) != true) return;
        var source = new PlaylistSource { Name = Path.GetFileNameWithoutExtension(picker.FileName), Type = "M3U", Url = picker.FileName, IsLocalFile = true };
        _sources.Add(source); SaveSources(); SourcesList.SelectedItem = source;
        await LoadSourceAsync(source);
    }

    private async void SourcesList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_loading || SourcesList.SelectedItem is not PlaylistSource source) return;
        _state.LastSourceId = source.Id; DesktopStore.Save(_state);
        await LoadSourceAsync(source);
    }

    private async Task LoadSourceAsync(PlaylistSource source)
    {
        if (_loading) return;
        _loading = true; _operationCts?.Cancel(); _operationCts?.Dispose(); _operationCts = new CancellationTokenSource();
        var token = _operationCts.Token;
        FooterStatusText.Text = $"Loading {source.SafeLabel}…"; PlaybackStatusText.Text = "Loading playlist…";
        try
        {
            var progress = new Progress<string>(s => FooterStatusText.Text = s);
            var list = File.Exists(source.Url)
                ? await PlaylistService.LoadFileAsync(source.Url, source, token, progress)
                : await PlaylistService.LoadAsync(source, token, progress);
            _allChannels.RemoveAll(c => c.SourceId == source.Id); _allChannels.AddRange(list);
            ApplyFilters(); ChannelCountText.Text = $"{list.Count:N0} channels · {source.SafeLabel}";
            PlaybackStatusText.Text = "Playlist ready"; FooterStatusText.Text = $"Loaded {list.Count:N0} items from {source.SafeLabel}";
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            PlaybackStatusText.Text = "Playlist load failed"; FooterStatusText.Text = ex.Message;
            MessageBox.Show(this, ex.Message, "Playlist error", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally { _loading = false; }
    }

    private async void RefreshSelected_Click(object sender, RoutedEventArgs e)
    {
        if (SourcesList.SelectedItem is PlaylistSource source) await LoadSourceAsync(source);
    }

    private void RemoveSource_Click(object sender, RoutedEventArgs e)
    {
        if (SourcesList.SelectedItem is not PlaylistSource source) return;
        if (MessageBox.Show(this, $"Remove '{source.SafeLabel}' from this PC?", "Remove source", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes) return;
        _sources.Remove(source); _allChannels.RemoveAll(c => c.SourceId == source.Id); SaveSources(); ApplyFilters();
        if (_sources.Count > 0) SourcesList.SelectedIndex = 0;
        else { _visibleChannels.Clear(); ChannelCountText.Text = "No playlist loaded"; }
    }

    private void SaveSources() { _state.Sources = _sources.ToList(); DesktopStore.Save(_state); }

    private void ApplyFilters()
    {
        if (ChannelGrid is null || SearchBox is null || CategoryBox is null) return;
        var query = SearchBox.Text?.Trim() ?? "";
        var category = (CategoryBox.SelectedItem as ComboBoxItem)?.Content?.ToString() ?? "All content";
        var selectedSource = SourcesList.SelectedItem as PlaylistSource;
        var filtered = _allChannels.Where(c =>
            (selectedSource is null || c.SourceId == selectedSource.Id) &&
            (category == "All content" || category == "Live TV" && c.Type == "Live" || category == "Movies" && c.Type == "Movies" || category == "Series" && c.Type == "Series") &&
            (query.Length == 0 || c.Name.Contains(query, StringComparison.CurrentCultureIgnoreCase) || c.Group.Contains(query, StringComparison.CurrentCultureIgnoreCase)))
            .Take(20_000).ToList();
        _visibleChannels.Clear(); foreach (var item in filtered) _visibleChannels.Add(item);
        ChannelCountText.Text = $"{filtered.Count:N0} shown · {_allChannels.Count:N0} total";
    }

    private void SearchBox_TextChanged(object sender, TextChangedEventArgs e) => ApplyFilters();
    private void CategoryBox_SelectionChanged(object sender, SelectionChangedEventArgs e) { if (IsLoaded) ApplyFilters(); }
    private void ChannelGrid_MouseDoubleClick(object sender, MouseButtonEventArgs e) => PlaySelected();
    private void PlaySelected_Click(object sender, RoutedEventArgs e) => PlaySelected();

    private void PlaySelected()
    {
        if (ChannelGrid.SelectedItem is not ChannelItem channel) return;
        if (_mediaPlayer is null || _libVlc is null) { PlaybackStatusText.Text = "Video engine is not available."; return; }
        try
        {
            _mediaPlayer.Stop(); _currentMedia?.Dispose(); _currentMedia = new Media(_libVlc, new Uri(channel.Url));
            PlaceholderOverlay.Visibility = Visibility.Collapsed;
            var started = _mediaPlayer.Play(_currentMedia); NowPlayingText.Text = channel.Name;
            _state.LastChannelName = channel.Name; _state.LastChannelUrl = channel.Url; DesktopStore.Save(_state);
            PlaybackStatusText.Text = started ? "Playback requested · " + channel.SourceName : "Stream could not be started.";
        }
        catch (Exception ex) { PlaybackStatusText.Text = "Playback error: " + ex.Message; }
    }

    private void StopButton_Click(object sender, RoutedEventArgs e)
    {
        _mediaPlayer?.Stop(); _currentMedia?.Dispose(); _currentMedia = null;
        PlaceholderOverlay.Visibility = Visibility.Visible; PlaybackStatusText.Text = "Playback stopped";
    }

    private async void PairButton_Click(object sender, RoutedEventArgs e)
    {
        using var cts = new CancellationTokenSource(TimeSpan.FromMinutes(10));
        FooterStatusText.Text = "Waiting for phone confirmation…";
        try
        {
            await _sync.PairWithPhoneAsync(code => Dispatcher.Invoke(() =>
                MessageBox.Show(this, $"Open LAYALI TV on your phone, choose Connect a device and enter this code:\n\n{code}\n\nThe code expires in about 10 minutes.",
                    "Connect this Windows PC", MessageBoxButton.OK, MessageBoxImage.Information)), cts.Token);
            UpdateAccountLabel(); FooterStatusText.Text = "This PC is connected to your LAYALI account.";
            MessageBox.Show(this, "This PC is now linked to your LAYALI account.", "Connected", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (Exception ex) { FooterStatusText.Text = ex.Message; MessageBox.Show(this, ex.Message, "Account connection", MessageBoxButton.OK, MessageBoxImage.Warning); }
    }

    private async void SyncButton_Click(object sender, RoutedEventArgs e)
    {
        if (!_sync.SignedIn) { MessageBox.Show(this, "Connect this PC to your LAYALI account using your phone first.", "Account required", MessageBoxButton.OK, MessageBoxImage.Information); return; }
        try
        {
            FooterStatusText.Text = "Synchronizing encrypted playlist sources…";
            var message = await _sync.SyncSourcesAsync(_state.Sources, CancellationToken.None);
            _sources.Clear(); foreach (var source in _state.Sources) _sources.Add(source);
            SaveSources(); FooterStatusText.Text = message;
            MessageBox.Show(this, message, "LAYALI sync", MessageBoxButton.OK, MessageBoxImage.Information);
            if (_sources.Count > 0) SourcesList.SelectedIndex = 0;
        }
        catch (Exception ex) { FooterStatusText.Text = "Sync failed"; MessageBox.Show(this, ex.Message, "LAYALI sync", MessageBoxButton.OK, MessageBoxImage.Warning); }
    }

    private void UpdateAccountLabel() => AccountText.Text = _sync.SignedIn ? (_state.SupabaseEmail ?? "CONNECTED") : "GUEST MODE";

    private void Window_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        _operationCts?.Cancel(); _operationCts?.Dispose(); _mediaPlayer?.Stop(); VideoSurface.MediaPlayer = null;
        _currentMedia?.Dispose(); _mediaPlayer?.Dispose(); _libVlc?.Dispose();
    }
}
