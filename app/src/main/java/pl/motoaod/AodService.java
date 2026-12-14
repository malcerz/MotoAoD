package pl.motoaod;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

public final class AodService extends Service {
    static AodService instance;
    private static final String LOG="diagnostics";
    private static final long SESSION_MAX=12*60*60*1000L;
    private static final int LOW_BATTERY=10;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayList<ClockView> windows=new ArrayList<>();
    private WindowManager wm;
    private PowerManager pm;
    private KeyguardManager km;
    private BatteryManager bm;
    private SharedPreferences prefs;
    private PowerManager.WakeLock wakeLock,keepLock,pendingCpu;
    private boolean registered,running,pending,active,blockedUntilUnlock;
    private long deadline,lastSample,lastMinute;
    private int width,height;
    private Rect hole;
    static synchronized String readLog(Context c){return c.getSharedPreferences(LOG,0).getString("text","");}
    static synchronized void clearLog(Context c){c.getSharedPreferences(LOG,0).edit().clear().apply();}
    private void record(String s){
        String line=new SimpleDateFormat("HH:mm:ss.SSS",Locale.US).format(new Date())+" "+s;
        android.util.Log.i("MotoAoD",line);
        synchronized(AodService.class){String next=readLog(this)+line+"\n";if(next.length()>48000)next=next.substring(next.length()-40000);getSharedPreferences(LOG,0).edit().putString("text",next).apply();}
    }
    private static String displayState(int state){
        switch(state){case Display.STATE_OFF:return "OFF";case Display.STATE_ON:return "ON";case Display.STATE_DOZE:return "DOZE";case Display.STATE_DOZE_SUSPEND:return "DOZE_SUSPEND";default:return Integer.toString(state);}
    }
    private String state(){
        Display d=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return "interactive="+pm.isInteractive()+" keyguard="+km.isKeyguardLocked()+" display="+(d==null?"?":displayState(d.getState()))+" refresh="+(d==null?0:d.getRefreshRate())+"Hz current_uA="+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)+" avg_uA="+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)+" voltage_mV="+(b==null?-1:b.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1))+" battery="+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+"%";
    }
    private boolean lowBattery(){
        int level=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        return level>=0&&level<=LOW_BATTERY&&!bm.isCharging();
    }
    @Override public void onCreate(){
        super.onCreate();instance=this;
        wm=getSystemService(WindowManager.class);pm=getSystemService(PowerManager.class);km=getSystemService(KeyguardManager.class);bm=getSystemService(BatteryManager.class);prefs=getSharedPreferences("aod",0);
        IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_SCREEN_OFF);f.addAction(Intent.ACTION_SCREEN_ON);f.addAction(Intent.ACTION_USER_PRESENT);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(events,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(events,f);
        registered=true;
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&"stop".equals(intent.getAction())){prefs.edit().putBoolean("enabled",false).apply();stopTest("notification stop");return START_NOT_STICKY;}
        if(!prefs.getBoolean("enabled",false)||!Settings.canDrawOverlays(this)||!km.isDeviceSecure()){stopSelf();return START_NOT_STICKY;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("aod_active","MotoAoD",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,AodService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n=new Notification.Builder(this,"aod_active").setSmallIcon(R.drawable.ic_aod).setContentTitle("MotoAoD włączone").setContentText("Natywny ekran uśpienia • dotknij, aby otworzyć").setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_SECRET).addAction(new Notification.Action.Builder(null,"Wyłącz",stop).build()).build();
        startForeground(1,n);
        if(!running){
            running=true;
            blockedUntilUnlock=km.isKeyguardLocked();
            record("service enabled; mode=B wake=true keep=true brightness=3% "+state());
        }
        return START_STICKY;
    }
    private final BroadcastReceiver events=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(!running)return;
            String a=i.getAction();
            if(Intent.ACTION_USER_PRESENT.equals(a)){
                endSession("unlocked");blockedUntilUnlock=false;return;
            }
            if(Intent.ACTION_SCREEN_OFF.equals(a)){
                record("SCREEN_OFF "+state());
                if(active||pending){blockedUntilUnlock=true;endSession("second Power / screen off");return;}
                if(blockedUntilUnlock)return;
                if(lowBattery()){blockedUntilUnlock=true;record("skipped: battery <=10%");return;}
                if(!Settings.canDrawOverlays(AodService.this)||!km.isDeviceSecure()){stopTest("permission or secure lock lost");return;}
                begin();
            }else if(Intent.ACTION_SCREEN_ON.equals(a)){
                if(pending)h.postDelayed(showAttempt,150);
                if(!km.isKeyguardLocked()){blockedUntilUnlock=false;if(active||pending)endSession("screen on, unlocked");}
            }
        }
    };
    private void begin(){
        pending=true;deadline=SystemClock.elapsedRealtime()+10000;
        try{
            pendingCpu=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoAoD:Pending");
            pendingCpu.setReferenceCounted(false);pendingCpu.acquire(12000);
        }catch(RuntimeException e){record("pending cpu lock failed "+e);}
        h.postDelayed(wakeAttempt,500);h.removeCallbacks(tick);h.postDelayed(tick,250);
    }
    private final Runnable wakeAttempt=new Runnable(){public void run(){
        if(!running||!pending)return;
        if(!km.isKeyguardLocked()){
            record("waiting for secure keyguard before wake");
            if(SystemClock.elapsedRealtime()<deadline)h.postDelayed(this,250);
            return;
        }
        if(!pm.isInteractive()){
            try{
                wakeLock=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK|PowerManager.ACQUIRE_CAUSES_WAKEUP,"MotoAoD:Wake");
                wakeLock.setReferenceCounted(false);wakeLock.acquire(8000);
                record("wake requested "+state());
            }catch(RuntimeException e){record("wake failed "+e);}
        }
        h.postDelayed(showAttempt,250);
    }};
    private final Runnable showAttempt=()->{if(running&&pending&&pm.isInteractive()&&km.isKeyguardLocked())show();};
    private void show(){
        if(!pending||!km.isKeyguardLocked()||!pm.isInteractive())return;
        pending=false;h.removeCallbacks(wakeAttempt);h.removeCallbacks(showAttempt);
        Rect b=wm.getMaximumWindowMetrics().getBounds();width=b.width();height=b.height();
        if(width>=height){blockedUntilUnlock=true;endSession("portrait required");return;}
        int x=Math.round(width*.51f),y=Math.round(height*.7725f),r=Math.round(width*.08f);
        hole=new Rect(Math.max(0,x-r),Math.max(0,y-r),Math.min(width,x+r),Math.min(height,y+r));
        deadline=SystemClock.elapsedRealtime()+SESSION_MAX;
        try{
            add(0,0,width,hole.top);
            add(0,hole.bottom,width,height-hole.bottom);
            add(0,hole.top,hole.left,hole.height());
            add(hole.right,hole.top,width-hole.right,hole.height());
            active=true;
            keepLock=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK,"MotoAoD:Keep");
            keepLock.setReferenceCounted(false);keepLock.acquire(SESSION_MAX);
            releaseWake();lastSample=0;lastMinute=-1;
            record("native sleep display session: mode=B hole="+hole+" "+state());
        }catch(RuntimeException e){record("session failed "+e);blockedUntilUnlock=true;endSession("session error");}
    }
    private void add(int x,int y,int w,int ht){
        if(w<=0||ht<=0)return;
        ClockView v=new ClockView(x,y);
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(w,ht,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.LEFT;lp.x=x;lp.y=y;lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        float max=0.8f;if(Build.VERSION.SDK_INT>=31)max=getSystemService(InputManager.class).getMaximumObscuringOpacityForTouch();
        lp.alpha=Math.min(0.75f,max);lp.screenBrightness=.03f;lp.setTitle("MotoAoD");
        wm.addView(v,lp);windows.add(v);
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!running)return;
            long now=SystemClock.elapsedRealtime();
            if(pending){
                if(now>=deadline){blockedUntilUnlock=true;endSession("wake timeout");return;}
                if(pm.isInteractive()&&km.isKeyguardLocked())show();
            }
            if(active){
                if(!km.isKeyguardLocked()){blockedUntilUnlock=false;endSession("unlocked");return;}
                if(!pm.isInteractive()||now>=deadline||lowBattery()||!Settings.canDrawOverlays(AodService.this)){
                    blockedUntilUnlock=true;endSession("display off / safety timeout / low battery / permission");return;
                }
                long minute=System.currentTimeMillis()/60000L;
                if(minute!=lastMinute){lastMinute=minute;for(View v:windows)v.invalidate();}
                if(now-lastSample>=30000){lastSample=now;record("sample "+state());}
            }
            if(active||pending)h.postDelayed(this,pending?250:1000);
        }
    };
    private void releaseWake(){
        if(pendingCpu!=null){if(pendingCpu.isHeld())pendingCpu.release();pendingCpu=null;}
        if(wakeLock!=null){if(wakeLock.isHeld())wakeLock.release();wakeLock=null;}
    }
    private void endSession(String reason){
        boolean was=active||pending||!windows.isEmpty();active=false;pending=false;
        h.removeCallbacks(wakeAttempt);h.removeCallbacks(showAttempt);h.removeCallbacks(tick);
        for(View v:windows){try{wm.removeViewImmediate(v);}catch(RuntimeException ignored){}}windows.clear();
        releaseWake();if(keepLock!=null){if(keepLock.isHeld())keepLock.release();keepLock=null;}
        if(was)record("session end: "+reason+" "+state());
    }
    public void stopTest(String reason){running=false;endSession(reason);stopSelf();}
    @Override public void onDestroy(){
        running=false;endSession("destroy");h.removeCallbacksAndMessages(null);stopForeground(STOP_FOREGROUND_REMOVE);
        if(registered){unregisterReceiver(events);registered=false;}if(instance==this)instance=null;super.onDestroy();
    }
    private final class ClockView extends View {
        final int ox,oy;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        ClockView(int x,int y){super(AodService.this);ox=x;oy=y;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            c.save();c.drawColor(Color.BLACK);c.translate(-ox,-oy);
            int shift=(int)((System.currentTimeMillis()/60000)%7)-3;
            paint.setTextAlign(Paint.Align.CENTER);paint.setColor(0xffb0b0b0);paint.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));paint.setTextSize(width*.16f);
            c.drawText(new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date()),width/2f+shift,height*.24f+shift,paint);
            paint.setTextSize(width*.038f);
            c.drawText(new SimpleDateFormat("EEE, d MMM",Locale.getDefault()).format(new Date())+"  ·  "+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+"%",width/2f+shift,height*.29f+shift,paint);c.restore();
        }
    }
}
