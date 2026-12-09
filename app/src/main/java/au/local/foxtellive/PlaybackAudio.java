package au.local.foxtellive;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Holds device playback preferences read by the player's rendering thread. */
final class PlaybackAudio {
    static final int MAX_OFFSET_MS = 1000;
    private static final String LEVELS = "loudness-levelling";
    private static final String AUDIO_TIMING = "audio-timing-ms";
    private static final String SUBTITLE_TIMING = "subtitle-timing-ms";

    private final SharedPreferences preferences;
    private volatile boolean levelling;
    private volatile int audioOffset;
    private volatile int subtitleOffset;

    PlaybackAudio(SharedPreferences preferences) {
        this.preferences = preferences;
        levelling = preferences.getBoolean(LEVELS, false);
        audioOffset = clamp(preferences.getInt(AUDIO_TIMING, 0));
        subtitleOffset = clamp(preferences.getInt(SUBTITLE_TIMING, 0));
    }

    boolean levelling() { return levelling; }
    int audioOffset() { return audioOffset; }
    int subtitleOffset() { return subtitleOffset; }

    void setLevelling(boolean enabled) {
        levelling = enabled;
        preferences.edit().putBoolean(LEVELS, enabled).apply();
    }

    void setAudioOffset(int offset) {
        audioOffset = clamp(offset);
        preferences.edit().putInt(AUDIO_TIMING, audioOffset).apply();
    }

    void setSubtitleOffset(int offset) {
        subtitleOffset = clamp(offset);
        preferences.edit().putInt(SUBTITLE_TIMING, subtitleOffset).apply();
    }

    private static int clamp(int offset) {
        return Math.min(MAX_OFFSET_MS, Math.max(-MAX_OFFSET_MS, offset));
    }

    DefaultRenderersFactory renderers(Context app) {
        return new DefaultRenderersFactory(app) {
            @Override protected AudioSink buildAudioSink(Context context, boolean floatOutput,
                                                        boolean outputPlaybackParameters) {
                return new DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(floatOutput)
                    .setEnableAudioOutputPlaybackParameters(outputPlaybackParameters)
                    .setAudioProcessors(new AudioProcessor[] { new LevellingProcessor(PlaybackAudio.this::levelling) })
                    .build();
            }

            @Override protected void buildVideoRenderers(Context context, int extensionMode, MediaCodecSelector codecs,
                    boolean decoderFallback, Handler handler, VideoRendererEventListener listener,
                    long joiningTimeMs, ArrayList<Renderer> output) {
                int start = output.size();
                super.buildVideoRenderers(context, extensionMode, codecs, decoderFallback, handler, listener,
                    joiningTimeMs, output);
                for (int index = start; index < output.size(); index++) {
                    // The audio track is the player clock. Shift the picture relative to that clock.
                    output.set(index, new OffsetRenderer(output.get(index), () -> audioOffset * 1000L));
                }
            }

            @Override protected void buildTextRenderers(Context context, TextOutput captions, Looper looper,
                                                        int extensionMode, ArrayList<Renderer> output) {
                int start = output.size();
                super.buildTextRenderers(context, captions, looper, extensionMode, output);
                for (int index = start; index < output.size(); index++) {
                    output.set(index, new OffsetRenderer(output.get(index), () -> (audioOffset - subtitleOffset) * 1000L));
                }
            }
        };
    }

    private static final class OffsetRenderer extends ForwardingRenderer {
        private final LongSupplier shiftUs;

        OffsetRenderer(Renderer renderer, LongSupplier shiftUs) {
            super(renderer);
            this.shiftUs = shiftUs;
        }

        @Override public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
            super.render(positionUs + shiftUs.getAsLong(), elapsedRealtimeUs);
        }

        @Override public long getDurationToProgressUs(long positionUs, long elapsedRealtimeUs) {
            return super.getDurationToProgressUs(positionUs + shiftUs.getAsLong(), elapsedRealtimeUs);
        }
    }

    static final class LevellingProcessor extends BaseAudioProcessor {
        private final BooleanSupplier levelling;
        private final PcmLeveler dynamics = new PcmLeveler();

        LevellingProcessor(BooleanSupplier levelling) {
            this.levelling = levelling;
        }

        @Override protected AudioFormat onConfigure(AudioFormat format) {
            return format.encoding == C.ENCODING_PCM_16BIT ? format : AudioFormat.NOT_SET;
        }

        @Override protected void onFlush(StreamMetadata streamMetadata) {
            dynamics.reset();
        }

        @Override public void queueInput(ByteBuffer input) {
            // Media3 uses the shared empty buffer for both input and initial output when draining.
            if (!input.hasRemaining()) {
                getOutput();
                return;
            }
            ByteBuffer output = replaceOutputBuffer(input.remaining());
            if (levelling.getAsBoolean()) dynamics.process(input, output, inputAudioFormat.channelCount, inputAudioFormat.sampleRate);
            else {
                dynamics.reset();
                output.put(input);
            }
            output.flip();
        }
    }
}
