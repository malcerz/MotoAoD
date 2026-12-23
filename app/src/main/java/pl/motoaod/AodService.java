package pl.motoaod;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.TriggerEvent;
import android.hardware.TriggerEventListener;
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
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayList<ClockView> windows=new ArrayList<>();
    private WindowManager wm;
    private PowerManager pm;
    private KeyguardManager km;
    private BatteryManager bm;
    private EnergyStats energy;
    private SharedPreferences prefs;
    private PowerManager.WakeLock wakeLock,keepLock,pendingCpu;
    private boolean registered,running,pending,active,blockedUntilUnlock;
    private long deadline,lastSample,lastMinute;
    private long pausedAt,lastSensorCheck;
    private SmartSleep smart;
    private SensorManager sensors;
    private Sensor proximity,accel,accelWake,significant,light;
    private BrightnessBridge brightnessBridge;
    private float filteredLux=Float.NaN, appliedBrightness=Float.NaN;
    private long lastLightMs,lastBrightnessUpdate;
    private final Runnable brightnessCheck=()->applyBrightness();
    private boolean sensing,sensorPausedMode,triggerArmed,pausedScreenOff,resumeRequested;
    private String pausedReason;
    private final Runnable sensorCheck=()->evaluateSensors();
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
        return level>=0&&level<=prefs.getInt("batteryLimit",15)&&!bm.isCharging();
    }
    @Override public void onCreate(){
        super.onCreate();instance=this;
        wm=getSystemService(WindowManager.class);pm=getSystemService(PowerManager.class);km=getSystemService(KeyguardManager.class);bm=getSystemService(BatteryManager.class);prefs=getSharedPreferences("aod",0);
        energy=new EnergyStats(this);
        smart=new SmartSleep(prefs);sensors=getSystemService(SensorManager.class);
        if(sensors!=null){proximity=sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY,true);if(proximity==null)proximity=sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);accel=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);accelWake=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER,true);significant=sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION);light=sensors.getDefaultSensor(Sensor.TYPE_LIGHT);}
        IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_SCREEN_OFF);f.addAction(Intent.ACTION_SCREEN_ON);f.addAction(Intent.ACTION_USER_PRESENT);f.addAction(Intent.ACTION_POWER_CONNECTED);f.addAction(Intent.ACTION_POWER_DISCONNECTED);f.addAction(Intent.ACTION_TIME_TICK);f.addAction(Intent.ACTION_TIME_CHANGED);f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(events,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(events,f);
        registered=true;
        brightnessBridge=new BrightnessBridge(this);
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&"stop".equals(intent.getAction())){prefs.edit().putBoolean("enabled",false).apply();stopTest("notification stop");return START_NOT_STICKY;}
        if(!prefs.getBoolean("enabled",false)||!Settings.canDrawOverlays(this)||!km.isDeviceSecure()){stopSelf();return START_NOT_STICKY;}
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("aod_active","MotoAoD",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,AodService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open=PendingIntent.getActivity(this,2,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n=new Notification.Builder(this,"aod_active").setSmallIcon(R.drawable.ic_aod).setContentTitle(getString(R.string.notification_title)).setContentText(getString(R.string.notification_text)).setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_SECRET).addAction(new Notification.Action.Builder(null,getString(R.string.turn_off),stop).build()).build();
        startForeground(1,n);
        if(!running){
            running=true;
            brightnessBridge.connect();
            blockedUntilUnlock=km.isKeyguardLocked();
            record("service enabled; mode=B wake=true keep=true brightness=auto x"+prefs.getInt("brightnessScale",100)+"% "+state()+" sensors: proximity="+sensorInfo(proximity)+" accel="+sensorInfo(accel)+" wakeAccel="+sensorInfo(accelWake)+" significant="+sensorInfo(significant)+" light="+sensorInfo(light));
        }
        return START_STICKY;
    }
    private static String sensorInfo(Sensor s){return s==null?"none":s.getName()+"/wake="+s.isWakeUpSensor();}
    private final SensorEventListener listener=new SensorEventListener(){
        public void onAccuracyChanged(Sensor s,int accuracy){}
        public void onSensorChanged(SensorEvent event){
            if(!running||!sensing||blockedUntilUnlock)return;
            long now=SystemClock.elapsedRealtime();
            if(event.sensor.getType()==Sensor.TYPE_PROXIMITY){
                boolean known=smart.nearKnown,was=known&&smart.near;
                // A NEAR event alone is sufficient. No motion/light condition or debounce.
                boolean near=event.values[0]<Math.min(5f,event.sensor.getMaximumRange());
                smart.proximity(near,now);
                if(was&&!near)resumeRequested=true;
                if(!known||was!=near)record("proximity "+(near?"NEAR":"FAR")+" distance="+event.values[0]);
                evaluateSensors();
                return;
            }else if(event.sensor.getType()==Sensor.TYPE_LIGHT){
                if(sensorPausedMode||(!active&&!pending))return;
                float lux=event.values[0];
                if(!Float.isFinite(lux)||lux<0)return;
                long dt=lastLightMs==0?0:now-lastLightMs;
                float weight=(float)(1-Math.exp(-Math.max(100,dt)/700.0));
                filteredLux=Float.isNaN(filteredLux)?lux:filteredLux+weight*(lux-filteredLux);
                lastLightMs=now;
                if(active)applyBrightness();
                return;
            }else if(event.sensor.getType()==Sensor.TYPE_ACCELEROMETER){
                boolean wasDown=smart.faceDown;
                boolean moved=smart.acceleration(event.values[0],event.values[1],event.values[2],now);
                if(moved||wasDown&&!smart.faceDown)resumeRequested=true;
            }
            if(now-lastSensorCheck>=250){lastSensorCheck=now;evaluateSensors();}
        }
    };
    private final TriggerEventListener motionTrigger=new TriggerEventListener(){
        @Override public void onTrigger(TriggerEvent e){
            h.post(()->{
                triggerArmed=false;
                if(!running||pausedReason==null||blockedUntilUnlock)return;
                smart.motion(SystemClock.elapsedRealtime());resumeRequested=true;
                record("significant motion trigger");evaluateSensors();
                if(pausedReason!=null)armMotionTrigger();
            });
        }
    };
    private void armMotionTrigger(){
        if(sensors==null||significant==null||triggerArmed||!smart.motionWake()||pausedReason==null)return;
        try{triggerArmed=sensors.requestTriggerSensor(motionTrigger,significant);}catch(RuntimeException e){record("motion trigger unavailable "+e);}
    }
    private void startSensors(boolean paused){
        if(sensors==null)return;
        if(sensing&&sensorPausedMode==paused)return;
        if(sensing)sensors.unregisterListener(listener);
        if(triggerArmed){sensors.cancelTriggerSensor(motionTrigger,significant);triggerArmed=false;}
        sensing=true;sensorPausedMode=paused;
        if(paused){filteredLux=Float.NaN;lastLightMs=0;}
        if(smart.needsProximity()&&proximity!=null)sensors.registerListener(listener,proximity,SensorManager.SENSOR_DELAY_NORMAL,h);
        if(smart.needsAccel()){
            Sensor chosen=paused&&accelWake!=null?accelWake:accel;
            if(chosen==null)chosen=accelWake;
            if(chosen!=null)sensors.registerListener(listener,chosen,paused?500000:200000,paused?2000000:0,h);
        }
        if(!paused&&light!=null)sensors.registerListener(listener,light,SensorManager.SENSOR_DELAY_NORMAL,h);
        if(paused)armMotionTrigger();
    }
    private void stopSensors(){
        if(sensors!=null){sensors.unregisterListener(listener);if(triggerArmed)sensors.cancelTriggerSensor(motionTrigger,significant);}
        triggerArmed=false;sensing=false;h.removeCallbacks(sensorCheck);h.removeCallbacks(brightnessCheck);smart.reset();resumeRequested=false;filteredLux=Float.NaN;lastLightMs=0;
    }
    private String policy(boolean immediate){
        if(smart.needsProximity()&&smart.nearKnown&&smart.near)return "pocket";
        if(lowBattery())return "battery";
        return smart.reason(SystemClock.elapsedRealtime(),bm.isCharging(),immediate);
    }
    private void pauseSmart(String reason){
        if(pausedReason!=null){if(!pausedReason.equals(reason)){pausedReason=reason;syncEnergy(false);}return;}
        pausedReason=reason;pausedAt=SystemClock.elapsedRealtime();pausedScreenOff=!pm.isInteractive();resumeRequested=false;
        endSession("smart sleep: "+reason);startSensors(true);syncEnergy(false);
        record("smart pause "+reason+"; released display locks "+state());
    }
    private void evaluateSensors(){
        if(!running||blockedUntilUnlock||!km.isKeyguardLocked())return;
        if(!active&&!pending&&pausedReason==null)return;
        String reason=policy(pending);
        if(reason!=null){pauseSmart(reason);return;}
        if(pausedReason==null)return;
        if(!resumeRequested||!smart.motionWake())return;
        long remaining=2500-(SystemClock.elapsedRealtime()-pausedAt);
        if(remaining>0){h.removeCallbacks(sensorCheck);h.postDelayed(sensorCheck,remaining);return;}
        if(smart.needsProximity()&&smart.nearKnown&&smart.near)return;
        if(prefs.getBoolean("faceDown",true)&&smart.accKnown&&smart.faceDown)return;
        String old=pausedReason;pausedReason=null;resumeRequested=false;pausedScreenOff=false;
        syncEnergy(false);startSensors(false);record("smart resume from "+old);begin();
    }
    private void clearCycle(String reason,boolean block){
        pausedReason=null;pausedScreenOff=false;blockedUntilUnlock=block;endSession(reason);stopSensors();
    }
    private final BroadcastReceiver events=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(!running)return;
            String a=i.getAction();
            if(Intent.ACTION_USER_PRESENT.equals(a)){clearCycle("unlocked",false);return;}
            if(Intent.ACTION_SCREEN_OFF.equals(a)){
                record("SCREEN_OFF "+state());
                if(pausedReason!=null){
                    if(pausedScreenOff)clearCycle("screen off after manual/system wake while paused",true);
                    else pausedScreenOff=true;
                    syncEnergy(false);return;
                }
                if(active||pending){clearCycle("second Power / screen off",true);return;}
                if(blockedUntilUnlock)return;
                if(!Settings.canDrawOverlays(AodService.this)||!km.isDeviceSecure()){stopTest("permission or secure lock lost");return;}
                smart.reset();resumeRequested=false;startSensors(false);
                String reason=policy(true);
                if(reason!=null){pauseSmart(reason);return;}
                begin();
            }else if(Intent.ACTION_SCREEN_ON.equals(a)){
                if(pausedReason!=null)syncEnergy(false);
                if(!km.isKeyguardLocked()){clearCycle("screen on, unlocked",false);return;}
                if(pending)h.postDelayed(showAttempt,150);
                if(pausedReason!=null){record("native screen on while paused; waiting for motion/near-far");evaluateSensors();}
            }else if(Intent.ACTION_POWER_CONNECTED.equals(a)||Intent.ACTION_POWER_DISCONNECTED.equals(a)||Intent.ACTION_TIME_TICK.equals(a)||Intent.ACTION_TIME_CHANGED.equals(a)||Intent.ACTION_TIMEZONE_CHANGED.equals(a)){
                if(pausedReason!=null&&Intent.ACTION_POWER_CONNECTED.equals(a)&&("desk".equals(pausedReason)||"battery".equals(pausedReason)))resumeRequested=true;
                if(Intent.ACTION_POWER_CONNECTED.equals(a)||Intent.ACTION_POWER_DISCONNECTED.equals(a)||Intent.ACTION_TIME_CHANGED.equals(a))syncEnergy(true);
                else if(pausedReason!=null)syncEnergy(false);
                evaluateSensors();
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
        String reason=policy(true);if(reason!=null){pauseSmart(reason);return;}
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
        String reason=policy(true);if(reason!=null){pauseSmart(reason);return;}
        pending=false;h.removeCallbacks(wakeAttempt);h.removeCallbacks(showAttempt);
        Rect b=wm.getMaximumWindowMetrics().getBounds();width=b.width();height=b.height();
        if(width>=height){clearCycle("portrait required",true);return;}
        int x=Math.round(width*.51f),y=Math.round(height*.7725f),r=Math.round(width*.08f);
        hole=new Rect(Math.max(0,x-r),Math.max(0,y-r),Math.min(width,x+r),Math.min(height,y+r));
        deadline=SystemClock.elapsedRealtime()+SESSION_MAX;
        appliedBrightness=requestedBrightness();lastBrightnessUpdate=SystemClock.elapsedRealtime();
        try{
            add(0,0,width,hole.top);
            add(0,hole.bottom,width,height-hole.bottom);
            add(0,hole.top,hole.left,hole.height());
            add(hole.right,hole.top,width-hole.right,hole.height());
            active=true;
            int keepLevel=prefs.getBoolean("brightWakeLock",true)?PowerManager.SCREEN_BRIGHT_WAKE_LOCK:PowerManager.SCREEN_DIM_WAKE_LOCK;
            keepLock=pm.newWakeLock(keepLevel,"MotoAoD:Keep");
            keepLock.setReferenceCounted(false);keepLock.acquire(SESSION_MAX);
            releaseWake();lastSample=0;lastMinute=-1;
            brightnessBridge.renew(appliedBrightness,true);
            record("keep policy="+(prefs.getBoolean("brightWakeLock",true)?"BRIGHT":"DIM"));
            record("native sleep display session: mode=B hole="+hole+" "+brightnessState()+" "+state());
            syncEnergy(false);
        }catch(RuntimeException e){record("session failed "+e);clearCycle("session error",true);}
    }
    private void add(int x,int y,int w,int ht){
        if(w<=0||ht<=0)return;
        ClockView v=new ClockView(x,y);
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(w,ht,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.LEFT;lp.x=x;lp.y=y;lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        float max=0.8f;if(Build.VERSION.SDK_INT>=31)max=getSystemService(InputManager.class).getMaximumObscuringOpacityForTouch();
        lp.alpha=Math.min(0.75f,max);lp.screenBrightness=appliedBrightness;lp.setTitle("MotoAoD");
        wm.addView(v,lp);windows.add(v);
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!running)return;
            long now=SystemClock.elapsedRealtime();
            if(pending){
                if(now>=deadline){clearCycle("wake timeout",true);return;}
                if(pm.isInteractive()&&km.isKeyguardLocked())show();
            }
            if(active){
                if(!km.isKeyguardLocked()){clearCycle("unlocked",false);return;}
                if(!pm.isInteractive()||now>=deadline||!Settings.canDrawOverlays(AodService.this)){
                    clearCycle("display off / safety timeout / permission",true);return;
                }
                evaluateSensors();if(!active)return;
                applyBrightness();if(active)brightnessBridge.renew(appliedBrightness,false);
                long minute=System.currentTimeMillis()/60000L;
                if(minute!=lastMinute){lastMinute=minute;for(View v:windows)v.invalidate();}
                if(now-lastSample>=30000){lastSample=now;syncEnergy(false);record("sample "+brightnessState()+" "+state());}
            }
            if(active||pending)h.postDelayed(this,pending?250:1000);
        }
    };
    private float requestedBrightness(){return AodBrightness.scaled(filteredLux,prefs.getInt("brightnessScale",100));}
    private String brightnessState(){
        return String.format(Locale.US,"lux=%.1f auto=%.1f%% factor=%d%% requested=%.1f%%",filteredLux,AodBrightness.automatic(filteredLux)*100,prefs.getInt("brightnessScale",100),requestedBrightness()*100);
    }
    private void applyBrightness(){
        if(!active)return;
        long now=SystemClock.elapsedRealtime();float next=requestedBrightness();
        if(Math.abs(next-appliedBrightness)<.005f)return;
        long delay=500-(now-lastBrightnessUpdate);
        if(delay>0){h.removeCallbacks(brightnessCheck);h.postDelayed(brightnessCheck,delay);return;}
        try{
            for(View v:windows){
                WindowManager.LayoutParams lp=(WindowManager.LayoutParams)v.getLayoutParams();
                lp.screenBrightness=next;wm.updateViewLayout(v,lp);
            }
            appliedBrightness=next;lastBrightnessUpdate=now;
            brightnessBridge.renew(next,true);
            record("brightness "+brightnessState());
        }catch(RuntimeException e){record("brightness update failed "+e);clearCycle("brightness error",true);}
    }
    void brightnessLog(String message){record(message);}
    void refreshBrightnessControl(){if(active&&brightnessBridge!=null)brightnessBridge.renew(requestedBrightness(),true);}
    private void releaseWake(){
        if(pendingCpu!=null){if(pendingCpu.isHeld())pendingCpu.release();pendingCpu=null;}
        if(wakeLock!=null){if(wakeLock.isHeld())wakeLock.release();wakeLock=null;}
    }
    private void syncEnergy(boolean discard){
        if(energy==null)return;
        String mode=active?"active":pausedReason!=null&&!pm.isInteractive()?pausedReason:null;
        energy.observe(mode,active?prefs.getInt("brightnessScale",100):0,discard);
    }
    void resetEnergy(){syncEnergy(true);}
    private void endSession(String reason){
        if(energy!=null)energy.finish();
        boolean was=active||pending||!windows.isEmpty();active=false;pending=false;
        if(brightnessBridge!=null)brightnessBridge.clear();
        h.removeCallbacks(wakeAttempt);h.removeCallbacks(showAttempt);h.removeCallbacks(tick);h.removeCallbacks(brightnessCheck);appliedBrightness=Float.NaN;
        for(View v:windows){try{wm.removeViewImmediate(v);}catch(RuntimeException ignored){}}windows.clear();
        releaseWake();if(keepLock!=null){if(keepLock.isHeld())keepLock.release();keepLock=null;}
        if(was)record("session end: "+reason+" "+state());
    }
    public void stopTest(String reason){running=false;clearCycle(reason,true);stopSelf();}
    @Override public void onDestroy(){
        running=false;clearCycle("destroy",true);if(brightnessBridge!=null)brightnessBridge.close();h.removeCallbacksAndMessages(null);stopForeground(STOP_FOREGROUND_REMOVE);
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
            c.drawText(new SimpleDateFormat("EEE, d MMM",getResources().getConfiguration().getLocales().get(0)).format(new Date())+"  ·  "+bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+"%",width/2f+shift,height*.29f+shift,paint);c.restore();
        }
    }
}
