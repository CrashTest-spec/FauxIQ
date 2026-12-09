package au.local.foxtellive;

import java.nio.ByteBuffer;

/** Smooths programme loudness per PCM stream while linking gain across its channels. */
final class PcmLeveler {
    private static final double TARGET_RMS = 0.13;
    private static final double SILENCE_RMS = 0.0025;
    private static final double MAX_GAIN = 2.5;
    private static final double MIN_GAIN = 0.20;
    private static final double MAX_PEAK = 31_130;

    private double gain = 1;
    private double limiter = 1;
    private boolean settled;

    void reset() {
        gain = 1;
        limiter = 1;
        settled = false;
    }

    void process(ByteBuffer input, ByteBuffer output, int channels, int sampleRate) {
        int frameBytes = channels * Short.BYTES;
        int frames = input.remaining() / frameBytes;
        if (frames == 0) {
            output.put(input);
            return;
        }

        double energy = 0;
        int inputLimit = input.position() + frames * frameBytes;
        for (int position = input.position(); position < inputLimit; position += Short.BYTES) {
            int sample = input.getShort(position);
            energy += sample * sample;
        }
        double rms = Math.sqrt(energy / (frames * channels)) / 32768;
        double target = rms < SILENCE_RMS ? 1 : Math.max(MIN_GAIN, Math.min(MAX_GAIN, TARGET_RMS / rms));
        if (!settled && rms >= SILENCE_RMS) {
            gain = target;
            settled = true;
        }

        double responseSeconds = target < gain ? 0.18 : 1.3;
        double change = -Math.expm1(-frames / (sampleRate * responseSeconds));
        double gainStep = (target - gain) * change / frames;
        double peakRelease = -Math.expm1(-1.0 / (sampleRate * 0.07));
        for (int frame = 0; frame < frames; frame++) {
            int peak = 0;
            for (int channel = 0; channel < channels; channel++) {
                peak = Math.max(peak, Math.abs((int) input.getShort(input.position() + channel * Short.BYTES)));
            }
            gain += gainStep;
            limiter += (1 - limiter) * peakRelease;
            if (peak != 0) limiter = Math.min(limiter, MAX_PEAK / (peak * gain));
            double scale = gain * limiter;
            for (int channel = 0; channel < channels; channel++) {
                output.putShort((short) Math.round(input.getShort() * scale));
            }
        }
        output.put(input);
    }
}
