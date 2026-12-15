package pl.motoaod;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import rikka.shizuku.Shizuku;

final class BrightnessBridge {
    private final AodService service;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final Shizuku.UserServiceArgs args=new Shizuku.UserServiceArgs(new ComponentName("pl.motoaod","pl.motoaod.BrightnessUserService")).daemon(true).processNameSuffix("brightness").version(BuildConfig.VERSION_CODE);
    private IBrightnessControl remote;
    private boolean bound,closed,failed;
    private long renewed;
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName n,IBinder b){if(closed)return;remote=IBrightnessControl.Stub.asInterface(b);failed=false;renewed=0;service.refreshBrightnessControl();}
        public void onServiceDisconnected(ComponentName n){remote=null;bound=false;renewed=0;}
    };
    private final Shizuku.OnBinderReceivedListener received=()->h.post(()->{if(!closed)connect();});
    private final Shizuku.OnBinderDeadListener dead=()->h.post(()->{remote=null;bound=false;renewed=0;});
    BrightnessBridge(AodService service){this.service=service;Shizuku.addBinderReceivedListenerSticky(received);Shizuku.addBinderDeadListener(dead);}
    void connect(){
        if(closed||bound||!service.getSharedPreferences("aod",0).getBoolean("directBrightness",false))return;
        try{
            if(!Shizuku.pingBinder()||Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED||Shizuku.getUid()!=2000)return;
            Shizuku.bindUserService(args,connection);bound=true;
        }catch(RuntimeException e){service.brightnessLog("Shizuku connect: "+e);}
    }
    void renew(float value,boolean force){
        if(!service.getSharedPreferences("aod",0).getBoolean("directBrightness",false)){clear();return;}
        connect();
        if(remote==null||failed)return;
        long now=SystemClock.elapsedRealtime();
        if(!force&&now-renewed<2000)return;
        try{
            String result=remote.renew(value);
            if(!"OK".equals(result)){failed=true;service.brightnessLog(result);clear();}
            else{if(renewed==0)service.brightnessLog("Shizuku temporary brightness active");renewed=now;}
        }catch(Exception e){failed=true;service.brightnessLog("Shizuku brightness: "+e);clear();}
    }
    void clear(){
        if(remote!=null&&renewed!=0){
            try{String r=remote.clear();if(!"OK".equals(r))service.brightnessLog(r);}catch(Exception e){service.brightnessLog("Shizuku reset: "+e);}
        }
        renewed=0;
    }
    void close(){
        clear();closed=true;
        Shizuku.removeBinderReceivedListener(received);Shizuku.removeBinderDeadListener(dead);
        if(bound)try{Shizuku.unbindUserService(args,connection,false);}catch(Exception ignored){}
        remote=null;bound=false;h.removeCallbacksAndMessages(null);
    }
}
