package pl.motoaod;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.*;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

public final class LockTestActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private KeyguardManager km;
    private PowerManager pm;
    private BatteryManager bm;
    private SharedPreferences prefs;
    private ClockView view;
    private boolean registered,slept,sawLocked,ending,authPending,wakeRequested;
    private int method, samples;
    private long deadline,lastSample,measureStart,lastMinute=-1,validMs;
    private double sumMaMs,sumMwMs;
    private float lastMa=Float.NaN,lastMw=Float.NaN;
    private PowerManager.WakeLock cpu,wake;
    private CancellationSignal cancel;
    private void log(String s){
        String line=new SimpleDateFormat("HH:mm:ss.SSS",Locale.US).format(new Date())+" Activity: "+s+" interactive="+pm.isInteractive()+" keyguard="+km.isKeyguardLocked()+" secure="+km.isDeviceSecure()+"\n";
        android.util.Log.i("MotoAoD",line);
        SharedPreferences p=getSharedPreferences("diagnostics",0);
        String old=p.getString("text","")+line;
        p.edit().putString("text",old.length()>48000?old.substring(old.length()-40000):old).apply();
    }
    private void releaseWake(){
        if(cpu!=null){if(cpu.isHeld())cpu.release();cpu=null;}
        if(wake!=null){if(wake.isHeld())wake.release();wake=null;}
    }
    private final Runnable wakeAttempt=()->{
        if(ending||pm.isInteractive()){releaseWake();return;}
        try{
            wake=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK|PowerManager.ACQUIRE_CAUSES_WAKEUP,"MotoAoD:ActivityWake");
            wake.setReferenceCounted(false);wake.acquire(5000);
            log("one wake request");
        }catch(RuntimeException e){log("wake error "+e);releaseWake();}
    };
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            String a=i.getAction();log(a);
            if(Intent.ACTION_SCREEN_OFF.equals(a)){
                if(slept){end("second screen off");return;}
                slept=true;view.invalidate();
                if(prefs.getBoolean("activityWake",true)&&!wakeRequested){
                    wakeRequested=true;
                    try{
                        cpu=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoAoD:ActivityPending");
                        cpu.setReferenceCounted(false);cpu.acquire(8000);
                        h.postDelayed(wakeAttempt,500);
                    }catch(RuntimeException e){log("pending wake error "+e);releaseWake();}
                }
            }else if(Intent.ACTION_SCREEN_ON.equals(a)&&slept){
                h.removeCallbacks(wakeAttempt);releaseWake();
                h.postDelayed(()->{if(!ending){log("after wake");if(km.isKeyguardLocked())sawLocked=true;view.invalidate();}},300);
            }else if(Intent.ACTION_USER_PRESENT.equals(a)&&slept)end("system unlocked");
        }
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        km=getSystemService(KeyguardManager.class);pm=getSystemService(PowerManager.class);bm=getSystemService(BatteryManager.class);
        prefs=getSharedPreferences("aod",0);
        if(!km.isDeviceSecure()){android.widget.Toast.makeText(this,"Test wymaga ustawionej blokady ekranu",android.widget.Toast.LENGTH_LONG).show();finish();return;}
        if(b!=null){finish();return;}
        method=prefs.getInt("activityAuth",0);
        setShowWhenLocked(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp=getWindow().getAttributes();
        lp.screenBrightness=prefs.getInt("activityBrightness",3)/100f;
        Display display=getDisplay();
        if(display!=null && prefs.getBoolean("activityLowHz",true)){
            Display.Mode current=display.getMode(),best=current;
            for(Display.Mode m:display.getSupportedModes()){
                if(m.getPhysicalWidth()==current.getPhysicalWidth()&&m.getPhysicalHeight()==current.getPhysicalHeight()&&m.getRefreshRate()<best.getRefreshRate())best=m;
            }
            lp.preferredDisplayModeId=best.getModeId();
            lp.preferredRefreshRate=best.getRefreshRate();
            log("requested refresh="+best.getRefreshRate()+"Hz mode="+best.getModeId());
        }
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(lp);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.BLACK);getWindow().setNavigationBarColor(Color.BLACK);
        view=new ClockView();setContentView(view);immersive();
        IntentFilter filter=new IntentFilter();filter.addAction(Intent.ACTION_SCREEN_OFF);filter.addAction(Intent.ACTION_SCREEN_ON);filter.addAction(Intent.ACTION_USER_PRESENT);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(receiver,filter);
        registered=true;deadline=SystemClock.elapsedRealtime()+prefs.getInt("activitySeconds",120)*1000L;
        log("created D"+(method+1)+" autoWake="+prefs.getBoolean("activityWake",true)+" brightness="+lp.screenBrightness);
        h.post(tick);
    }
    private void immersive(){
        WindowInsetsController c=getWindow().getInsetsController();
        if(c!=null){c.hide(WindowInsets.Type.systemBars());c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);}
    }
    private void authenticate(){
        if(ending||authPending)return;
        if(!slept||!km.isKeyguardLocked()){log("auth skipped: not locked");end("not locked");return;}
        log("user selected D"+(method+1));
        if(method==0){end("D1 expose system keyguard");return;}
        authPending=true;
        if(method==1){
            try{
                km.requestDismissKeyguard(this,new KeyguardManager.KeyguardDismissCallback(){
                    @Override public void onDismissSucceeded(){log("D2 system dismiss succeeded; deviceLocked="+km.isDeviceLocked());end("D2 success");}
                    @Override public void onDismissCancelled(){log("D2 cancelled");end("D2 cancelled; return to keyguard");}
                    @Override public void onDismissError(){log("D2 error");end("D2 error; return to keyguard");}
                });
            }catch(RuntimeException e){log("D2 exception "+e);end("D2 failed");}
        }else{
            try{
                int allowed=BiometricManager.Authenticators.BIOMETRIC_STRONG;
                int available=getSystemService(BiometricManager.class).canAuthenticate(allowed);
                log("D3 canAuthenticate="+available);
                if(available!=BiometricManager.BIOMETRIC_SUCCESS){end("D3 unavailable");return;}
                cancel=new CancellationSignal();
                BiometricPrompt prompt=new BiometricPrompt.Builder(this)
                    .setTitle("MotoAoD – test biometrii aplikacji")
                    .setSubtitle("To nie jest odblokowanie telefonu")
                    .setAllowedAuthenticators(allowed)
                    .setNegativeButton("Anuluj",getMainExecutor(),(d,w)->end("D3 user cancel"))
                    .build();
                prompt.authenticate(cancel,getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
                        log("D3 app biometric success; deviceLocked="+km.isDeviceLocked()+" keyguard="+km.isKeyguardLocked());
                        end("D3 finished; native keyguard remains authoritative");
                    }
                    @Override public void onAuthenticationFailed(){log("D3 app biometric not recognized");}
                    @Override public void onAuthenticationError(int code,CharSequence msg){log("D3 error "+code+" "+msg);end("D3 error");}
                });
            }catch(RuntimeException e){log("D3 exception "+e);end("D3 failed");}
        }
    }
    private void sample(long now){
        int ua=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int mv=b==null?-1:b.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1);
        boolean valid=ua!=Integer.MIN_VALUE&&ua<0&&mv>0;
        if(lastSample>0&&now-lastSample<=7000&&valid&&!Float.isNaN(lastMa)){
            long dt=now-lastSample;validMs+=dt;sumMaMs+=(lastMa+(-ua/1000f))*.5*dt;sumMwMs+=(lastMw+(-ua/1000f*mv/1000f))*.5*dt;
        }
        lastMa=valid?-ua/1000f:Float.NaN;lastMw=valid?lastMa*mv/1000f:Float.NaN;
        lastSample=now;if(valid)samples++;
        if(measureStart==0)measureStart=now;
        Display d=getDisplay();
        log("sample n="+samples+" current_uA="+ua+" voltage_mV="+mv+" display="+(d==null?-1:d.getState())+" refresh="+(d==null?0:d.getRefreshRate())+"Hz avg_mA="+(validMs>0?String.format(Locale.US,"%.1f",sumMaMs/validMs):"n/a"));
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(ending)return;
            long now=SystemClock.elapsedRealtime();
            if(slept&&km.isKeyguardLocked())sawLocked=true;
            if(sawLocked&&!km.isKeyguardLocked()){end("keyguard gone");return;}
            if(now>=deadline){end("timeout");return;}
            if(slept&&pm.isInteractive()&&km.isKeyguardLocked()&&!authPending&&hasWindowFocus()){
                if(lastSample==0||now-lastSample>=5000)sample(now);
            }else{lastSample=0;lastMa=Float.NaN;lastMw=Float.NaN;}
            long minute=System.currentTimeMillis()/60000L;
            if(minute!=lastMinute){lastMinute=minute;view.invalidate();}
            h.postDelayed(this,500);
        }
    };
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(km!=null&&pm!=null){log("window focus="+focus);if(focus&&!authPending)immersive();}}
    @Override protected void onResume(){super.onResume();if(km!=null&&pm!=null)log("resume");}
    @Override protected void onPause(){if(km!=null&&pm!=null)log("pause");super.onPause();}
    private void end(String why){
        if(ending)return;ending=true;
        h.removeCallbacksAndMessages(null);releaseWake();
        if(cancel!=null&&!cancel.isCanceled())cancel.cancel();
        log("end "+why+" samples="+samples+" measured_s="+(validMs/1000)+" avg_mA="+(validMs>0?String.format(Locale.US,"%.1f",sumMaMs/validMs):"n/a")+" avg_mW="+(validMs>0?String.format(Locale.US,"%.1f",sumMwMs/validMs):"n/a")+" estimated_mAh="+String.format(Locale.US,"%.3f",sumMaMs/3600000d));
        finish();
    }
    @Override protected void onDestroy(){ending=true;h.removeCallbacksAndMessages(null);releaseWake();if(cancel!=null&&!cancel.isCanceled())cancel.cancel();if(registered)unregisterReceiver(receiver);super.onDestroy();}
    private final class ClockView extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        ClockView(){super(LockTestActivity.this);setBackgroundColor(Color.BLACK);setContentDescription("Zegar MotoAoD. Dotknij górnej części aby zakończyć, dolnego pola aby rozpocząć systemowe uwierzytelnianie.");}
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),ht=getHeight(),x=w*prefs.getFloat("x",.5f),y=ht*prefs.getFloat("y",.83f),r=w*prefs.getInt("radius",8)/100f;
            float shift=((System.currentTimeMillis()/60000L)%7)-3;
            p.setColor(0xffb0b0b0);p.setTextAlign(Paint.Align.CENTER);p.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));p.setTextSize(w*.16f);
            c.drawText(new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date()),w/2+shift,ht*.24f+shift,p);
            p.setTextSize(w*.038f);c.drawText(new SimpleDateFormat("EEE, d MMM",Locale.getDefault()).format(new Date())+" · "+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+"%",w/2+shift,ht*.29f+shift,p);
            p.setTextSize(w*.032f);
            c.drawText(!slept?"Naciśnij Power, aby rozpocząć":"TEST D"+(method+1)+" · dotknij zegara, aby zakończyć",w/2,ht*.35f,p);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(2,w*.003f));p.setColor(0xff607d8b);c.drawCircle(x,y,r,p);p.setStyle(Paint.Style.FILL);p.setTextSize(w*.035f);p.setColor(0xffb0b0b0);
            c.drawText("D"+(method+1),x,y+w*.012f,p);
            c.drawText(method==0?"Ekran blokady":method==1?"Odblokowanie systemowe":"Test biometrii aplikacji",w/2,Math.min(ht*.96f,y+r+w*.065f),p);
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(e.getActionMasked()==MotionEvent.ACTION_UP){
                float x=getWidth()*prefs.getFloat("x",.5f),y=getHeight()*prefs.getFloat("y",.83f),r=getWidth()*prefs.getInt("radius",8)/100f;
                if(Math.hypot(e.getX()-x,e.getY()-y)<=r*1.35){performClick();authenticate();}
                else if(e.getY()<getHeight()*.42f){performClick();end("clock exit");}
                return true;
            }return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
