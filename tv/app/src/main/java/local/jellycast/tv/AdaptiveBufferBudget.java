package local.jellycast.tv;

/** Extra sample budget for a high-rate source, independent of the transport's staging buffers. */
final class AdaptiveBufferBudget {
    private static final int MIB = 1024 * 1024;
    private boolean toppingUp;

    boolean shouldTopUp(long bufferedUs, double bitsPerSecond, double deliveredBitsPerSecond, long latencyMs,
            int allocatedBytes, int baselineBytes, long heapHeadroom, boolean permitted) {
        // Budget from current headroom relative to the baseline, even after extra samples have been allocated.
        long extraInUse = Math.max(0, allocatedBytes - baselineBytes);
        long extraBudget = Math.min(8L * MIB, (heapHeadroom + extraInUse - 64L * MIB) / 4);
        if (!permitted || heapHeadroom <= 64L * MIB || bitsPerSecond <= 0 || deliveredBitsPerSecond < bitsPerSecond * 1.15 ||
                latencyMs <= 0 || extraBudget <= 0 || allocatedBytes >= baselineBytes + extraBudget) {
            toppingUp = false;
            return false;
        }
        long lowUs = Math.max(2_000_000, Math.min(5_000_000, latencyMs * 3_000));
        long highUs = lowUs + 1_000_000;
        toppingUp = bufferedUs < (toppingUp ? highUs : lowUs);
        return toppingUp;
    }

    void reset() { toppingUp = false; }
}
