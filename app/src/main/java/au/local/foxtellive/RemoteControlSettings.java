package au.local.foxtellive;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.net.InetAddress;

/** Device-local browser companion and its TV settings. */
final class RemoteControlSettings implements Application.ActivityLifecycleCallbacks, AutoCloseable {
    private static final String ENABLED="lan-remote-enabled";
    private static final String TIMEOUT="overlay-timeout";
    private static final long[] DELAYS={3500,5000,8000,0};
    private static final String[] DELAY_NAMES={"3.5 seconds","5 seconds","8 seconds","Stay open"};
    private final Activity host;
    private final SharedPreferences preferences;
    private final LanRemote.Companion companion;
    private volatile Activity foreground;
    private LanRemote remote;
    private byte[] page;
    private String problem="";

    RemoteControlSettings(Activity host,SharedPreferences preferences,LanRemote.Companion companion){
        this.host=host;
        this.preferences=preferences;
        this.companion=companion;
        host.getApplication().registerActivityLifecycleCallbacks(this);
    }

    static long controlsTimeout(SharedPreferences preferences){
        return DELAYS[timeoutIndex(preferences)];
    }

    private static int timeoutIndex(SharedPreferences preferences){
        return Math.max(0,Math.min(DELAYS.length-1,preferences.getInt(TIMEOUT,0)));
    }

    void show(){
        ensureServer();
        boolean enabled=preferences.getBoolean(ENABLED,false);
        String status=enabled?(remote==null?"Unavailable":"On"):"Off";
        new AlertDialog.Builder(host).setTitle("Remote Control")
            .setItems(new String[]{
                "Browser companion · "+status,
                "Pair a device",
                "Forget paired devices",
                "Hide playback controls · "+DELAY_NAMES[timeoutIndex(preferences)],
                "Remote buttons",
                "TV Bluetooth settings"
            },(dialog,index)->{
                switch(index){
                    case 0:
                        preferences.edit().putBoolean(ENABLED,!enabled).apply();
                        if(enabled)show();
                        else pairing();
                        break;
                    case 1: pairing();break;
                    case 2: forget();break;
                    case 3: chooseDelay();break;
                    case 4: buttons();break;
                    case 5: PlaybackSettings.deviceSettings(host,Settings.ACTION_BLUETOOTH_SETTINGS);break;
                }
            }).setNegativeButton("Close",null).show();
    }

    private void pairing(){
        ensureServer();
        if(remote==null){
            new AlertDialog.Builder(host).setTitle("Pair a device").setMessage(problem)
                .setPositiveButton("Back",(d,w)->show()).show();
            return;
        }
        new AlertDialog.Builder(host).setTitle("Pair a device")
            .setMessage("On a phone or computer on this network, open:\n\n"+remote.url()
                +"\n\nEnter this code: "+remote.pairCode()+"\n\nThe code expires after 5 minutes.")
            .setPositiveButton("Done",null).setNegativeButton("Back",(d,w)->show()).show();
    }

    private void forget(){
        new AlertDialog.Builder(host).setTitle("Forget paired devices?")
            .setMessage("Connected browsers will need a new code.")
            .setPositiveButton("Forget",(d,w)->{if(remote!=null)remote.forgetRemotes();show();})
            .setNegativeButton("Cancel",(d,w)->show()).show();
    }

    private void chooseDelay(){
        new AlertDialog.Builder(host).setTitle("Hide playback controls")
            .setSingleChoiceItems(DELAY_NAMES,timeoutIndex(preferences),(d,w)->{
                preferences.edit().putInt(TIMEOUT,w).apply();
                d.dismiss();
                show();
            }).setNegativeButton("Back",(d,w)->show()).show();
    }

    private void buttons(){
        new AlertDialog.Builder(host).setTitle("Remote buttons")
            .setMessage("Live TV: Up and Down change channel. Left opens channels. Right opens the guide. OK opens playback controls.\n\n"
                +"Box Office: Left or Right skips 30 seconds with controls hidden. Up, Down or OK opens the controls.\n\n"
                +"Use FauxIQ Companion in a browser to browse the guide and Box Office, or start playback on this TV.")
            .setPositiveButton("Back",(d,w)->show()).show();
    }

    private void ensureServer(){
        if(!preferences.getBoolean(ENABLED,false)){
            stopServer();
            problem="Turn on Browser companion to pair a device.";
            return;
        }
        InetAddress address=LanRemote.localAddress(host);
        if(remote!=null&&remote.boundTo(address))return;
        stopServer();
        if(address==null){
            problem="Connect the TV to Wi-Fi or Ethernet, then open Remote Control again.";
            return;
        }
        if(page==null){
            try(InputStream input=host.getAssets().open("lan-remote.html")){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] buffer=new byte[4096];
                int count;
                while((count=input.read(buffer))!=-1)bytes.write(buffer,0,count);
                page=bytes.toByteArray();
            }catch(IOException error){
                Log.w("FauxIQCompanion","Could not read the companion page.",error);
                problem="The browser companion page is missing. Reinstall the FauxIQ update.";
                return;
            }
        }
        try{
            remote=new LanRemote(address,LanRemote.PORT,page,companion,()->foreground==host);
            problem="";
        }catch(BindException error){
            Log.w("FauxIQCompanion","Could not bind the companion address.",error);
            problem="Could not open "+address.getHostAddress()+":"+LanRemote.PORT
                +". Check the TV’s network connection and choose Pair a device to retry.";
        }catch(IOException error){
            Log.w("FauxIQCompanion","Could not start the browser companion.",error);
            problem="The browser companion could not start. Choose Pair a device to retry.";
        }
    }

    private void stopServer(){
        if(remote!=null){
            remote.close();
            remote=null;
        }
    }

    @Override public void onActivityResumed(Activity activity){foreground=activity;ensureServer();}
    @Override public void onActivityPaused(Activity activity){if(foreground==activity)foreground=null;}
    @Override public void onActivityCreated(Activity activity,Bundle state){}
    @Override public void onActivityStarted(Activity activity){}
    @Override public void onActivityStopped(Activity activity){}
    @Override public void onActivitySaveInstanceState(Activity activity,Bundle state){}
    @Override public void onActivityDestroyed(Activity activity){}

    @Override public void close(){
        foreground=null;
        stopServer();
        host.getApplication().unregisterActivityLifecycleCallbacks(this);
    }
}
