package pl.motoaod;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;

public final class LockTestActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private KeyguardManager km;
    private PowerManager pm;
    private TextView clock, detail;
    private boolean registered, slept, sawLocked, ending;
    private long deadline;
    private void log(String s){
        String line=new SimpleDateFormat("HH:mm:ss.SSS",Locale.US).format(new Date())+" Activity: "+s+" interactive="+pm.isInteractive()+" keyguard="+km.isKeyguardLocked()+" secure="+km.isDeviceSecure()+"\n";
        android.util.Log.i("MotoAoD",line);
        android.content.SharedPreferences p=getSharedPreferences("diagnostics",0);
        String old=p.getString("text","")+line;
        p.edit().putString("text",old.length()>48000?old.substring(old.length()-40000):old).apply();
    }
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            String a=i.getAction();log(a);
            if(Intent.ACTION_SCREEN_OFF.equals(a)){
                if(slept){end("second screen off");return;}
                slept=true;detail.setText("TEST AOD • dotknij zegara, aby zakończyć");
            }else if(Intent.ACTION_SCREEN_ON.equals(a)&&slept){
                h.postDelayed(()->{if(!ending){log("after wake");if(km.isKeyguardLocked())sawLocked=true;}},300);
            }else if(Intent.ACTION_USER_PRESENT.equals(a)&&slept)end("system unlocked");
        }
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        km=getSystemService(KeyguardManager.class);pm=getSystemService(PowerManager.class);
        if(!km.isDeviceSecure()){Toast.makeText(this,"Test wymaga ustawionej blokady ekranu",Toast.LENGTH_LONG).show();finish();return;}
        setShowWhenLocked(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp=getWindow().getAttributes();
        lp.screenBrightness=.10f;getWindow().setAttributes(lp);
        getWindow().setStatusBarColor(Color.BLACK);getWindow().setNavigationBarColor(Color.BLACK);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setGravity(Gravity.CENTER_HORIZONTAL);l.setBackgroundColor(Color.BLACK);
        clock=new TextView(this);clock.setTextSize(58);clock.setTextColor(0xffdddddd);clock.setGravity(Gravity.CENTER);
        detail=new TextView(this);detail.setTextSize(14);detail.setTextColor(0xffbbbbbb);detail.setGravity(Gravity.CENTER);
        detail.setText("TEST Activity: naciśnij Power, potem ponownie Power. Dotknij zegara, aby zakończyć.");
        l.setPadding(24,Math.round(getResources().getDisplayMetrics().heightPixels*.18f),24,24);
        l.addView(clock,new LinearLayout.LayoutParams(-1,-2));l.addView(detail,new LinearLayout.LayoutParams(-1,-2));
        clock.setOnClickListener(v->end("clock exit"));detail.setOnClickListener(v->end("detail exit"));
        setContentView(l);
        IntentFilter filter=new IntentFilter();filter.addAction(Intent.ACTION_SCREEN_OFF);filter.addAction(Intent.ACTION_SCREEN_ON);filter.addAction(Intent.ACTION_USER_PRESENT);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(receiver,filter);
        registered=true;deadline=SystemClock.elapsedRealtime()+120000;log("created");h.post(tick);
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(ending)return;
            clock.setText(new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date()));
            if(slept&&km.isKeyguardLocked())sawLocked=true;
            if(sawLocked&&!km.isKeyguardLocked()){end("keyguard gone");return;}
            if(SystemClock.elapsedRealtime()>=deadline){end("timeout");return;}
            h.postDelayed(this,500);
        }
    };
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(km!=null&&pm!=null)log("window focus="+focus);}
    @Override protected void onResume(){super.onResume();if(km!=null&&pm!=null)log("resume");}
    @Override protected void onPause(){if(km!=null&&pm!=null)log("pause");super.onPause();}
    private void end(String why){if(ending)return;ending=true;log("end "+why);finish();}
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);if(registered)unregisterReceiver(receiver);super.onDestroy();}
}
