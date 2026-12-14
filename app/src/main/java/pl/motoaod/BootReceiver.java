package pl.motoaod;
import android.content.*;
import android.provider.Settings;
import android.os.Build;
import android.content.pm.PackageManager;
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        if(!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())||!c.getSharedPreferences("aod",0).getBoolean("enabled",false)||!Settings.canDrawOverlays(c))return;
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return;
        try{c.startForegroundService(new Intent(c,AodService.class).setAction("start"));}catch(RuntimeException e){android.util.Log.w("MotoAoD","Boot start unavailable; open app",e);}
    }
}
