using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace Layali.Desktop;

public sealed class SourceDialog : Window
{
    private readonly ComboBox _type = new() { Width = 180 };
    private readonly TextBox _name = Field("My playlist");
    private readonly TextBox _url = Field("https://example.com/playlist.m3u");
    private readonly TextBox _host = Field("https://provider.example:8080");
    private readonly TextBox _user = Field("");
    private readonly PasswordBox _pass = new() { Height = 38, Padding = new Thickness(10), Background = Brush("#0C0E12"), Foreground = Brushes.White, BorderBrush = Brush("#343943") };

    public PlaylistSource? Result { get; private set; }

    public SourceDialog()
    {
        Title = "Add source · LAYALI TV";
        Width = 520; Height = 570; WindowStartupLocation = WindowStartupLocation.CenterOwner;
        ResizeMode = ResizeMode.NoResize; Background = Brush("#11141A"); Foreground = Brushes.White;
        _type.Items.Add("M3U / M3U8 URL"); _type.Items.Add("Xtream Codes");
        _type.SelectedIndex = 0; _type.SelectionChanged += (_, _) => UpdateFields();
        var root = new StackPanel { Margin = new Thickness(28) };
        root.Children.Add(new TextBlock { Text = "ADD IPTV SOURCE", Foreground = Brush("#D6B15E"), FontSize = 11, Margin = new Thickness(0,0,0,12) });
        root.Children.Add(Label("Connection type")); root.Children.Add(_type);
        root.Children.Add(Label("Display name")); root.Children.Add(_name);
        root.Children.Add(Label("M3U playlist URL")); root.Children.Add(_url);
        root.Children.Add(Label("Server / Host")); root.Children.Add(_host);
        root.Children.Add(Label("Username")); root.Children.Add(_user);
        root.Children.Add(Label("Password")); root.Children.Add(_pass);
        var note = new TextBlock { Text = "Your source details are encrypted locally for this Windows user. Never share your playlist URL or credentials.", Foreground = Brush("#9298A3"), TextWrapping = TextWrapping.Wrap, FontSize = 11, Margin = new Thickness(0,16,0,18) };
        root.Children.Add(note);
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
        var cancel = new Button { Content = "Cancel", Margin = new Thickness(0,0,8,0), Padding = new Thickness(18,9,18,9) };
        cancel.Click += (_, _) => { DialogResult = false; };
        var save = new Button { Content = "SAVE SOURCE", Background = Brush("#8D7137"), BorderBrush = Brush("#D6B15E"), Padding = new Thickness(20,9,20,9) };
        save.Click += (_, _) => SaveSource();
        buttons.Children.Add(cancel); buttons.Children.Add(save); root.Children.Add(buttons);
        Content = new ScrollViewer { Content = root, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        UpdateFields();
    }

    private void SaveSource()
    {
        var xtream = _type.SelectedIndex == 1;
        var source = new PlaylistSource
        {
            Name = string.IsNullOrWhiteSpace(_name.Text) ? (xtream ? "Xtream source" : "M3U source") : _name.Text.Trim(),
            Type = xtream ? "Xtream" : "M3U",
            Url = _url.Text.Trim(),
            Host = _host.Text.Trim(),
            Username = _user.Text.Trim(),
            Password = _pass.Password,
            UpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };
        if (xtream && (string.IsNullOrWhiteSpace(source.Host) || string.IsNullOrWhiteSpace(source.Username) || string.IsNullOrEmpty(source.Password)))
        { MessageBox.Show(this, "Enter server, username and password.", "Missing information", MessageBoxButton.OK, MessageBoxImage.Warning); return; }
        if (!xtream && (!Uri.TryCreate(source.Url, UriKind.Absolute, out var uri) || (uri.Scheme != "https" && uri.Scheme != "http")))
        { MessageBox.Show(this, "Enter a valid HTTP(S) M3U URL.", "Invalid URL", MessageBoxButton.OK, MessageBoxImage.Warning); return; }
        if (xtream && !source.Host.StartsWith("http", StringComparison.OrdinalIgnoreCase)) source.Host = "http://" + source.Host;
        Result = source; DialogResult = true;
    }

    private void UpdateFields()
    {
        var xtream = _type.SelectedIndex == 1;
        _url.IsEnabled = !xtream; _host.IsEnabled = xtream; _user.IsEnabled = xtream; _pass.IsEnabled = xtream;
        _url.Opacity = xtream ? .35 : 1; _host.Opacity = xtream ? 1 : .35;
    }

    private static TextBox Field(string value) => new() { Text = value, Height = 38, Padding = new Thickness(10), Background = Brush("#0C0E12"), Foreground = Brushes.White, BorderBrush = Brush("#343943"), Margin = new Thickness(0,4,0,8) };
    private static TextBlock Label(string value) => new() { Text = value, Foreground = Brush("#AEB3BC"), FontSize = 11, Margin = new Thickness(0,9,0,0) };
    private static SolidColorBrush Brush(string color) => new((Color)ColorConverter.ConvertFromString(color));
}
