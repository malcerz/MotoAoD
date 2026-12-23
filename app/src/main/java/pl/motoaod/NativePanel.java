package pl.motoaod;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.*;
import org.json.JSONObject;
import rikka.shizuku.Shizuku;
import java.util.concurrent.*;

final class NativePanel {
    private final Activity a;
    private final LinearLayout root;
    private final SharedPreferences p;
    private final TextView status, output;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile INativeAod remote;
    private boolean bound,closed,busy;
    private final Shizuku.UserServiceArgs args=new Shizuku.UserServiceArgs(new ComponentName("pl.motoaod","pl.motoaod.NativeAodService")).daemon(false).processNameSuffix("native_aod").version(BuildConfig.VERSION_CODE);
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName n,IBinder b){remote=INativeAod.Stub.asInterface(b);refresh();}
        public void onServiceDisconnected(ComponentName n){remote=null;bound=false;refresh();}
    };
    private final Shizuku.OnBinderReceivedListener received=()->refresh();
    private final Shizuku.OnBinderDeadListener dead=()->{remote=null;bound=false;refresh();};
    private final Shizuku.OnRequestPermissionResultListener perm=(code,result)->{if(code==51){refresh();if(result==PackageManager.PERMISSION_GRANTED)connect();}};
    NativePanel(Activity a,LinearLayout root,boolean restoreOnly){
        this.a=a;this.root=root;p=a.getSharedPreferences("native_aod",0);
        label(restoreOnly?a.getString(R.string.restore_previous):a.getString(R.string.native_test));
        status=label(a.getString(R.string.shizuku_checking));output=label("");
        button(a.getString(R.string.connect_shizuku),this::connect);
        if(!restoreOnly){button(a.getString(R.string.read_diag),()->run("read"));
        button(a.getString(R.string.delayed_diag),()->run("delayed"));
        button(a.getString(R.string.enable_native),()->confirm(true));}
        button(a.getString(R.string.restore_test),()->confirm(false));
        button(a.getString(R.string.copy_shizuku),()->((android.content.ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("MotoAoD native",output.getText())));
        Shizuku.addBinderReceivedListenerSticky(received);
        Shizuku.addBinderDeadListener(dead);
        Shizuku.addRequestPermissionResultListener(perm);
        refresh();
    }
    private TextView label(String t){TextView v=new TextView(a);v.setText(t);v.setPadding(0,8,0,8);root.addView(v);return v;}
    private void button(String t,Runnable r){Button b=new Button(a);b.setText(t);b.setAllCaps(false);b.setOnClickListener(v->r.run());root.addView(b);}
    private void refresh(){a.runOnUiThread(()->{
        if(closed)return;
        try{
            String s=!Shizuku.pingBinder()?a.getString(R.string.inactive):Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED?a.getString(R.string.no_permission):remote==null?a.getString(R.string.connect_service):a.getString(R.string.connected_uid)+Shizuku.getUid();
            status.setText("Shizuku: "+s+(p.contains("backup")?a.getString(R.string.backup_saved):""));
        }catch(Exception e){status.setText("Shizuku: "+e.getMessage());}
    });}
    private void connect(){
        try{
            if(!Shizuku.pingBinder()){output.setText(a.getString(R.string.start_shizuku_adb));return;}
            if(Shizuku.isPreV11()){output.setText(a.getString(R.string.shizuku_version));return;}
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){Shizuku.requestPermission(51);return;}
            if(Shizuku.getUid()!=2000){output.setText(a.getString(R.string.shizuku_adb_only));return;}
            if(!bound){Shizuku.bindUserService(args,connection);bound=true;}refresh();
        }catch(Exception e){output.setText(e.toString());}
    }
    private void confirm(boolean enable){
        new AlertDialog.Builder(a).setTitle(enable?a.getString(R.string.native_experiment):a.getString(R.string.restore_settings))
            .setMessage(enable?a.getString(R.string.experiment_message):a.getString(R.string.restore_question))
            .setNegativeButton(a.getString(R.string.cancel),null).setPositiveButton(a.getString(R.string.confirm),(d,w)->run(enable?"enable":"restore")).show();
    }
    private void run(String op){
        final INativeAod r=remote;
        if(r==null){output.setText(a.getString(R.string.connect_first));return;}
        if(busy)return;busy=true;output.setText("delayed".equals(op)?a.getString(R.string.delayed_message):a.getString(R.string.testing));
        worker.execute(()->{
            String s;
            try{
                if("read".equals(op))s=r.displayDiagnostics();
                else if("delayed".equals(op)){
                    PowerManager.WakeLock lock=a.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoAoD:Diagnostics");
                    lock.acquire(90000);
                    try{Thread.sleep(8000);s=r.displayDiagnostics();}finally{if(lock.isHeld())lock.release();}
                }
                else if("enable".equals(op)){
                    String before=r.readSettings();
                    JSONObject j=new JSONObject(before);
                    String x=j.getString("doze_enabled"),y=j.getString("doze_always_on");
                    if(!x.matches("0|1|null")||!y.matches("0|1|null"))throw new IllegalStateException(a.getString(R.string.unsupported_initial));
                    if(!p.contains("backup")&&!p.edit().putString("backup",before).commit())throw new IllegalStateException(a.getString(R.string.backup_failed));
                    s=r.writeSettings("1","1")+"\n"+a.getString(R.string.after_test);
                }else{
                    if(!p.contains("backup"))throw new IllegalStateException(a.getString(R.string.no_backup));
                    JSONObject j=new JSONObject(p.getString("backup",""));
                    String result=r.writeSettings(j.getString("doze_enabled"),j.getString("doze_always_on"));
                    if(!result.startsWith("ERROR"))p.edit().remove("backup").commit();
                    s=result;
                }
            }catch(Exception e){s="ERROR: "+e;}
            final String result=s;a.runOnUiThread(()->{if(!closed){busy=false;output.setText(result);refresh();}});
        });
    }
    void close(){closed=true;Shizuku.removeBinderReceivedListener(received);Shizuku.removeBinderDeadListener(dead);Shizuku.removeRequestPermissionResultListener(perm);
        worker.shutdown();if(bound&&!busy)try{Shizuku.unbindUserService(args,connection,true);}catch(Exception ignored){}
    }
}
