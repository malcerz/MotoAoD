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
        label(restoreOnly?"Przywrócenie ustawień z poprzednich wersji":"TEST 1: natywne AoD / Shizuku");
        status=label("Shizuku: sprawdzanie");output=label("");
        button("Połącz z Shizuku / zezwól",this::connect);
        if(!restoreOnly){button("Odczytaj rozszerzoną diagnostykę",()->run("read"));
        button("Diagnostyka za 8 s – zablokuj ekran",()->run("delayed"));
        button("Włącz eksperymentalnie natywne AoD",()->confirm(true));}
        button("Przywróć ustawienia sprzed testu",()->confirm(false));
        button("Kopiuj wynik Shizuku",()->((android.content.ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("MotoAoD native",output.getText())));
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
            String s=!Shizuku.pingBinder()?"nieaktywny":Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED?"brak zgody":remote==null?"zgoda, połącz usługę":"połączony, UID "+Shizuku.getUid();
            status.setText("Shizuku: "+s+(p.contains("backup")?" · zapisano kopię ustawień":""));
        }catch(Exception e){status.setText("Shizuku: "+e.getMessage());}
    });}
    private void connect(){
        try{
            if(!Shizuku.pingBinder()){output.setText("Uruchom Shizuku (ADB / debugowanie bezprzewodowe).");return;}
            if(Shizuku.isPreV11()){output.setText("Potrzebny Shizuku 11 lub nowszy.");return;}
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){Shizuku.requestPermission(51);return;}
            if(Shizuku.getUid()!=2000){output.setText("Ten test jest przeznaczony dla Shizuku w trybie ADB (UID 2000).");return;}
            if(!bound){Shizuku.bindUserService(args,connection);bound=true;}refresh();
        }catch(Exception e){output.setText(e.toString());}
    }
    private void confirm(boolean enable){
        new AlertDialog.Builder(a).setTitle(enable?"Eksperyment z natywnym AoD":"Przywrócenie ustawień")
            .setMessage(enable?"Zapiszemy oryginalne wartości doze_enabled i doze_always_on oraz ustawimy je na 1. Motorola może je ignorować. Po teście użyj Przywróć. Nie zmieniamy blokady ani zabezpieczeń.":"Przywrócić dokładne wartości zapisane przed testem?")
            .setNegativeButton("Anuluj",null).setPositiveButton("Potwierdź",(d,w)->run(enable?"enable":"restore")).show();
    }
    private void run(String op){
        final INativeAod r=remote;
        if(r==null){output.setText("Najpierw połącz Shizuku.");return;}
        if(busy)return;busy=true;output.setText("delayed".equals(op)?"Zablokuj ekran teraz. Po odczekaniu co najmniej 30 s odblokuj i skopiuj wynik.":"Wykonywanie testu…");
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
                    if(!x.matches("0|1|null")||!y.matches("0|1|null"))throw new IllegalStateException("Unsupported initial settings");
                    if(!p.contains("backup")&&!p.edit().putString("backup",before).commit())throw new IllegalStateException("Nie zapisano kopii");
                    s=r.writeSettings("1","1")+"\nZablokuj ekran i sprawdź zachowanie. Po teście przywróć ustawienia.";
                }else{
                    if(!p.contains("backup"))throw new IllegalStateException("Brak zapisanej kopii");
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
