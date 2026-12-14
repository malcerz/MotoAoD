package pl.motoaod;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public final class MainActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private TextView status, description;
    private Switch enable;
    private AppUpdater updater;
    private boolean syncing;
    private final Runnable refresh=new Runnable(){public void run(){render();h.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        int p=dp(24);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setGravity(Gravity.CENTER_HORIZONTAL);l.setPadding(p,p,p,p);
        TextView title=new TextView(this);title.setText("MotoAoD");title.setTextSize(34);title.setTextColor(Color.WHITE);title.setGravity(Gravity.CENTER);
        l.addView(title,new LinearLayout.LayoutParams(-1,-2));
        TextView sub=new TextView(this);sub.setText("Natywny ekran uśpienia Motoroli");sub.setGravity(Gravity.CENTER);sub.setTextSize(15);l.addView(sub,new LinearLayout.LayoutParams(-1,-2));
        View gap=new View(this);l.addView(gap,new LinearLayout.LayoutParams(1,dp(28)));
        enable=new Switch(this);enable.setText("Always On Display");enable.setTextSize(21);l.addView(enable,new LinearLayout.LayoutParams(-1,-2));
        status=new TextView(this);status.setTextSize(18);status.setPadding(0,dp(18),0,dp(8));l.addView(status,new LinearLayout.LayoutParams(-1,-2));
        description=new TextView(this);description.setTextSize(15);l.addView(description,new LinearLayout.LayoutParams(-1,-2));
        View space=new View(this);l.addView(space,new LinearLayout.LayoutParams(1,0,1));
        TextView version=new TextView(this);version.setText("MotoAoD "+BuildConfig.VERSION_NAME+"   ·   ⋮");version.setTextSize(13);version.setGravity(Gravity.CENTER);version.setPadding(0,dp(16),0,dp(16));l.addView(version,new LinearLayout.LayoutParams(-1,-2));
        version.setOnClickListener(v->maintenanceMenu(v));
        setContentView(l);
        updater=new AppUpdater(this);
        enable.setOnCheckedChangeListener((v,on)->{if(syncing)return;if(on)enableRequested();else disableRequested();});
        if(getSharedPreferences("aod",0).getBoolean("enabled",false)&&AodService.instance==null&&prerequisites())startEnabled();
        render();updater.check(false);
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private boolean prerequisites(){return Settings.canDrawOverlays(this)&&(Build.VERSION.SDK_INT<33||checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&getSystemService(KeyguardManager.class).isDeviceSecure();}
    private void enableRequested(){
        if(!getSystemService(KeyguardManager.class).isDeviceSecure()){
            new AlertDialog.Builder(this).setTitle("Wymagana blokada ekranu").setMessage("Ustaw bezpieczną blokadę telefonu, aby korzystać z MotoAoD.").setPositiveButton("OK",null).show();render();return;
        }
        if(!Settings.canDrawOverlays(this)){
            new AlertDialog.Builder(this).setTitle("Zezwól na wyświetlanie nad aplikacjami").setMessage("MotoAoD korzysta z mechanizmu nakładki przetestowanego na Motoroli. Po udzieleniu zgody wróć i włącz AoD.").setNegativeButton("Anuluj",null).setPositiveButton("Ustawienia",(d,w)->startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())))).show();render();return;
        }
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},91);render();return;
        }
        startEnabled();
    }
    private void startEnabled(){
        getSharedPreferences("aod",0).edit().putBoolean("enabled",true).apply();
        try{startForegroundService(new Intent(this,AodService.class).setAction("start"));}
        catch(RuntimeException e){getSharedPreferences("aod",0).edit().putBoolean("enabled",false).apply();Toast.makeText(this,"Nie można uruchomić AoD: "+e.getMessage(),Toast.LENGTH_LONG).show();}
        render();
    }
    private void disableRequested(){
        getSharedPreferences("aod",0).edit().putBoolean("enabled",false).apply();
        if(AodService.instance!=null)AodService.instance.stopTest("user disabled");else stopService(new Intent(this,AodService.class));
        render();
    }
    private void render(){
        boolean wanted=getSharedPreferences("aod",0).getBoolean("enabled",false);
        boolean running=AodService.instance!=null;
        syncing=true;enable.setChecked(wanted);syncing=false;
        status.setText(!wanted?"Wyłączone":running?"Włączone":"Oczekiwanie na uruchomienie");
        status.setTextColor(wanted&&running?0xff80cbc4:0xffdddddd);
        description.setText(!wanted?"Włącz, aby po zablokowaniu telefonu automatycznie podtrzymywać systemowy ekran uśpienia.":running?"Zablokuj telefon przyciskiem Power. Odblokuj jak zwykle, odciskiem palca. Ponowne Power wygasza ekran do następnego odblokowania.":"Otwórz aplikację lub wyłącz i włącz przełącznik. Sprawdź uprawnienia.");
    }
    private void maintenanceMenu(View anchor){
        PopupMenu m=new PopupMenu(this,anchor);
        m.getMenu().add("Sprawdź aktualizację");m.getMenu().add("Zainstaluj pobraną aktualizację");m.getMenu().add("Kopiuj diagnostykę");m.getMenu().add("Wyczyść diagnostykę");
        if(getSharedPreferences("native_aod",0).contains("backup"))m.getMenu().add("Przywrócenie dawnych ustawień Shizuku");
        m.setOnMenuItemClickListener(item->{String s=item.getTitle().toString();
            if(s.equals("Sprawdź aktualizację"))updater.check(true);
            else if(s.equals("Zainstaluj pobraną aktualizację"))updater.installPending();
            else if(s.equals("Kopiuj diagnostykę")){
                ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("MotoAoD",AodService.readLog(this)));Toast.makeText(this,"Skopiowano",Toast.LENGTH_SHORT).show();
            }else if(s.equals("Wyczyść diagnostykę"))AodService.clearLog(this);
            else startActivity(new Intent(this,MaintenanceActivity.class));
            return true;
        });m.show();
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==91&&results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED&&prerequisites())startEnabled();
    }
    @Override protected void onResume(){super.onResume();h.removeCallbacks(refresh);h.post(refresh);}
    @Override protected void onPause(){h.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);if(updater!=null)updater.close();super.onDestroy();}
}
