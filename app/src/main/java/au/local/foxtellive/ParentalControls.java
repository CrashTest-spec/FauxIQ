package au.local.foxtellive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Base64;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Optional PIN gates for FauxIQ's content and launcher shortcuts. */
final class ParentalControls {
    static final int BOX_OFFICE=1, SPORTS=2, LIVE_TV=4, APPS=8;
    private static final int SETUP=16;
    private static final String[] LABELS={"Box Office","Sports","Live TV","Apps and Play Store"};
    private static final long UNLOCK_MS=5*60*1000;
    private final Activity host;
    private final SharedPreferences prefs;
    private AlertDialog challenge;
    private int unlocked;
    private long unlockUntil;

    ParentalControls(Activity host){
        this.host=host;
        prefs=host.getSharedPreferences("parental",Context.MODE_PRIVATE);
    }

    void lockAgain(){unlocked=0;unlockUntil=0;}

    boolean protectedSection(int section){
        return (section & prefs.getInt("sections",0))!=0 && hasPin();
    }

    boolean locked(int section){
        int enabled=prefs.getInt("sections",0);
        if((section&enabled)==0||!hasPin())return false;
        if(SystemClock.elapsedRealtime()>=unlockUntil)lockAgain();
        return (section&enabled&~unlocked)!=0;
    }

    void allow(int section,Runnable action,Runnable cancelled){
        if(!locked(section)){action.run();return;}
        unlock(section,action,cancelled);
    }

    private boolean hasPin(){return prefs.contains("hash");}

    void settings(){
        if(!hasPin()){newPin();return;}
        unlock(SETUP,this::options,()->{});
    }

    private void options(){
        new AlertDialog.Builder(host).setTitle("Parental Control")
            .setItems(new String[]{"Choose locked sections","Change PIN","Remove PIN"},(dialog,index)->{
                if(index==0)sections();
                else if(index==1)newPin();
                else new AlertDialog.Builder(host).setTitle("Remove parental PIN?")
                    .setPositiveButton("Remove",(d,w)->{
                        if(prefs.edit().clear().commit())lockAgain();
                        else Toast.makeText(host,"Could not save parental settings.",Toast.LENGTH_SHORT).show();
                    }).setNegativeButton("Cancel",null).show();
            }).setNegativeButton("Close",null).show();
    }

    private void sections(){
        int current=prefs.getInt("sections",0);
        boolean[] checked=new boolean[LABELS.length];
        for(int index=0;index<checked.length;index++)checked[index]=(current&(1<<index))!=0;
        new AlertDialog.Builder(host).setTitle("Lock sections in FauxIQ")
            .setMultiChoiceItems(LABELS,checked,(dialog,index,selected)->checked[index]=selected)
            .setPositiveButton("Save",(dialog,which)->{
                int mask=0;
                for(int index=0;index<checked.length;index++)if(checked[index])mask|=1<<index;
                if(prefs.edit().putInt("sections",mask).commit())lockAgain();
                else Toast.makeText(host,"Could not save parental settings.",Toast.LENGTH_SHORT).show();
            }).setNegativeButton("Cancel",null).show();
    }

    private EditText pinField(String hint){
        EditText field=new EditText(host);
        field.setHint(hint);
        field.setSaveEnabled(false);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        return field;
    }

    private void newPin(){
        EditText pin=pinField("New PIN");
        EditText confirm=pinField("Confirm PIN");
        LinearLayout fields=new LinearLayout(host);
        fields.setOrientation(LinearLayout.VERTICAL);
        int inset=Math.round(24*host.getResources().getDisplayMetrics().density);
        fields.setPadding(inset,0,inset,0);
        pin.setId(android.view.View.generateViewId());
        confirm.setId(android.view.View.generateViewId());
        pin.setNextFocusDownId(confirm.getId());
        pin.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        fields.addView(pin);
        fields.addView(confirm);
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("Choose a PIN with 4 to 8 digits")
            .setView(fields).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            String value=pin.getText().toString();
            if(!value.matches("[0-9]{4,8}")){pin.setError("Enter 4 to 8 digits.");pin.requestFocus();return;}
            if(!value.contentEquals(confirm.getText())){confirm.setError("Enter the same PIN.");confirm.requestFocus();return;}
            try{
                byte[] salt=new byte[16];
                new SecureRandom().nextBytes(salt);
                boolean saved=prefs.edit().putString("salt",encode(salt)).putString("hash",encode(derive(value,salt)))
                    .remove("attempts").remove("retry").commit();
                if(!saved){pin.setError("Could not save the PIN.");return;}
                lockAgain();
                dialog.dismiss();
                sections();
            }catch(GeneralSecurityException error){pin.setError("Could not save the PIN.");}
        }));
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        pin.requestFocus();
    }

    private void unlock(int section,Runnable action,Runnable cancelled){
        if(challenge!=null&&challenge.isShowing()){cancelled.run();return;}
        EditText field=pinField("Parental PIN");
        boolean[] accepted={false};
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("Enter parental PIN").setView(field)
            .setPositiveButton("Unlock",null).setNegativeButton("Cancel",null).create();
        challenge=dialog;
        dialog.setOnDismissListener(ignored->{
            field.setText("");
            if(challenge==dialog)challenge=null;
            if(!accepted[0])cancelled.run();
        });
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            long now=System.currentTimeMillis();
            if(prefs.getLong("retry",0)>now){field.setError("Wait 30 seconds and try again.");return;}
            String pin=field.getText().toString();
            if(verify(pin)){
                prefs.edit().remove("attempts").remove("retry").apply();
                if(section!=SETUP){
                    unlocked|=section;
                    unlockUntil=SystemClock.elapsedRealtime()+UNLOCK_MS;
                }
                accepted[0]=true;
                dialog.dismiss();
                action.run();
                return;
            }
            int attempts=prefs.getInt("attempts",0)+1;
            SharedPreferences.Editor state=prefs.edit().putInt("attempts",attempts>=5?0:attempts);
            if(attempts>=5)state.putLong("retry",now+30000);
            state.apply();
            field.setText("");
            field.setError(attempts>=5?"Wait 30 seconds and try again.":"Incorrect PIN.");
        }));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setOnEditorActionListener((v,actionId,event)->{
            if(actionId!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        field.requestFocus();
    }

    private boolean verify(String pin){
        if(!pin.matches("[0-9]{4,8}"))return false;
        try{
            byte[] salt=Base64.decode(prefs.getString("salt",""),Base64.NO_WRAP);
            byte[] expected=Base64.decode(prefs.getString("hash",""),Base64.NO_WRAP);
            return MessageDigest.isEqual(expected,derive(pin,salt));
        }catch(GeneralSecurityException|IllegalArgumentException error){return false;}
    }

    private static byte[] derive(String pin,byte[] salt)throws GeneralSecurityException{
        char[] input=pin.toCharArray();
        PBEKeySpec spec=new PBEKeySpec(input,salt,120000,256);
        try{return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();}
        finally{spec.clearPassword();Arrays.fill(input,'\0');}
    }

    private static String encode(byte[] data){return Base64.encodeToString(data,Base64.NO_WRAP);}
}
