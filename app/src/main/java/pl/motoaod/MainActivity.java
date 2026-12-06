package pl.motoaod;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.Locale;

public class MainActivity extends Activity {
    private android.content.SharedPreferences prefs;
    private LinearLayout root;
    private TextView status, log;
    private Preview preview;
    private AppUpdater updater;
    private NativePanel nativePanel;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        public void run() {
            if (status != null) status.setText(AodService.instance != null ? "Test nakładki: aktywny" : "Test nakładki: wyłączony");
            if (log != null) log.setText(AodService.readLog(MainActivity.this));
            handler.postDelayed(this, 2000);
        }
    };
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("aod", MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int p = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(p,p,p,p); scroll.addView(root); setContentView(scroll);
        TextView title = label("MotoAoD "+BuildConfig.VERSION_NAME+" · TEST"); title.setTextSize(25);
        label("Bez roota. Nakładka nie zastępuje systemowego uwierzytelniania. Drugi Power zatrzymuje próbę; limit czasu odsłania Keyguard.");
        updater = new AppUpdater(this);
        Switch auto = new Switch(this); auto.setText("Sprawdzaj aktualizacje przy uruchomieniu"); auto.setChecked(prefs.getBoolean("autoUpdate",true)); root.addView(auto);
        auto.setOnCheckedChangeListener((v,c)->prefs.edit().putBoolean("autoUpdate",c).apply());
        button("Sprawdź aktualizację", () -> updater.check(true));
        button("Zainstaluj pobraną aktualizację", () -> updater.installPending());
        status = label("");
        nativePanel = new NativePanel(this,root);
        label("TEST 3: Activity nad Keyguard. Wybierz metodę, uruchom test i naciśnij Power. Jeśli automatyczne wybudzenie nie zadziała, naciśnij Power ponownie. Zegar zawsze pozwala zakończyć test.");
        RadioGroup methods=new RadioGroup(this);
        String[] auth={"D1 – odsłoń systemowy ekran blokady","D2 – systemowe requestDismissKeyguard","D3 – systemowy BiometricPrompt (test aplikacji)"};
        for(int i=0;i<auth.length;i++){RadioButton option=new RadioButton(this);option.setId(200+i);option.setText(auth[i]);methods.addView(option);}
        methods.check(200+prefs.getInt("activityAuth",0));root.addView(methods);
        methods.setOnCheckedChangeListener((g,id)->prefs.edit().putInt("activityAuth",id-200).apply());
        Switch autoWake=new Switch(this);autoWake.setText("Activity: automatyczna próba wybudzenia (jedna)");autoWake.setChecked(prefs.getBoolean("activityWake",true));root.addView(autoWake);
        autoWake.setOnCheckedChangeListener((v,c)->prefs.edit().putBoolean("activityWake",c).apply());
        Switch lowHz=new Switch(this);lowHz.setText("Activity: żądaj najniższego odświeżania");lowHz.setChecked(prefs.getBoolean("activityLowHz",true));root.addView(lowHz);
        lowHz.setOnCheckedChangeListener((v,c)->prefs.edit().putBoolean("activityLowHz",c).apply());
        slider("Activity: jasność (%)","activityBrightness",1,25,3);
        slider("Activity: limit czasu (s)","activitySeconds",30,600,120);
        button("Uruchom test Activity D1 / D2 / D3", () -> {
            if(AodService.instance!=null)AodService.instance.stopTest("activity test");
            startActivity(new Intent(this,LockTestActivity.class));
        });
        label("TEST 2: zwykła nakładka. Android może ukryć ją pod Keyguard. Nie zastępuje czytnika ani nie zmienia zabezpieczeń dotyku.");
        button("Zezwól na wyświetlanie nad aplikacjami", () -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:"+getPackageName()))));
        RadioGroup group = new RadioGroup(this);
        String[] names = {"A · okrągłe wycięcie (przezroczystość systemowa)", "B · cztery osobne okna (zalecany)", "C · bez wycięcia (przezroczystość systemowa)"};
        for (int i=0;i<3;i++) {
            RadioButton r = new RadioButton(this); r.setId(100+i); r.setText(names[i]); group.addView(r);
        }
        group.check(100+prefs.getInt("mode",1)); root.addView(group);
        group.setOnCheckedChangeListener((g,id)-> {prefs.edit().putInt("mode",id-100).apply(); if(preview!=null)preview.invalidate();});
        label("Kalibracja: przeciągnij kółko na przybliżoną pozycję czytnika. Podgląd zachowuje proporcje ekranu.");
        preview = new Preview(); root.addView(preview,new LinearLayout.LayoutParams(-1,(int)(280*getResources().getDisplayMetrics().density)));
        slider("Promień wycięcia (% szerokości ekranu)", "radius", 4, 18, 8);
        slider("Żądana jasność okna (%)", "brightness", 1, 25, 3);
        slider("Limit czasu (sekundy)", "seconds", 30, 600, 120);
        Switch wake = new Switch(this); wake.setText("Próba wybudzenia po Power"); wake.setChecked(prefs.getBoolean("wake",false)); root.addView(wake);
        wake.setOnCheckedChangeListener((v,c)->prefs.edit().putBoolean("wake",c).apply());
        Switch keep = new Switch(this); keep.setText("Dodatkowy SCREEN_DIM_WAKE_LOCK"); keep.setChecked(prefs.getBoolean("keep",true)); root.addView(keep);
        keep.setOnCheckedChangeListener((v,c)->prefs.edit().putBoolean("keep",c).apply());
        button("Uzbrój jeden test → naciśnij Power", () -> {
            if(!Settings.canDrawOverlays(this)){Toast.makeText(this,"Najpierw zezwól na nakładkę",Toast.LENGTH_LONG).show();return;}
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},91);Toast.makeText(this,"Zezwól na powiadomienia i ponownie uzbrój test",Toast.LENGTH_LONG).show();return;}
            startForegroundService(new Intent(this,AodService.class).setAction("arm")); Toast.makeText(this,"Naciśnij Power; jeśli wybudzanie wyłączone, naciśnij ponownie w 10 s",Toast.LENGTH_LONG).show();
        });
        button("Przerwij / usuń AoD", () -> {if(AodService.instance!=null)AodService.instance.stopTest("user stop");});
        button("Kopiuj log", () -> {
            ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("MotoAoD",AodService.readLog(this)));
            Toast.makeText(this,"Skopiowano log",Toast.LENGTH_SHORT).show();
        });
        button("Wyczyść log", () -> {AodService.clearLog(this);log.setText("");});
        log=label(""); log.setTextSize(11); log.setTypeface(Typeface.MONOSPACE);
        if(prefs.getBoolean("autoUpdate",true))updater.check(false);
    }
    private TextView label(String s){TextView v=new TextView(this);v.setText(s);v.setPadding(0,8,0,8);root.addView(v);return v;}
    private void button(String s,Runnable r){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());root.addView(b);}
    private void slider(String title,String key,int min,int max,int def){
        TextView v=label(title+": "+prefs.getInt(key,def)); SeekBar b=new SeekBar(this);
        b.setMax(max-min);b.setProgress(prefs.getInt(key,def)-min);root.addView(b);
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int n,boolean user){v.setText(title+": "+(n+min));if(user){prefs.edit().putInt(key,n+min).apply();if(preview!=null)preview.invalidate();}}
            public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){}
        });
    }
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onDestroy(){if(nativePanel!=null)nativePanel.close();if(updater!=null)updater.close();super.onDestroy();}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
    private class Preview extends View {
        Paint p=new Paint(3); RectF frame=new RectF();
        Preview(){super(MainActivity.this);}
        @Override protected void onDraw(Canvas c){
            Rect bounds=getWindowManager().getMaximumWindowMetrics().getBounds();
            float ratio=(float)bounds.width()/Math.max(1,bounds.height());
            float h=getHeight()-12,w=Math.min(getWidth()-12,h*ratio);h=Math.min(h,w/ratio);
            frame.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
            p.setColor(Color.BLACK);c.drawRect(frame,p);p.setColor(0xffdddddd);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(w*.16f);c.drawText("09:43",frame.centerX(),frame.top+h*.22f,p);
            float x=frame.left+w*prefs.getFloat("x",.5f),y=frame.top+h*prefs.getFloat("y",.83f),r=w*prefs.getInt("radius",8)/100f;
            p.setColor(0xff80cbc4);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2);c.drawCircle(x,y,r,p);p.setStyle(Paint.Style.FILL);c.drawCircle(x,y,3,p);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e){
            if(e.getAction()==MotionEvent.ACTION_DOWN)getParent().requestDisallowInterceptTouchEvent(true);
            if(e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL)getParent().requestDisallowInterceptTouchEvent(false);
            if(e.getAction()==MotionEvent.ACTION_DOWN||e.getAction()==MotionEvent.ACTION_MOVE||e.getAction()==MotionEvent.ACTION_UP){
                if(frame.width()>0&&frame.height()>0){
                    float x=Math.max(.15f,Math.min(.85f,(e.getX()-frame.left)/frame.width()));
                    float y=Math.max(.40f,Math.min(.96f,(e.getY()-frame.top)/frame.height()));
                    prefs.edit().putFloat("x",x).putFloat("y",y).apply();invalidate();
                }
                if(e.getAction()==MotionEvent.ACTION_UP)performClick();return true;
            }return super.onTouchEvent(e);
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
