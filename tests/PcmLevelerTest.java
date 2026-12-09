package au.local.foxtellive;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PcmLevelerTest {
    private static final int FRAMES = 4800;
    private static final int RATE = 48000;
    private static final int CHANNELS = 2;

    public static void main(String[] args) {
        PcmLeveler leveler = new PcmLeveler();
        ByteBuffer quiet = tone(2000);
        ByteBuffer louder = tone(28000);
        ByteBuffer lifted = process(leveler, quiet.duplicate().order(ByteOrder.nativeOrder()));
        double originalQuiet = rms(quiet);
        require(rms(lifted) > originalQuiet * 2, "Quiet material gains volume");
        ByteBuffer cut = process(leveler, louder.duplicate().order(ByteOrder.nativeOrder()));
        require(peak(cut) <= 31130, "Sudden loud material stays below the peak limit");
        require(cut.remaining() == louder.remaining(), "Processing preserves the sample count");

        for (int index = 0; index < 16; index++) {
            cut = process(leveler, louder.duplicate().order(ByteOrder.nativeOrder()));
        }
        require(rms(cut) < rms(louder) * 0.4, "Levelling reduces sustained loudness");
        for (int offset = 0; offset < cut.limit(); offset += 4) {
            int left = cut.getShort(offset);
            int right = cut.getShort(offset + 2);
            require(Math.abs(left - 2 * right) <= 2, "Stereo balance is preserved");
        }
        leveler.reset();
        require(peak(process(leveler, buffer())) == 0, "Silence remains silent");
        System.out.println("PASS: adaptive PCM loudness, peak limit, stereo balance, silence and sample count");
    }

    private static ByteBuffer buffer() {
        return ByteBuffer.allocate(FRAMES * CHANNELS * Short.BYTES).order(ByteOrder.nativeOrder());
    }

    private static ByteBuffer tone(int amplitude) {
        ByteBuffer samples = buffer();
        for (int frame = 0; frame < FRAMES; frame++) {
            short sample = (short) (amplitude * Math.sin(frame * Math.PI / 48));
            samples.putShort(sample).putShort((short) (sample / 2));
        }
        return samples.flip();
    }

    private static ByteBuffer process(PcmLeveler leveler, ByteBuffer input) {
        ByteBuffer result = buffer();
        leveler.process(input, result, CHANNELS, RATE);
        return result.flip();
    }

    private static double rms(ByteBuffer samples) {
        double squares = 0;
        for (int index = 0; index < samples.limit(); index += Short.BYTES) {
            int sample = samples.getShort(index);
            squares += sample * sample;
        }
        return Math.sqrt(squares / (samples.limit() / Short.BYTES));
    }

    private static int peak(ByteBuffer samples) {
        int peak = 0;
        for (int index = 0; index < samples.limit(); index += Short.BYTES) {
            peak = Math.max(peak, Math.abs((int) samples.getShort(index)));
        }
        return peak;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
