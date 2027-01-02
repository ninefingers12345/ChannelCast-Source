package local.jellycast.tv;

/** A soft loading target; extractor reads and decoded buffers are outside this budget. */
record PlaybackMemoryPolicy(int targetBytes, int backBufferMs, boolean constrained) {
    static final int MIB = 1024 * 1024;

    int rangeWindowMiB(int configuredMiB, long heapHeadroomBytes) {
        // Budget for both transport windows and the initial 512 KiB read,
        // independently of the player's sample allocator.
        long transportBytes = heapHeadroomBytes - targetBytes - 8L * MIB - MIB / 2;
        return (int)Math.max(0, Math.min(configuredMiB, transportBytes / (2L * MIB)));
    }

    static PlaybackMemoryPolicy select(int memoryClassMiB, long maxHeapBytes, long usedHeapBytes,
                                       boolean lowRam, boolean afterAllocationFailure) {
        long remaining = Math.max(0, maxHeapBytes - usedHeapBytes);
        boolean constrained = lowRam || memoryClassMiB <= 192 || maxHeapBytes <= 256L * MIB ||
            remaining <= 64L * MIB || afterAllocationFailure;
        if (!constrained) return new PlaybackMemoryPolicy(48 * MIB, 5000, false);
        long heapShare = maxHeapBytes / (afterAllocationFailure ? 24 : 12);
        long headroomShare = remaining / 4;
        int ceiling = (afterAllocationFailure ? 8 : 16) * MIB;
        int bytes = (int)Math.max(2 * MIB, Math.min(ceiling, Math.min(heapShare, headroomShare)));
        return new PlaybackMemoryPolicy(bytes, 0, true);
    }

    static boolean allocationFailed(Throwable error) {
        for (int depth = 0; error != null && depth < 16; depth++, error = error.getCause()) {
            if (error instanceof OutOfMemoryError) return true;
        }
        return false;
    }
}
