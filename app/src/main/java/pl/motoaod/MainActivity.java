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
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private TextView status, description;
    private Switch enable;
    private AppUpdater updater;
    private boolean syncing;
    private SharedPreferences prefs;
    private TextView shizukuStatus,energyText;
    private EnergyStats.HistoryView energyHistory;
    private int energyDays=1;
    private long energyRefresh;
    private Switch directBrightness;
    private final Shizuku.OnRequestPermissionResultListener brightnessPermission=(code,result)->{if(code==62)runOnUiThread(()->{if(result==PackageManager.PERMISSION_GRANTED){prefs.edit().putBoolean("directBrightness",true).apply();if(directBrightness!=null)directBrightness.setChecked(true);}else Toast.makeText(this,"Brak zgody Shizuku",Toast.LENGTH_SHORT).show();render();});};
    private final Runnable refresh=new Runnable(){public void run(){render();h.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("aod",0);
        if(!prefs.contains("enabled")&&prerequisites())prefs.edit().putBoolean("enabled",true).apply();
        int p=dp(24);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setGravity(Gravity.CENTER_HORIZONTAL);l.setPadding(p,p,p,p);
        TextView title=new TextView(this);title.setText("MotoAoD");title.setTextSize(34);title.setTextColor(Color.WHITE);title.setGravity(Gravity.CENTER);
        l.addView(title,new LinearLayout.LayoutParams(-1,-2));
        TextView sub=new TextView(this);sub.setText("Natywny ekran uśpienia Motoroli");sub.setGravity(Gravity.CENTER);sub.setTextSize(15);l.addView(sub,new LinearLayout.LayoutParams(-1,-2));
        View gap=new View(this);l.addView(gap,new LinearLayout.LayoutParams(1,dp(28)));
        enable=new Switch(this);enable.setText("Always On Display");enable.setTextSize(21);l.addView(enable,new LinearLayout.LayoutParams(-1,-2));
        status=new TextView(this);status.setTextSize(18);status.setPadding(0,dp(18),0,dp(8));l.addView(status,new LinearLayout.LayoutParams(-1,-2));
        description=new TextView(this);description.setTextSize(15);l.addView(description,new LinearLayout.LayoutParams(-1,-2));
        section(l,"JASNOŚĆ AoD");
        TextView brightnessLabel=new TextView(this);
        brightnessLabel.setText("Jasność względem automatyki: "+prefs.getInt("brightnessScale",100)+"%");
        l.addView(brightnessLabel);
        SeekBar dimmer=new SeekBar(this);dimmer.setMax(18);
        dimmer.setProgress(Math.max(0,Math.min(18,(prefs.getInt("brightnessScale",100)-10)/5)));
        l.addView(dimmer,new LinearLayout.LayoutParams(-1,-2));
        TextView brightnessExample=new TextView(this);
        brightnessExample.setText("100% = pełna automatyka; 50% = połowa. Przy automatyce 40% i mnożniku 50% wynik to 20%.");brightnessExample.setTextSize(13);l.addView(brightnessExample);
        dimmer.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int progress,boolean user){int n=10+progress*5;brightnessLabel.setText("Jasność względem automatyki: "+n+"%");if(user)prefs.edit().putInt("brightnessScale",n).apply();}
            public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){}
        });
        setting(l,"Nie pozwalaj systemowi ściemniać AoD","brightWakeLock",true);
        directBrightness=setting(l,"Bezpośrednia regulacja przez Shizuku (opcjonalna)","directBrightness",false);
        directBrightness.setOnCheckedChangeListener((button,on)->{
            if(!on){prefs.edit().putBoolean("directBrightness",false).apply();return;}
            try{
                if(!Shizuku.pingBinder()||Shizuku.getUid()!=2000){button.setChecked(false);Toast.makeText(this,"Uruchom Shizuku w trybie ADB",Toast.LENGTH_LONG).show();return;}
                if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){button.setChecked(false);Shizuku.requestPermission(62);return;}
                prefs.edit().putBoolean("directBrightness",true).apply();
            }catch(RuntimeException e){button.setChecked(false);Toast.makeText(this,"Shizuku: "+e.getMessage(),Toast.LENGTH_LONG).show();}
        });
        shizukuStatus=new TextView(this);shizukuStatus.setTextSize(13);l.addView(shizukuStatus);
        Shizuku.addRequestPermissionResultListener(brightnessPermission);
        section(l,"INTELIGENTNE WYGASZANIE");
        setting(l,"Tryb kieszeni (natychmiast po zbliżeniu)","pocket",true);
        setting(l,"Tryb biurka","desk",true);
        Spinner minutes=new Spinner(this);
        final int[] values={1,2,3,5,10,15,30,60};
        String[] names=new String[values.length];int selected=3;
        for(int i=0;i<values.length;i++){names[i]=values[i]+" min";if(values[i]==prefs.getInt("deskMinutes",5))selected=i;}
        TextView deskLabel=new TextView(this);deskLabel.setText("Wygaszanie na biurku po");l.addView(deskLabel);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,names);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        minutes.setAdapter(adapter);minutes.setSelection(selected);l.addView(minutes,new LinearLayout.LayoutParams(-1,-2));
        minutes.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,View item,int position,long id){prefs.edit().putInt("deskMinutes",values[position]).apply();}
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        setting(l,"Ekranem do dołu","faceDown",true);
        setting(l,"Wybudzanie po podniesieniu / odsłonięciu","motionWake",true);
        section(l,"ZASILANIE");
        setting(l,"Nie wygaszaj na biurku podczas ładowania","deskCharging",true);
        TextView battery=new TextView(this);battery.setText("Wyłącz AoD przy baterii: "+prefs.getInt("batteryLimit",15)+"%");l.addView(battery);
        SeekBar bar=new SeekBar(this);bar.setMax(7);bar.setProgress(Math.max(0,Math.min(7,(prefs.getInt("batteryLimit",15)-5)/5)));l.addView(bar,new LinearLayout.LayoutParams(-1,-2));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int progress,boolean user){int n=5+progress*5;battery.setText("Wyłącz AoD przy baterii: "+n+"%");if(user)prefs.edit().putInt("batteryLimit",n).apply();}
            public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){}
        });
        Switch night=setting(l,"Harmonogram nocny","night",false);
        LinearLayout times=new LinearLayout(this);times.setOrientation(LinearLayout.HORIZONTAL);l.addView(times);
        timeButton(times,"Od","nightStart",23*60);timeButton(times,"Do","nightEnd",6*60);
        times.setVisibility(night.isChecked()?View.VISIBLE:View.GONE);
        night.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean("night",on).apply();times.setVisibility(on?View.VISIBLE:View.GONE);});
        section(l,"PERSONALIZACJA SYSTEMOWA");
        Button wallpaper=new Button(this);wallpaper.setText("Tapeta ekranu blokady");wallpaper.setAllCaps(false);l.addView(wallpaper);
        wallpaper.setOnClickListener(v->{try{startActivity(new Intent(Intent.ACTION_SET_WALLPAPER));}catch(Exception e){startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS));}});
        Button display=new Button(this);display.setText("Ustawienia ekranu i zegara Motoroli");display.setAllCaps(false);l.addView(display);
        display.setOnClickListener(v->startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
        section(l,"ZUŻYCIE ENERGII");
        TextView energyNote=new TextView(this);energyNote.setTextSize(13);
        energyNote.setText("Pomiar całego telefonu podczas AoD i inteligentnego wygaszania, tylko bez ładowarki. %/h jest szacunkiem; minimum 15 min danych (60 min przy odczycie samych procentów).");
        l.addView(energyNote);
        Spinner period=new Spinner(this);
        ArrayAdapter<String> periods=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"Ostatnie 24 godziny","Ostatnie 7 dni"});
        periods.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);period.setAdapter(periods);l.addView(period,new LinearLayout.LayoutParams(-1,-2));
        energyText=new TextView(this);energyText.setTextSize(15);energyText.setPadding(0,dp(8),0,dp(8));l.addView(energyText,new LinearLayout.LayoutParams(-1,-2));
        TextView historyLabel=new TextView(this);historyLabel.setText("Historia aktywnego AoD (%/h)");l.addView(historyLabel);
        energyHistory=new EnergyStats.HistoryView(this);l.addView(energyHistory,new LinearLayout.LayoutParams(-1,dp(144)));
        period.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View item,int position,long id){energyDays=position==0?1:7;renderEnergy(true);}
            public void onNothingSelected(AdapterView<?> parent){}
        });
        Button resetEnergy=new Button(this);resetEnergy.setAllCaps(false);resetEnergy.setText("Wyzeruj statystyki energii");l.addView(resetEnergy,new LinearLayout.LayoutParams(-1,-2));
        resetEnergy.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Wyzerować statystyki?").setMessage("Usunie całą historię pomiarów energii.").setNegativeButton("Anuluj",null).setPositiveButton("Wyzeruj",(d,w)->{
            try{EnergyStats.clear(this);if(AodService.instance!=null)AodService.instance.resetEnergy();renderEnergy(true);}
            catch(RuntimeException e){Toast.makeText(this,"Nie można wyzerować statystyk",Toast.LENGTH_SHORT).show();}
        }).show());
        LinearLayout footer=new LinearLayout(this);footer.setOrientation(LinearLayout.HORIZONTAL);footer.setGravity(Gravity.CENTER_VERTICAL);l.addView(footer,new LinearLayout.LayoutParams(-1,-2));
        TextView version=new TextView(this);version.setText("MotoAoD "+BuildConfig.VERSION_NAME+"   ·   ⋮");version.setTextSize(13);version.setGravity(Gravity.CENTER);version.setPadding(0,dp(16),0,dp(16));footer.addView(version,new LinearLayout.LayoutParams(0,-2,1));
        TextView coffee=new TextView(this);coffee.setText("Postaw mi kawę");coffee.setTextSize(14);coffee.setTextColor(0xff80cbc4);coffee.setPaintFlags(coffee.getPaintFlags()|android.graphics.Paint.UNDERLINE_TEXT_FLAG);coffee.setGravity(Gravity.CENTER);coffee.setPadding(0,dp(16),0,dp(16));footer.addView(coffee,new LinearLayout.LayoutParams(0,-2,1));
        coffee.setOnClickListener(v->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://buycoffee.to/malcerz")));}catch(ActivityNotFoundException e){Toast.makeText(this,"Brak przeglądarki",Toast.LENGTH_SHORT).show();}});
        version.setOnClickListener(v->maintenanceMenu(v));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(l);setContentView(scroll);
        updater=new AppUpdater(this);
        enable.setOnCheckedChangeListener((v,on)->{if(syncing)return;if(on)enableRequested();else disableRequested();});
        if(getSharedPreferences("aod",0).getBoolean("enabled",false)&&AodService.instance==null&&prerequisites())startEnabled();
        render();updater.check(false);
    }
    private void section(LinearLayout l,String text){TextView v=new TextView(this);v.setText(text);v.setTextColor(0xff80cbc4);v.setTextSize(13);v.setPadding(0,dp(22),0,dp(8));l.addView(v);}
    private Switch setting(LinearLayout l,String label,String key,boolean def){Switch v=new Switch(this);v.setText(label);v.setTextSize(16);v.setPadding(0,dp(8),0,dp(8));v.setChecked(prefs.getBoolean(key,def));l.addView(v,new LinearLayout.LayoutParams(-1,-2));v.setOnCheckedChangeListener((button,on)->prefs.edit().putBoolean(key,on).apply());return v;}
    private String timeText(int minutes){return String.format(java.util.Locale.US,"%02d:%02d",minutes/60,minutes%60);}
    private void timeButton(LinearLayout l,String label,String key,int def){
        Button b=new Button(this);b.setAllCaps(false);b.setText(label+" "+timeText(prefs.getInt(key,def)));l.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        b.setOnClickListener(v->{int n=prefs.getInt(key,def);new TimePickerDialog(this,(picker,hour,minute)->{int m=hour*60+minute;prefs.edit().putInt(key,m).apply();b.setText(label+" "+timeText(m));},n/60,n%60,true).show();});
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
    private void renderEnergy(boolean force){
        if(energyText==null||energyHistory==null)return;
        long now=SystemClock.elapsedRealtime();
        if(!force&&energyRefresh!=0&&now-energyRefresh<15000)return;
        energyRefresh=now;
        try{EnergyStats.Report r=EnergyStats.report(this,energyDays);energyText.setText(EnergyStats.describe(r));energyHistory.setReport(r);}
        catch(RuntimeException e){energyText.setText("Statystyki energii niedostępne.");android.util.Log.w("MotoAoD","Energy report failed",e);}
    }
    private void render(){
        renderEnergy(false);
        boolean wanted=getSharedPreferences("aod",0).getBoolean("enabled",false);
        boolean running=AodService.instance!=null;
        syncing=true;enable.setChecked(wanted);syncing=false;
        if(shizukuStatus!=null){
            boolean ready=false;try{ready=Shizuku.pingBinder()&&Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED&&Shizuku.getUid()==2000;}catch(RuntimeException ignored){}
            shizukuStatus.setText(prefs.getBoolean("directBrightness",false)?(ready?"Shizuku dostępne – sterowanie tymczasowe podczas AoD":"Shizuku niedostępne – pozostaje zwykła regulacja"):"Opcjonalnie: jeśli Motorola ignoruje suwak, włącz Shizuku.");
        }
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
    @Override protected void onResume(){super.onResume();renderEnergy(true);h.removeCallbacks(refresh);h.post(refresh);}
    @Override protected void onPause(){h.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);Shizuku.removeRequestPermissionResultListener(brightnessPermission);if(updater!=null)updater.close();super.onDestroy();}
}
