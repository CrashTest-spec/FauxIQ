package au.local.foxtellive;

public final class LiveProgrammeWindowTest {
    public static void main(String[] args) {
        long now = 1_800_000_000_000L;
        long windowStart = now - 60_000;
        long duration = 60_000;
        expect(20_000, LiveProgrammeWindow.position(now - 40_000, now + 10_000, now, windowStart, duration));
        expect(0, LiveProgrammeWindow.position(windowStart, now - 2_000, now, windowStart, duration));
        expect(-1, LiveProgrammeWindow.position(windowStart - 1, now - 2_000, now, windowStart, duration));
        expect(-1, LiveProgrammeWindow.position(now + 1, now + 10_000, now, windowStart, duration));
        expect(-1, LiveProgrammeWindow.position(now - 3_000, now - 2_000, now, windowStart, 55_000));
        expect(-1, LiveProgrammeWindow.position(now - 10_000, now - 2_000, now, windowStart, 55_000));
        expect(-1, LiveProgrammeWindow.position(now - 10_000, now + 2_000, now, 0, duration));
        System.out.println("PASS: Start Over targets valid live windows and recent past programmes");
    }

    private static void expect(long expected, long actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
}
