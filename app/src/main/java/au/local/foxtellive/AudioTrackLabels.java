package au.local.foxtellive;

import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;

final class AudioTrackLabels {
    private AudioTrackLabels() {}

    static String describe(String label, Format format) {
        String codec = codec(format.sampleMimeType);
        String channelCount = switch (format.channelCount) {
            case 1 -> "Mono";
            case 2 -> "Stereo";
            case 6 -> "5.1";
            case 8 -> "7.1";
            default -> format.channelCount > 0 ? format.channelCount + " channels" : "";
        };
        if (!codec.isEmpty()) label += " · " + codec;
        if (!channelCount.isEmpty()) label += " · " + channelCount;
        return label;
    }

    private static String codec(String mimeType) {
        if (mimeType == null) return "";
        return switch (mimeType) {
            case MimeTypes.AUDIO_AAC -> "AAC";
            case MimeTypes.AUDIO_MPEG -> "MP3";
            case MimeTypes.AUDIO_MPEG_L1 -> "MP1";
            case MimeTypes.AUDIO_MPEG_L2 -> "MP2";
            case MimeTypes.AUDIO_AC3 -> "Dolby Digital";
            case MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus";
            case MimeTypes.AUDIO_AC4 -> "Dolby AC-4";
            case MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD";
            case MimeTypes.AUDIO_DTS -> "DTS";
            case MimeTypes.AUDIO_DTS_HD -> "DTS-HD";
            case MimeTypes.AUDIO_FLAC -> "FLAC";
            case MimeTypes.AUDIO_ALAC -> "ALAC";
            case MimeTypes.AUDIO_OPUS -> "Opus";
            case MimeTypes.AUDIO_VORBIS -> "Vorbis";
            case MimeTypes.AUDIO_RAW -> "PCM";
            case MimeTypes.AUDIO_MLAW, MimeTypes.AUDIO_ALAW -> "G.711";
            default -> "";
        };
    }
}
