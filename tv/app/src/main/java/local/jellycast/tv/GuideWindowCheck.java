package local.jellycast.tv;

import org.json.JSONArray;
import org.json.JSONObject;

final class GuideWindowCheck {
    private GuideWindowCheck() {}

    static boolean valid(JSONArray rows) {
        for (int i = 0; i < rows.length(); i++) {
            JSONObject channel = rows.optJSONObject(i);
            if (channel == null || channel.optString("id").isEmpty() || channel.optJSONArray("programmes") == null) return false;
            JSONArray programmes = channel.optJSONArray("programmes");
            for (int j = 0; j < programmes.length(); j++) {
                JSONObject programme = programmes.optJSONObject(j);
                if (programme == null || programme.optString("id").isEmpty() ||
                    programme.optLong("endsAt") <= programme.optLong("startsAt")) return false;
            }
        }
        return true;
    }

    static boolean hasPlayable(JSONArray rows) {
        if (rows == null) return false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject channel = rows.optJSONObject(i);
            if (channel != null && DirectProvider.array(channel, "programmes").length() > 0) return true;
        }
        return false;
    }
}
