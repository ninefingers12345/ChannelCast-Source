package local.jellycast.tv;

import android.content.SharedPreferences;
import android.view.KeyEvent;

final class RemoteControls {
    private static final String PREFIX = "playbackRemote:";

    enum Action {
        DEFAULT("Use default"), NONE("No action"), CONTROLS("Show player controls"),
        GUIDE("Open TV guide"), MINI_GUIDE("Toggle mini guide"), TOGGLE_PLAY("Play or pause"),
        PLAY("Play"), PAUSE("Pause"), REWIND("Seek back 30 seconds"), FORWARD("Seek forward 30 seconds"),
        PREVIOUS("Previous programme"), NEXT("Next programme"), CHANNEL_UP("Next channel"),
        CHANNEL_DOWN("Previous channel"), LAST_CHANNEL("Last channel"), LIVE("Return to live"),
        OPTIONS("Programme or playback options"), AUDIO("Audio tracks"), CAPTIONS("Subtitles"),
        STOP("Stop playback and open guide");

        final String label;
        Action(String label) { this.label = label; }
    }

    record Button(int code, String label, Action defaultAction, boolean navigation) {}

    static final Button[] BUTTONS = {
        new Button(KeyEvent.KEYCODE_DPAD_CENTER, "OK / Select", Action.CONTROLS, true),
        new Button(KeyEvent.KEYCODE_ENTER, "Enter", Action.CONTROLS, true),
        new Button(KeyEvent.KEYCODE_DPAD_UP, "Up", Action.GUIDE, true),
        new Button(KeyEvent.KEYCODE_DPAD_DOWN, "Down", Action.MINI_GUIDE, true),
        new Button(KeyEvent.KEYCODE_DPAD_LEFT, "Left", Action.REWIND, true),
        new Button(KeyEvent.KEYCODE_DPAD_RIGHT, "Right", Action.FORWARD, true),
        new Button(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Play / Pause", Action.TOGGLE_PLAY, false),
        new Button(KeyEvent.KEYCODE_MEDIA_PLAY, "Play", Action.PLAY, false),
        new Button(KeyEvent.KEYCODE_MEDIA_PAUSE, "Pause", Action.PAUSE, false),
        new Button(KeyEvent.KEYCODE_MEDIA_REWIND, "Rewind", Action.REWIND, false),
        new Button(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, "Fast forward", Action.FORWARD, false),
        new Button(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous", Action.PREVIOUS, false),
        new Button(KeyEvent.KEYCODE_MEDIA_NEXT, "Next", Action.NEXT, false),
        new Button(KeyEvent.KEYCODE_MEDIA_STOP, "Stop", Action.STOP, false),
        new Button(KeyEvent.KEYCODE_CHANNEL_UP, "Channel up", Action.CHANNEL_UP, false),
        new Button(KeyEvent.KEYCODE_CHANNEL_DOWN, "Channel down", Action.CHANNEL_DOWN, false),
        new Button(KeyEvent.KEYCODE_PAGE_UP, "Page up", Action.CHANNEL_UP, false),
        new Button(KeyEvent.KEYCODE_PAGE_DOWN, "Page down", Action.CHANNEL_DOWN, false),
        new Button(KeyEvent.KEYCODE_LAST_CHANNEL, "Last channel", Action.LAST_CHANNEL, false),
        new Button(KeyEvent.KEYCODE_GUIDE, "Guide", Action.GUIDE, false),
        new Button(KeyEvent.KEYCODE_INFO, "Info", Action.MINI_GUIDE, false),
        new Button(KeyEvent.KEYCODE_MENU, "Menu", Action.OPTIONS, false),
        new Button(KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, "Audio", Action.AUDIO, false),
        new Button(KeyEvent.KEYCODE_CAPTIONS, "Captions", Action.CAPTIONS, false),
        new Button(KeyEvent.KEYCODE_L, "L (keyboard)", Action.LIVE, false),
    };

    private RemoteControls() {}

    static Action assigned(SharedPreferences preferences, Button button) {
        try { return Action.valueOf(preferences.getString(PREFIX + button.code(), Action.DEFAULT.name())); }
        catch (IllegalArgumentException | ClassCastException ignored) { return Action.DEFAULT; }
    }

    static Action override(SharedPreferences preferences, int code, boolean navigationAvailable) {
        for (Button button : BUTTONS) {
            if (button.code() == code && (!button.navigation() || !navigationAvailable)) {
                return assigned(preferences, button);
            }
        }
        return Action.DEFAULT;
    }

    static void set(SharedPreferences preferences, Button button, Action action) {
        SharedPreferences.Editor edit = preferences.edit();
        if (action == Action.DEFAULT) edit.remove(PREFIX + button.code());
        else edit.putString(PREFIX + button.code(), action.name());
        edit.apply();
    }

    static void reset(SharedPreferences preferences) {
        SharedPreferences.Editor edit = preferences.edit();
        for (Button button : BUTTONS) edit.remove(PREFIX + button.code());
        edit.apply();
    }
}
