package local.jellycast.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ChannelOrderingCheck {
    public static void main(String[] args) {
        List<String> channels = new ArrayList<>(Arrays.asList(
            "news 100000000000000000000", "BBC", "news 10", "action", "News 2", "News 1"));
        channels.sort(ChannelOrdering::compareNames);
        if (!channels.equals(Arrays.asList("action", "BBC", "News 1", "News 2", "news 10", "news 100000000000000000000")))
            throw new AssertionError(channels);
        if (ChannelOrdering.compareNames("BBC", "bbc") != 0 || ChannelOrdering.compareNames("BBC 2", "BBC 002") != 0)
            throw new AssertionError("Case and leading zero handling");
    }
}
