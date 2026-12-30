package local.jellycast.tv;

/** Server transcode caps. Existing profile IDs keep their resolution. */
enum PlaybackPreset {
    UHD_40(9, 3840, 2160, 40000, "4K · 40 Mbps"),
    UHD_20(8, 3840, 2160, 20000, "4K · 20 Mbps"),
    FHD_20(4, 1920, 1080, 20000, "1080p · 20 Mbps"),
    FHD_12(3, 1920, 1080, 12000, "1080p · 12 Mbps"),
    FHD_8(2, 1920, 1080, 8000, "1080p · 8 Mbps"),
    FHD_4(1, 1920, 1080, 4000, "1080p · 4 Mbps"),
    HD_4(5, 1280, 720, 4000, "720p · 4 Mbps"),
    HD_2(0, 1280, 720, 2000, "720p · 2 Mbps"),
    SD_480(6, 854, 480, 1500, "480p · 1.5 Mbps"),
    SD_360(7, 640, 360, 750, "360p · 0.75 Mbps");

    final int id, width, height, kbps;
    final String label;

    PlaybackPreset(int id, int width, int height, int kbps, String label) {
        this.id = id;
        this.width = width;
        this.height = height;
        this.kbps = kbps;
        this.label = label;
    }

    static PlaybackPreset forId(int id) {
        for (PlaybackPreset preset : values()) if (preset.id == id) return preset;
        return HD_2;
    }

    PlaybackPreset lower() {
        int next = ordinal() + 1;
        return next < values().length ? values()[next] : null;
    }
}
