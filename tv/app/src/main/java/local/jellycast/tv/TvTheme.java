package local.jellycast.tv;

import android.graphics.Typeface;

/** Shared visual tokens for the television UI. */
final class TvTheme {
    static final int BACKGROUND = 0xff080f1c;
    static final int SURFACE = 0xff101c2e;
    static final int TILE = 0xff1c2b40;
    static final int CURRENT = 0xff1c2b40;
    static final int PAST = 0xff101c2e;
    static final int SELECTED = 0xff344154;
    static final int ACCENT = 0xffc5a46d;
    static final int PRIMARY = 0xfff4f6f9;
    static final int SECONDARY = 0xffa4adbb;
    static final int MUTED = 0xffa4adbb;
    static final int DIVIDER = 0xff344154;
    static final int STATION = 0xff101c2e;
    static final int TV_PROGRAMME = 0xff1c2b40;
    static final int TV_BORDER = 0xff344154;
    static final int MOVIE_PROGRAMME = 0xff101c2e;
    static final int MOVIE_BORDER = 0xff344154;
    static final int NOW_PLAYING = 0xffe0c99e;
    static final int REMOTE_FOCUS = 0xffe0c99e;
    static final int LIVE = 0xffef5350;
    static final int OVERLAY = 0xeb080f1c;
    static final int TRANSPARENT = 0x00080f1c;

    static final int SAFE_HORIZONTAL = 26;
    static final int SAFE_VERTICAL = 16;
    static final int GAP = 8;
    static final int TILE_RADIUS = 5;
    static final int ART_RADIUS = 8;
    static final int FOCUS_MS = 150;
    static final int ROW_HEIGHT = 45;
    static final int TIMELINE_HEIGHT = 44;
    static final int CHANNEL_WIDTH = 205;
    static final int LOGO_SIZE = 25;

    static final int HEADING = 28;
    static final int TITLE = 30;
    static final int EPISODE = 18;
    static final int DESCRIPTION = 15;
    static final int CHANNEL = 14;
    static final int PROGRAMME = 14;
    static final int META = 13;
    static final int TIME = 13;
    static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private TvTheme() {}
}
