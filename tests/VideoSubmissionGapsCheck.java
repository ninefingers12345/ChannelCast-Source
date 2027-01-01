package local.jellycast.tv;

import java.util.ArrayList;
import java.util.List;

public final class VideoSubmissionGapsCheck {
    public static void main(String[] args) {
        List<List<Long>> reports = new ArrayList<>();
        var probe = new VideoSubmissionGaps((now, pts, callbackGap, releaseGap, ptsGap) ->
            reports.add(List.of(now, pts, callbackGap, releaseGap, ptsGap)));

        probe.reset(true);
        probe.frame(1_000_000_000L, 1_010_000_000L, 1_000_000);
        probe.frame(1_066_000_000L, 1_076_000_000L, 1_066_000);
        check(reports.isEmpty(), "Ordinary 15 fps cadence should not report a gap.");
        probe.frame(1_566_000_000L, 1_210_000_000L, 1_200_000);
        check(reports.equals(List.of(List.of(1_566_000_000L, 1_200_000L, 500_000_000L,
            134_000_000L, 134_000L))), "The callback, release and media clocks must be reported separately.");
        probe.frame(2_066_000_000L, 2_076_000_000L, 1_700_000);
        check(reports.size() == 1, "Repeated gaps must be rate limited.");

        probe.reset(false);
        probe.frame(8_066_000_000L, 8_076_000_000L, 7_700_000);
        probe.reset(true);
        probe.frame(9_066_000_000L, 9_076_000_000L, 120_000_000);
        check(reports.size() == 1, "A pause, buffer boundary or seek must start a new interval.");
        probe.frame(9_566_000_000L, 9_576_000_000L, 120_500_000);
        check(reports.size() == 2, "A gap after the reset should be reported once the limit has expired.");
        System.out.println("Video submission gap checks passed.");
    }

    private static void check(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }
}
