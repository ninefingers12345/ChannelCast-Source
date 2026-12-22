using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Drawing;
using System.Net;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

internal sealed class Player : Form
{
    public sealed class Entry
    {
        public string id { get; set; }
        public string label { get; set; }
        public string kind { get; set; }
        public string resolution { get; set; }
        public long durationMs { get; set; }
        public long startsAt { get; set; }
        public long endsAt { get; set; }
        public long resumeMs { get; set; }
        public string programme { get; set; }
        public override string ToString() { return String.IsNullOrEmpty(resolution) ? label : label + "  ·  " + resolution; }
    }

    public sealed class Channel
    {
        public string id { get; set; }
        public string name { get; set; }
    }

    public sealed class Programme
    {
        public long resumeMs { get; set; }
        public string id { get; set; }
        public string itemId { get; set; }
        public string title { get; set; }
        public long startsAt { get; set; }
        public long endsAt { get; set; }
    }

    public sealed class SignIn
    {
        public string token { get; set; }
    }

    public sealed class Playback
    {
        public string path { get; set; }
    }

    public sealed class ChannelSetup
    {
        public bool needed { get; set; }
    }

    public sealed class PlaybackDiagnostics
    {
        public bool active { get; set; }
        public string provider { get; set; }
        public string quality { get; set; }
        public string resolution { get; set; }
        public bool mediaServed { get; set; }
    }

    private readonly ComboBox libraries = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 235 };
    private readonly ListBox items = new ListBox { Dock = DockStyle.Fill, SelectionMode = SelectionMode.MultiExtended };
    private readonly Label status = new Label { Dock = DockStyle.Bottom, AutoSize = true };
    private readonly Label spotlight = new Label { Dock = DockStyle.Top, Height = 63, TextAlign = ContentAlignment.MiddleLeft,
        Padding = new Padding(12, 0, 10, 0), AutoEllipsis = true };
    private readonly FlowLayoutPanel toolbar = new FlowLayoutPanel { Dock = DockStyle.Top, AutoSize = true };
    private readonly string api = Environment.GetEnvironmentVariable("JELLYCAST_LAB_API");
    private string key = Environment.GetEnvironmentVariable("JELLYCAST_LAB_KEY");
    private readonly bool viewerMode = String.IsNullOrEmpty(Environment.GetEnvironmentVariable("JELLYCAST_LAB_KEY"));
    private bool signedOut;
    private readonly string vlc = Environment.GetEnvironmentVariable("JELLYCAST_VLC_PATH");
    private const int PageSize = 50;
    private const long Day = 86400000;
    private static readonly DateTime Epoch = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc);
    private int offset;
    private readonly Timer liveTimer = new Timer { Interval = 500 };
    private DateTime guideDay;
    private bool guideMode;

    private static long Now() { return (DateTime.UtcNow - Epoch).Ticks / TimeSpan.TicksPerMillisecond; }
    private Process playback;

    private Player()
    {
        Text = viewerMode ? "ChannelCast" : "ChannelCast Server App";
        Icon = System.Drawing.Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        Font = new Font("Segoe UI", 10);
        ClientSize = new Size(1180, 560);
        MinimumSize = new Size(730, 340);
        toolbar.Padding = new Padding(8);
        status.Padding = new Padding(8);
        BackColor = Color.FromArgb(25, 20, 42);
        ForeColor = Color.FromArgb(239, 231, 255);
        toolbar.BackColor = Color.FromArgb(37, 29, 58);
        items.BackColor = BackColor;
        items.ForeColor = ForeColor;
        items.BorderStyle = BorderStyle.None;
        items.Font = new Font("Segoe UI", 11);
        spotlight.BackColor = Color.FromArgb(32, 25, 52);
        spotlight.Font = new Font("Segoe UI Semibold", 15);
        spotlight.Text = "ChannelCast";
        Controls.Add(items);
        Controls.Add(status);
        Controls.Add(spotlight);
        Controls.Add(toolbar);
        toolbar.Controls.Add(libraries);
        if (viewerMode)
        {
            Button("Sign in", SignInViewer);
        }
        else
        {
            Button("Connect", LoadLibraries);
            Button("Create channel", CreateChannel);
            Button("Add viewer", AddViewer);
            Button("Channel access", ChannelAccess);
            Button("Admin portal", OpenAdminPortal);
            Shown += async (sender, args) => await Run(OpenFirstRunSetup);
            Button("TV preview", OpenTvPreview);
        }
        Button("Channels", LoadChannels);
        Button("Previous", () => guideMode ? LoadGuide(guideDay.AddDays(-1)) : LoadItems(Math.Max(0, offset - PageSize)));
        Button("Next", () => guideMode ? LoadGuide(guideDay.AddDays(1)) : LoadItems(offset + PageSize));
        Button("Play original", () => Play(false, false));
        Button("Play 720p", () => Play(true, false));
        Button("Join live", () => Play(false, true));
        if (viewerMode) Button("Resume", ResumeProgramme);
        Button("Stop", Stop);
        Button("Playback info", ShowPlaybackInfo);
        Disposed += (sender, args) => liveTimer.Dispose();
        items.SelectedIndexChanged += (sender, args) =>
        {
            var selected = items.SelectedItem as Entry;
            spotlight.Text = selected == null ? "ChannelCast" : selected.ToString();
        };
        libraries.SelectionChangeCommitted += async (sender, args) =>
            await Run(() => guideMode ? LoadGuide(DateTime.Today) : LoadItems(0));
        status.Text = viewerMode ? "Sign in to view your channels." : "Connect to browse the configured media server.";
    }

    private void Button(string label, Func<Task> action)
    {
        var button = new Button { Text = label, AutoSize = true };
        button.FlatStyle = FlatStyle.Flat;
        button.BackColor = Color.FromArgb(52, 40, 77);
        button.FlatAppearance.BorderColor = Color.FromArgb(103, 81, 138);
        button.ForeColor = ForeColor;
        button.Click += async (sender, args) => await Run(action);
        toolbar.Controls.Add(button);
    }

    private Task OpenTvPreview()
    {
        if (Environment.GetEnvironmentVariable("JELLYCAST_TV_PREVIEW") != "1")
        {
            status.Text = "Restart Windows ChannelCast with -AndroidPreview, then choose TV preview.";
            return Task.FromResult(0);
        }
        var project = Environment.GetEnvironmentVariable("JELLYCAST_PROJECT_ROOT");
        if (String.IsNullOrEmpty(project))
        {
            status.Text = "Open ChannelCast through Start-JellyCast.ps1 to find the emulator launcher.";
            return Task.FromResult(0);
        }
        var script = System.IO.Path.Combine(project, "Start-JellyCastAndroidPreview.ps1");
        var start = new ProcessStartInfo("powershell.exe",
            "-NoProfile -ExecutionPolicy RemoteSigned -File \"" + script + "\" -GatewayPort " + new Uri(api).Port);
        start.UseShellExecute = false;
        start.EnvironmentVariables.Remove("JELLYCAST_LAB_KEY");
        try
        {
            using (Process.Start(start)) { }
            status.Text = "Opening ChannelCast in the Android TV emulator.";
        }
        catch (Win32Exception)
        {
            status.Text = "Could not launch the Android TV preview.";
        }
        return Task.FromResult(0);
    }

    private async Task Run(Func<Task> action)
    {
        toolbar.Enabled = false;
        try { await action(); }
        catch (WebException exception)
        {
            var response = exception.Response as HttpWebResponse;
            status.Text = response == null
                ? "Gateway unavailable. Start with Start-JellyCast.ps1."
                : "Gateway returned HTTP " + (int)response.StatusCode + ". See TESTING_GUIDE.md.";
            if (response != null)
            {
                using (response)
                {
                    if (response.StatusCode == HttpStatusCode.BadRequest || response.StatusCode == HttpStatusCode.Conflict)
                    {
                        try
                        {
                            using (var reader = new System.IO.StreamReader(response.GetResponseStream()))
                            {
                                var buffer = new char[512];
                                int length = reader.ReadBlock(buffer, 0, buffer.Length);
                                var result = new JavaScriptSerializer().Deserialize<System.Collections.Generic.Dictionary<string, string>>(
                                    new string(buffer, 0, length));
                                string message;
                                if (result != null && result.TryGetValue("error", out message) && !String.IsNullOrEmpty(message))
                                    status.Text = message;
                            }
                        }
                        catch (ArgumentException) { }
                        catch (InvalidOperationException) { }
                        catch (System.IO.IOException) { }
                    }
                }
            }
        }
        catch (Win32Exception) { status.Text = "VLC could not start. Check JELLYCAST_VLC_PATH."; }
        finally { if (!IsDisposed) toolbar.Enabled = true; }
    }

    private async Task<T> Request<T>(string path, string method, object payload = null)
    {
        using (var client = new WebClient())
        {
            client.Encoding = System.Text.Encoding.UTF8;
            if (!String.IsNullOrEmpty(key)) client.Headers[HttpRequestHeader.Authorization] = "Bearer " + key;
            var url = new Uri(api + path);
            if (payload != null) client.Headers[HttpRequestHeader.ContentType] = "application/json";
            string json = method == "GET" ? await client.DownloadStringTaskAsync(url)
                : await client.UploadStringTaskAsync(url, method, payload == null ? "" : new JavaScriptSerializer().Serialize(payload));
            return new JavaScriptSerializer().Deserialize<T>(json);
        }
    }

    private bool ReadAccount(string caption, bool passwordField, out string name, out string password, out bool allowed)
    {
        using (var dialog = new Form { Text = caption, ClientSize = new Size(350, 157),
            FormBorderStyle = FormBorderStyle.FixedDialog, StartPosition = FormStartPosition.CenterParent,
            MinimizeBox = false, MaximizeBox = false })
        {
            var nameLabel = new Label { Text = "Username", Left = 12, Top = 12, AutoSize = true };
            var input = new TextBox { Left = 12, Top = 33, Width = 326, MaxLength = 48, AccessibleName = "Username" };
            var secret = new TextBox { Left = 12, Top = 84, Width = 326, MaxLength = 256,
                UseSystemPasswordChar = true, AccessibleName = "Password" };
            var passwordLabel = new Label { Text = "Password", Left = 12, Top = 63, AutoSize = true };
            var access = new CheckBox { Text = "Allow this viewer to watch", Left = 12, Top = 66, AutoSize = true, Checked = true };
            var confirm = new Button { Text = caption, Left = 218, Top = 118, Width = 120, DialogResult = DialogResult.OK };
            dialog.Controls.Add(nameLabel);
            dialog.Controls.Add(input);
            dialog.Controls.Add(confirm);
            if (passwordField)
            {
                dialog.Controls.Add(passwordLabel);
                dialog.Controls.Add(secret);
            }
            else
            {
                dialog.Controls.Add(access);
            }
            dialog.AcceptButton = confirm;
            var result = dialog.ShowDialog(this);
            name = input.Text.Trim();
            password = secret.Text;
            allowed = access.Checked;
            return result == DialogResult.OK && !String.IsNullOrEmpty(name);
        }
    }

    private async Task SignInViewer()
    {
        string name, password;
        bool ignored;
        if (!ReadAccount("Sign in", true, out name, out password, out ignored)) return;
        if (!String.IsNullOrEmpty(key))
        {
            await Stop();
            await Request<object>("/auth/session", "DELETE");
            key = null;
        }
        var login = await Request<SignIn>("/auth/login", "POST", new { name = name, password = password });
        key = login.token;
        await LoadChannels();
    }

    private async Task OpenFirstRunSetup()
    {
        var setup = await Request<ChannelSetup>("/setup/channels", "GET");
        if (setup.needed)
            await OpenAdminPortal();
    }

    private async Task OpenAdminPortal()
    {
        var link = await Request<Playback>("/lab/admin-ticket", "POST");
        Process.Start(new ProcessStartInfo(api + link.path) { UseShellExecute = true });
        status.Text = "Opened the local administration portal.";
    }

    private async Task AddViewer()
    {
        string name, password;
        bool ignored;
        if (!ReadAccount("Add viewer", true, out name, out password, out ignored)) return;
        await Request<object>("/accounts", "POST", new { name = name, password = password });
        status.Text = "Viewer created. Choose a channel and set channel access.";
    }

    private async Task ChannelAccess()
    {
        var channel = libraries.SelectedItem as Entry;
        if (!guideMode || channel == null)
        {
            status.Text = "Choose a channel before setting viewer access.";
            return;
        }
        string name, ignored;
        bool allowed;
        if (!ReadAccount("Channel access", false, out name, out ignored, out allowed)) return;
        await Request<object>("/channels/" + channel.id + "/access", "POST", new { name = name, allowed = allowed });
        status.Text = allowed ? "Channel access granted." : "Channel access revoked.";
    }

    private async Task LoadLibraries()
    {
        var entries = await Request<Entry[]>("/libraries", "GET");
        guideMode = false;
        libraries.DataSource = entries;
        if (entries.Length > 0) await LoadItems(0);
        else
        {
            items.DataSource = null;
            status.Text = "No movie or television libraries found.";
        }
    }

    private async Task LoadItems(int start)
    {
        var library = libraries.SelectedItem as Entry;
        if (library == null) return;
        var entries = await Request<Entry[]>("/libraries/" + library.id + "/" + library.kind + "/" + start, "GET");
        offset = start;
        items.DataSource = entries;
        status.Text = entries.Length == 0 ? "No items on this page." : "Page " + (offset / 50 + 1);
    }

    private async Task LoadChannels()
    {
        var channels = await Request<Channel[]>("/channels", "GET");
        guideMode = true;
        libraries.DataSource = Array.ConvertAll(channels, channel => new Entry { id = channel.id, label = channel.name });
        await LoadGuide(DateTime.Today);
    }

    private async Task LoadGuide(DateTime day)
    {
        guideDay = day.Date;
        var channel = libraries.SelectedItem as Entry;
        if (channel == null)
        {
            items.DataSource = null;
            status.Text = "No channels yet. Connect, select titles, and create a channel.";
            return;
        }
        var from = guideDay.ToUniversalTime();
        var to = guideDay.AddDays(1).ToUniversalTime();
        var programmes = await Request<Programme[]>("/channels/" + channel.id + "/guide?from=" +
            (long)(from - Epoch).TotalMilliseconds + "&to=" + (long)(to - Epoch).TotalMilliseconds, "GET");
        items.DataSource = Array.ConvertAll(programmes, programme => new Entry
        {
            id = programme.itemId,
            programme = programme.id,
            resumeMs = programme.resumeMs,
            label = Epoch.AddMilliseconds(programme.startsAt).ToLocalTime().ToString("HH:mm") + "  " + programme.title,
            startsAt = programme.startsAt,
            endsAt = programme.endsAt,
        });
        status.Text = from.ToLocalTime().ToString("D") + " | Choose a programme to play from the start.";
    }

    private async Task CreateChannel()
    {
        if (guideMode || items.SelectedItems.Count == 0)
        {
            status.Text = "Connect and select one or more titles to create a channel.";
            return;
        }
        var selected = new System.Collections.Generic.List<object>();
        foreach (Entry entry in items.SelectedItems)
        {
            if (entry.durationMs < 10000 || entry.durationMs > Day)
            {
                status.Text = "Duration unavailable for " + entry.label + ". Choose a different title.";
                return;
            }
            selected.Add(new { itemId = entry.id, title = entry.label, durationMs = entry.durationMs });
        }
        string name;
        using (var dialog = new Form { Text = "Create channel", ClientSize = new Size(350, 92),
            FormBorderStyle = FormBorderStyle.FixedDialog, StartPosition = FormStartPosition.CenterParent,
            MinimizeBox = false, MaximizeBox = false })
        {
            var input = new TextBox { Left = 12, Top = 12, Width = 326, MaxLength = 100, AccessibleName = "Channel name" };
            var create = new Button { Text = "Create", Left = 257, Top = 47, DialogResult = DialogResult.OK };
            dialog.Controls.Add(input);
            dialog.Controls.Add(create);
            dialog.AcceptButton = create;
            if (dialog.ShowDialog(this) != DialogResult.OK || String.IsNullOrWhiteSpace(input.Text)) return;
            name = input.Text;
        }
        var channel = await Request<Channel>("/channels", "POST", new { name = name, anchor = Now(), lineup = selected });
        await LoadChannels();
        foreach (Entry entry in libraries.Items)
        {
            if (entry.id != channel.id) continue;
            libraries.SelectedItem = entry;
            await LoadGuide(DateTime.Today);
            break;
        }
    }

    private async Task Play(bool transcode, bool live)
    {
        var entry = items.SelectedItem as Entry;
        if (entry == null) return;
        var now = Now();
        if (live && (!guideMode || entry.startsAt > now || entry.endsAt <= now))
        {
            status.Text = "Select the currently scheduled programme to join live.";
            return;
        }
        await StartPlayback(entry, transcode, live);
    }

    private async Task ResumeProgramme()
    {
        var entry = items.SelectedItem as Entry;
        if (entry == null || entry.resumeMs <= 0)
        {
            status.Text = "Select a programme with a saved playback position.";
            return;
        }
        await StartPlayback(entry, false, false, entry.resumeMs);
    }

    private async Task StartPlayback(Entry entry, bool transcode, bool live, long resumeMs = 0)
    {
        await Stop();
        var path = entry.programme != null ? "/channels/" + entry.programme.Insert(entry.programme.IndexOf('/'), "/programmes") + "/play"
            : "/session/" + entry.id;
        var session = await Request<Playback>(path + (transcode ? "/720p" : ""), "POST");
        try
        {
            var offsetMs = live ? Math.Max(0, Now() - entry.startsAt) : resumeMs;
            var seek = offsetMs > 0 ? " --start-time=" + (offsetMs / 1000.0).ToString(
                System.Globalization.CultureInfo.InvariantCulture) : "";
            var exitMode = live ? " --no-play-and-exit" : " --play-and-exit";
            var start = new ProcessStartInfo(vlc, "--no-one-instance --no-qt-recentplay" + exitMode +
                seek + " \"" + api + session.path + "\"");
            start.UseShellExecute = false;
            start.EnvironmentVariables.Remove("JELLYCAST_LAB_KEY");
            playback = Process.Start(start);
            var started = playback;
            started.EnableRaisingEvents = true;
            started.Exited += (sender, args) =>
            {
                if (IsDisposed || !IsHandleCreated) return;
                try
                {
                    BeginInvoke(new Action(async () =>
                    {
                        if (playback == started) await Run(Stop);
                    }));
                }
                catch (InvalidOperationException) { }
            };
            if (started.HasExited) await Stop();
            else if (live)
            {
                status.Text = "Live | " + entry.label;
                liveEntry = entry;
                liveTimer.Tick -= LiveTick;
                liveTimer.Tick += LiveTick;
                liveTimer.Start();
            }
            else status.Text = transcode ? "Opened VLC. Requested server conversion to 720p." : "Opened VLC in Original mode.";
        }
        catch (Win32Exception)
        {
            status.Text = "VLC could not start. Check JELLYCAST_VLC_PATH.";
        }
        if (playback == null)
        {
            await Request<object>("/session", "DELETE");
        }
    }

    private Entry liveEntry;

    private async void LiveTick(object sender, EventArgs args)
    {
        var entry = liveEntry;
        var current = playback;
        if (entry == null || current == null || current.HasExited || !toolbar.Enabled || Now() < entry.endsAt) return;
        liveTimer.Stop();
        await Run(async () =>
        {
            var channel = entry.programme.Substring(0, entry.programme.IndexOf('/'));
            var now = Now();
            var guide = await Request<Programme[]>("/channels/" + channel + "/guide?from=" + now + "&to=" + (now + 1), "GET");
            if (playback != current || current.HasExited) return;
            if (guide.Length == 0)
            {
                await Stop();
                return;
            }
            var next = guide[0];
            await StartPlayback(new Entry { programme = next.id, label = next.title,
                startsAt = next.startsAt, endsAt = next.endsAt }, false, true);
        });
    }

    private void ClosePlayback()
    {
        liveTimer.Stop();
        liveEntry = null;
        var previous = playback;
        playback = null;
        if (previous == null) return;
        try { if (!previous.HasExited) previous.Kill(); }
        catch (InvalidOperationException) { }
        catch (Win32Exception) { }
        finally { previous.Dispose(); }
    }

    private async Task ShowPlaybackInfo()
    {
        var info = await Request<PlaybackDiagnostics>("/session/diagnostics", "GET");
        status.Text = !info.active ? "No active playback session."
            : info.provider + " | Requested: " + info.quality
                + " | " + (info.mediaServed ? "Media delivered" : "Awaiting media delivery")
                + (String.IsNullOrEmpty(info.resolution) ? " | Decoded resolution: see VLC Ctrl+J."
                    : " | Playlist resolution: " + info.resolution);
    }

    private async Task Stop()
    {
        ClosePlayback();
        await Request<object>("/session", "DELETE");
        status.Text = "Playback stopped.";
    }

    protected override async void OnFormClosing(FormClosingEventArgs args)
    {
        if (!toolbar.Enabled)
        {
            args.Cancel = true;
            return;
        }
        ClosePlayback();
        if (viewerMode && !signedOut && !String.IsNullOrEmpty(key))
        {
            args.Cancel = true;
            toolbar.Enabled = false;
            try { await Request<object>("/auth/session", "DELETE"); }
            catch (WebException) { }
            finally
            {
                signedOut = true;
                toolbar.Enabled = true;
                Close();
            }
            return;
        }
        base.OnFormClosing(args);
    }

    [STAThread]
    private static void Main()
    {
        Application.EnableVisualStyles();
        if (String.IsNullOrEmpty(Environment.GetEnvironmentVariable("JELLYCAST_LAB_API")))
        {
            MessageBox.Show("Launch ChannelCast with Start-JellyCast.ps1.", "ChannelCast");
            return;
        }
        Application.Run(new Player());
    }
}


