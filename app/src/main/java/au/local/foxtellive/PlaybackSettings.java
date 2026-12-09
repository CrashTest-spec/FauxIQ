package au.local.foxtellive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.widget.Toast;
import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

final class PlaybackSettings {
    private static final String[] LANGUAGE_CODES={"","en","ar","zh","nl","fr","de","el","hi","it","ja","ko","pt","es","tr","vi"};
    private static final String[] LAYOUTS={"Stereo for on-demand","Automatic","Prefer stereo"};
    private final Activity host;
    private final SharedPreferences prefs;
    private final ExoPlayer player;
    private final PlayerView video;
    private final BooleanSupplier onDemand;
    private final Runnable captionsChanged;
    private final PlaybackAudio audio;

    PlaybackSettings(Activity host,SharedPreferences prefs,ExoPlayer player,PlayerView video,
                     BooleanSupplier onDemand,Runnable captionsChanged,PlaybackAudio audio){
        this.host=host;this.prefs=prefs;this.player=player;this.video=video;
        this.onDemand=onDemand;this.captionsChanged=captionsChanged;this.audio=audio;
        applyPicture();
        applyLanguages(false);
    }

    void picture(){
        String[] labels={"Fit to screen","Zoom to fill","Stretch to fill"};
        new AlertDialog.Builder(host).setTitle("Picture Settings")
            .setSingleChoiceItems(labels,prefs.getInt("picture-size",0),(dialog,index)->{
                prefs.edit().putInt("picture-size",index).apply();
                applyPicture();
                dialog.dismiss();
            }).setNeutralButton("TV display settings",(dialog,which)->deviceSettings(host,Settings.ACTION_DISPLAY_SETTINGS))
            .setNegativeButton("Close",null).show();
    }

    private void applyPicture(){
        video.setResizeMode(switch(prefs.getInt("picture-size",0)){
            case 1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            case 2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL;
            default -> AspectRatioFrameLayout.RESIZE_MODE_FIT;
        });
    }

    void audioAndLanguage(){
        int output=prefs.getInt("audio-layout",0);
        String[] labels={
            "Preferred audio language · "+languageName(prefs.getString("audio-language","")),
            "Captions · "+(prefs.getBoolean("captions-enabled",false)?"On":"Off"),
            "Preferred caption language · "+languageName(prefs.getString("captions-language","en")),
            "Channel layout · "+LAYOUTS[Math.max(0,Math.min(output,LAYOUTS.length-1))],
            "Loudness levelling · "+(audio.levelling()?"On":"Off"),
            "Audio timing · "+timingLabel(audio.audioOffset()),
            "Subtitle timing · "+timingLabel(audio.subtitleOffset()),
            "TV sound settings","TV language settings"
        };
        new AlertDialog.Builder(host).setTitle("Audio & Language").setItems(labels,(dialog,index)->{
            switch(index){
                case 0 -> chooseLanguage("Preferred audio language","audio-language","");
                case 1 -> {
                    prefs.edit().putBoolean("captions-enabled",!prefs.getBoolean("captions-enabled",false)).apply();
                    applyLanguages(true);
                    audioAndLanguage();
                }
                case 2 -> chooseLanguage("Preferred caption language","captions-language","en");
                case 3 -> new AlertDialog.Builder(host).setTitle("Channel layout")
                    .setSingleChoiceItems(LAYOUTS,output,(choice,selected)->{
                        prefs.edit().putInt("audio-layout",selected).apply();
                        applyLanguages(true);
                        choice.dismiss();
                    }).setNegativeButton("Close",null).show();
                case 4 -> loudnessLevelling();
                case 5 -> audioTiming();
                case 6 -> subtitleTiming();
                case 7 -> deviceSettings(host,Settings.ACTION_SOUND_SETTINGS);
                case 8 -> deviceSettings(host,Settings.ACTION_LOCALE_SETTINGS);
            }
        }).setNegativeButton("Close",null).show();
    }

    private void loudnessLevelling(){
        new AlertDialog.Builder(host).setTitle("Loudness levelling")
            .setSingleChoiceItems(new String[]{"Off","On · decoded audio"},audio.levelling()?1:0,(dialog,index)->{
                audio.setLevelling(index==1);
                dialog.dismiss();
            }).setNegativeButton("Close",null).show();
    }

    void audioTiming(){chooseTiming("Audio timing",audio.audioOffset(),audio::setAudioOffset);}
    void subtitleTiming(){chooseTiming("Subtitle timing",audio.subtitleOffset(),audio::setSubtitleOffset);}

    private void chooseTiming(String title,int current,IntConsumer update){
        int limit=PlaybackAudio.MAX_OFFSET_MS,step=50;
        String[] labels=new String[2*limit/step+1];
        for(int index=0;index<labels.length;index++)labels[index]=timingLabel(index*step-limit);
        new AlertDialog.Builder(host).setTitle(title)
            .setSingleChoiceItems(labels,Math.round((current+limit)/(float)step),(dialog,index)->{
                int offset=index*step-limit;
                if(offset!=current){
                    update.accept(offset);
                    if(player.isCurrentMediaItemSeekable())player.seekTo(player.getCurrentPosition());
                }
                dialog.dismiss();
            }).setNegativeButton("Close",null).show();
    }

    private static String timingLabel(int offset){
        if(offset==0)return "Original timing";
        return Math.abs(offset)+" ms "+(offset<0?"earlier":"later");
    }

    private void chooseLanguage(String title,String key,String defaultLanguage){
        String current=prefs.getString(key,defaultLanguage);
        String[] labels=new String[LANGUAGE_CODES.length];
        int selected=-1;
        for(int index=0;index<labels.length;index++){
            String language=LANGUAGE_CODES[index];
            labels[index]=languageName(language);
            if(language.equals(current))selected=index;
        }
        new AlertDialog.Builder(host).setTitle(title).setSingleChoiceItems(labels,selected,(dialog,index)->{
            prefs.edit().putString(key,LANGUAGE_CODES[index]).apply();
            applyLanguages(true);
            dialog.dismiss();
        }).setNegativeButton("Close",null).show();
    }

    private static String languageName(String code){
        if(code.isEmpty())return "Device default";
        String label=Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH);
        return label.isEmpty()?code:label;
    }

    private String language(String key,String defaultLanguage){
        String value=prefs.getString(key,defaultLanguage);
        return value.isEmpty()?null:value;
    }

    void audioSelection(TrackSelectionParameters.Builder selection,boolean isOnDemand){
        int layout=prefs.getInt("audio-layout",0);
        selection.setPreferredAudioLanguage(language("audio-language",""));
        if(layout==2||(layout==0&&isOnDemand)){
            selection.setMaxAudioChannelCount(2)
                .setPreferredAudioMimeTypes(MimeTypes.AUDIO_AAC,MimeTypes.AUDIO_OPUS,MimeTypes.AUDIO_MPEG);
        }else selection.setMaxAudioChannelCount(Integer.MAX_VALUE).setPreferredAudioMimeTypes();
    }

    private void applyLanguages(boolean resetOverrides){
        TrackSelectionParameters.Builder selection=player.getTrackSelectionParameters().buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,!prefs.getBoolean("captions-enabled",false))
            .setPreferredTextLanguage(language("captions-language","en"));
        if(resetOverrides)selection.clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT);
        audioSelection(selection,onDemand.getAsBoolean());
        player.setTrackSelectionParameters(selection.build());
        if(resetOverrides)captionsChanged.run();
    }

    static void deviceSettings(Activity host,String action){
        try{host.startActivity(new Intent(action));}
        catch(ActivityNotFoundException|SecurityException error){
            if(!Settings.ACTION_SETTINGS.equals(action))deviceSettings(host,Settings.ACTION_SETTINGS);
            else Toast.makeText(host,"TV settings are unavailable.",Toast.LENGTH_LONG).show();
        }
    }
}
