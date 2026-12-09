package au.local.foxtellive;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessingPipeline;
import androidx.media3.common.audio.AudioProcessor;
import com.google.common.collect.ImmutableList;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PlaybackAudioPipelineTest {
    public static void main(String[] args) throws Exception {
        exercise(false);
        exercise(true);
        System.out.println("PASS: Media3 PCM pipeline accepts shared empty buffers and drains in both levelling states");
    }

    private static void exercise(boolean initiallyEnabled) throws Exception {
        AtomicBoolean levelling = new AtomicBoolean(initiallyEnabled);
        PlaybackAudio.LevellingProcessor processor = new PlaybackAudio.LevellingProcessor(levelling::get);
        AudioProcessingPipeline pipeline = new AudioProcessingPipeline(ImmutableList.of(processor));
        pipeline.configure(new AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT));
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT);

        // The pipeline can pass EMPTY_BUFFER to a processor before any output allocation.
        require(pipeline.getOutput() == AudioProcessor.EMPTY_BUFFER, "Fresh pipeline is empty");
        pipeline.queueInput(AudioProcessor.EMPTY_BUFFER);
        require(pipeline.getOutput() == AudioProcessor.EMPTY_BUFFER, "Shared empty input produces no output");

        sendStereoFrame(pipeline, processor, initiallyEnabled);
        levelling.set(!initiallyEnabled);
        sendStereoFrame(pipeline, processor, !initiallyEnabled);

        pipeline.queueEndOfStream();
        require(!pipeline.getOutput().hasRemaining() && pipeline.isEnded(), "Pipeline ends after draining");
    }

    private static void sendStereoFrame(AudioProcessingPipeline pipeline,
                                        PlaybackAudio.LevellingProcessor processor, boolean levelled) {
        ByteBuffer source = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
        source.putShort((short) 1200).putShort((short) -1000).flip();
        pipeline.queueInput(source);
        require(!source.hasRemaining(), "Full frame consumed");
        ByteBuffer output = pipeline.getOutput();
        require(output.remaining() == 4, "A full output frame is available");
        int left = output.getShort();
        int right = output.getShort();
        require(levelled ? left > 1200 && right < -1000 : left == 1200 && right == -1000,
            "Levelling changes samples only while enabled");

        // This consumed buffer also aliases the processor's reusable output storage.
        processor.queueInput(output);
        require(!output.hasRemaining(), "Consumed output buffer stays consumed");
        require(pipeline.getOutput() == AudioProcessor.EMPTY_BUFFER, "Fully consumed output drains cleanly");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
