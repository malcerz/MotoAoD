package pl.motoaod;
import android.os.Binder;
import java.lang.reflect.Method;
import java.util.concurrent.*;

/** Fixed-purpose shell service. Only temporary default-display brightness, never persistent settings. */
public final class BrightnessUserService extends IBrightnessControl.Stub {
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> lease;
    private Object dm;
    private Method set;
    private boolean applied;
    private float last=Float.NaN;
    public BrightnessUserService(){}
    private void setTemporary(float value)throws Exception{
        long identity=Binder.clearCallingIdentity();
        try{
            if(dm==null||set==null){
                Class<?> c=Class.forName("android.hardware.display.DisplayManagerGlobal");
                Object instance=c.getMethod("getInstance").invoke(null);
                Method m=c.getMethod("setTemporaryBrightness",int.class,float.class);
                dm=instance;set=m;
            }
            set.invoke(dm,0,value);
        }finally{Binder.restoreCallingIdentity(identity);}
    }
    public synchronized String renew(float value){
        if(!Float.isFinite(value)||value<.005f||value>1f)return "ERROR: invalid brightness";
        try{
            if(!applied||Math.abs(last-value)>=.005f){setTemporary(value);applied=true;last=value;}
            if(lease!=null)lease.cancel(false);
            lease=timer.schedule(()->clear(),5,TimeUnit.SECONDS);
            return "OK";
        }catch(Exception e){return "ERROR: "+e+" "+e.getCause();}
    }
    public synchronized String clear(){
        if(lease!=null){lease.cancel(false);lease=null;}
        if(!applied)return "OK";
        try{setTemporary(Float.NaN);applied=false;last=Float.NaN;return "OK";}
        catch(Exception e){lease=timer.schedule(()->clear(),2,TimeUnit.SECONDS);return "ERROR: reset "+e+" "+e.getCause();}
    }
    public void destroy(){clear();timer.shutdownNow();System.exit(0);}
}
