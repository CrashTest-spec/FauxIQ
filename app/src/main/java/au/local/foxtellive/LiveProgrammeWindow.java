package au.local.foxtellive;

/** Maps a published guide event to the seekable portion of an existing live stream. */
final class LiveProgrammeWindow {
    private LiveProgrammeWindow() {}

    static long position(long start, long end, long now, long windowStart, long duration) {
        if (windowStart <= 0 || duration <= 0 || start < windowStart || start >= now || end <= start)
            return -1;
        long position = start - windowStart;
        if (position >= duration || (end <= now && end - windowStart > duration)) return -1;
        return position;
    }
}
