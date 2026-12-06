package pl.motoaod;

import android.app.Service;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.provider.Settings;
import android.hardware.input.InputManager;
import android.app.KeyguardManager;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;

import android.hardware.display.DisplayManager;
import java.text.SimpleDateFormat;
import java.util.*;

public class AodService extends Service {
    static AodService instance;
    private Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private PowerManager pm;
    private KeyguardManager km;
    private BatteryManager bm;
    private SharedPreferences prefs;
    private PowerManager.WakeLock wakeLock, keepLock, pendingCpu;
    private final ArrayList<ClockView> windows = new ArrayList<>();
    private boolean armed, active, pending, registered;
    private long deadline, armDeadline, lastSample, lastMinute;
    private int width,height;
    private Rect hole;
    private int mode;
    private static final String LOG="diagnostics";
    static synchronized String readLog(Context c){return c.getSharedPreferences(LOG,0).getString("text","");}
    static synchronized void clearLog(Context c){c.getSharedPreferences(LOG,0).edit().clear().apply();}
    private void record(String s){
        String line=new SimpleDateFormat("HH:mm:ss.SSS",Locale.US).format(new Date())+" "+s;
        android.util.Log.i("MotoAoD",line);
        synchronized(AodService.class){
            String old=readLog(this);String next=old+line+"\n";
            if(next.length()>48000)next=next.substring(next.length()-40000);
            getSharedPreferences(LOG,0).edit().putString("text",next).apply();
        }
    }
    private static String displayState(int state) {
        switch(state) {
            case Display.STATE_OFF: return "OFF";
            case Display.STATE_ON: return "ON";
            case Display.STATE_DOZE: return "DOZE";
            case Display.STATE_DOZE_SUSPEND: return "DOZE_SUSPEND";
            default: return Integer.toString(state);
        }
    }
    private String state(){
        Display d=((DisplayManager)getSystemService(DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY);
        int current=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        int avg=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
        Intent battery=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int mv=battery==null?-1:battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1);
        return "interactive="+pm.isInteractive()+" keyguard="+km.isKeyguardLocked()+" display="+(d==null?"?":displayState(d.getState()))+" refresh="+(d==null?0:d.getRefreshRate())+"Hz current_uA="+current+" avg_uA="+avg+" voltage_mV="+mv+" battery="+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+"%";
    }
    @Override public void onCreate(){
        super.onCreate();instance=this;
        wm=(WindowManager)getSystemService(WINDOW_SERVICE);pm=(PowerManager)getSystemService(POWER_SERVICE);
        km=(KeyguardManager)getSystemService(KEYGUARD_SERVICE);bm=(BatteryManager)getSystemService(BATTERY_SERVICE);
        prefs=getSharedPreferences("aod",0);
        IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_SCREEN_OFF);f.addAction(Intent.ACTION_SCREEN_ON);f.addAction(Intent.ACTION_USER_PRESENT);
        if(!registered){if(Build.VERSION.SDK_INT>=33)registerReceiver(events,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(events,f);registered=true;}
        record("overlay service created "+Build.MANUFACTURER+" "+Build.MODEL+" API "+Build.VERSION.SDK_INT+" "+state());
        h.removeCallbacks(tick);h.post(tick);
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null && "stop".equals(intent.getAction())){stopTest("notification stop");stopSelf();return START_NOT_STICKY;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("aod_test","MotoAoD test",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,AodService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,"aod_test").setSmallIcon(R.drawable.ic_aod).setContentTitle("MotoAoD – test nakładki").setContentText("Test ograniczony czasowo").setOngoing(true).addAction(new Notification.Action.Builder(null,"Przerwij",stop).build()).build();
        startForeground(1,n);
        if(!Settings.canDrawOverlays(this)){stopSelf();return START_NOT_STICKY;}
        arm();return START_NOT_STICKY;
    }
    public void arm(){
        if(armed||active||pending)return;
        armed=true;armDeadline=SystemClock.elapsedRealtime()+30000;
        record("armed mode="+prefs.getInt("mode",1)+" wake="+prefs.getBoolean("wake",false)+" "+state());
    }
    private final BroadcastReceiver events=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            String a=i.getAction();record(a+" "+state());
            if(Intent.ACTION_USER_PRESENT.equals(a)){stopTest("unlocked");return;}
            if(Intent.ACTION_SCREEN_OFF.equals(a)){
                if(active||pending){stopTest("second Power / screen off");return;}
                if(!armed||SystemClock.elapsedRealtime()>armDeadline){armed=false;return;}
                armed=false;pending=true;deadline=SystemClock.elapsedRealtime()+10000;
                if(prefs.getBoolean("wake",false)){
                    try {
                        pendingCpu=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoAoD:Pending");
                        pendingCpu.setReferenceCounted(false);pendingCpu.acquire(12000);
                    }catch(RuntimeException e){record("pending cpu lock failed "+e);}
                    h.postDelayed(wakeAttempt,500);
                }
            } else if(Intent.ACTION_SCREEN_ON.equals(a)&&pending){h.postDelayed(showAttempt,150);}
        }
    };
    private final Runnable wakeAttempt=()->{
        if(!pending)return;
        if(!pm.isInteractive()){
            try{
                wakeLock=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK|PowerManager.ACQUIRE_CAUSES_WAKEUP,"MotoAoD:Wake");
                wakeLock.setReferenceCounted(false);wakeLock.acquire(8000);
                record("wake requested "+state());
            }catch(RuntimeException e){record("wake failed "+e);}
        }
        h.postDelayed(this.showAttempt,250);
    };
    private final Runnable showAttempt=()->{
        if(!pending||active)return;
        if(pm.isInteractive()&&km.isKeyguardLocked())show();
    };
    private void show(){
        if(!pending||!km.isKeyguardLocked()||!pm.isInteractive())return;
        pending=false;mode=prefs.getInt("mode",0);
        Rect b=wm.getMaximumWindowMetrics().getBounds();width=b.width();height=b.height();
        if(width>=height){stopTest("portrait required");return;}
        int x=Math.round(width*prefs.getFloat("x",.5f)),y=Math.round(height*prefs.getFloat("y",.83f)),r=Math.round(width*prefs.getInt("radius",8)/100f);
        hole=new Rect(Math.max(0,x-r),Math.max(0,y-r),Math.min(width,x+r),Math.min(height,y+r));
        int seconds=prefs.getInt("seconds",120);deadline=SystemClock.elapsedRealtime()+seconds*1000L;
        try{
            if(mode==1){
                add(0,0,width,hole.top,false);
                add(0,hole.bottom,width,height-hole.bottom,false);
                add(0,hole.top,hole.left,hole.height(),false);
                add(hole.right,hole.top,width-hole.right,hole.height(),false);
            }else add(0,0,width,height,mode==0);
            active=true;
            if(prefs.getBoolean("keep",true)){
                try{keepLock=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK,"MotoAoD:Keep");
                    keepLock.setReferenceCounted(false);keepLock.acquire(seconds*1000L+1000);}
                catch(RuntimeException e){record("keep lock failed "+e);}
            }
            releaseWake();lastSample=0;lastMinute=-1;
            record("overlay added mode="+mode+" screen="+width+"x"+height+" hole="+hole+" "+state());
        }catch(RuntimeException e){record("overlay failed "+e);stopTest("overlay error");}
    }
    private void add(int x,int y,int w,int ht,boolean cut){
        if(w<=0||ht<=0)return;
        ClockView v=new ClockView(x,y,cut);
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(w,ht,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.LEFT;lp.x=x;lp.y=y;lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        float max=0.8f;
        if(Build.VERSION.SDK_INT>=31)max=getSystemService(InputManager.class).getMaximumObscuringOpacityForTouch();
        lp.alpha=Math.min(0.75f,max);
        lp.screenBrightness=prefs.getInt("brightness",3)/100f;lp.setTitle("MotoAoD test overlay");
        wm.addView(v,lp);windows.add(v);
        v.post(()->{if(active){int[] loc=new int[2];v.getLocationOnScreen(loc);record("window actual="+loc[0]+","+loc[1]+" "+v.getWidth()+"x"+v.getHeight());}});
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            long now=SystemClock.elapsedRealtime();
            if(armed&&now>armDeadline)stopTest("arm expired");
            if(pending){
                if(now>deadline)stopTest("wake timeout");
                else if(pm.isInteractive()&&km.isKeyguardLocked())show();
            }
            if(active){
                if(!km.isKeyguardLocked()||!pm.isInteractive()||now>=deadline)stopTest("unlock / screen off / timeout");
                else{
                    long minute=System.currentTimeMillis()/60000L;
                    if(minute!=lastMinute){lastMinute=minute;for(View v:windows)v.invalidate();}
                    if(now-lastSample>=10000){lastSample=now;record("sample "+state());}
                }
            }
            h.postDelayed(this,active||pending?250:1000);
        }
    };
    private void releaseWake(){if(pendingCpu!=null){if(pendingCpu.isHeld())pendingCpu.release();pendingCpu=null;}if(wakeLock!=null){if(wakeLock.isHeld())wakeLock.release();wakeLock=null;}}
    public void stopTest(String reason){
        boolean was=active||armed||pending||!windows.isEmpty();
        armed=false;active=false;pending=false;h.removeCallbacks(wakeAttempt);h.removeCallbacks(showAttempt);
        for(View v:windows){try{wm.removeViewImmediate(v);}catch(RuntimeException ignored){}}
        windows.clear();releaseWake();
        if(keepLock!=null){if(keepLock.isHeld())keepLock.release();keepLock=null;}
        if(was)record("stop: "+reason+" "+state());
        stopSelf();
    }
    @Override public void onDestroy(){
        stopTest("destroy");h.removeCallbacksAndMessages(null);stopForeground(STOP_FOREGROUND_REMOVE);if(registered){unregisterReceiver(events);registered=false;}if(instance==this)instance=null;super.onDestroy();
    }
    private class ClockView extends View {
        final int ox,oy;final boolean cut;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        ClockView(int x,int y,boolean cut){super(AodService.this);ox=x;oy=y;this.cut=cut;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            c.save();
            if(cut){Path path=new Path();path.addCircle(hole.exactCenterX(),hole.exactCenterY(),hole.width()/2f,Path.Direction.CW);c.clipOutPath(path);}
            c.drawColor(Color.BLACK);c.translate(-ox,-oy);
            int shift=(int)((System.currentTimeMillis()/60000)%7)-3;
            paint.setTextAlign(Paint.Align.CENTER);paint.setColor(0xffb0b0b0);paint.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));paint.setTextSize(width*.16f);
            c.drawText(new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date()),width/2f+shift,height*.24f+shift,paint);
            paint.setTextSize(width*.038f);
            c.drawText(new SimpleDateFormat("EEE, d MMM",Locale.getDefault()).format(new Date())+"  ·  "+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+"%",width/2f+shift,height*.29f+shift,paint);
            c.restore();
        }
    }
}
