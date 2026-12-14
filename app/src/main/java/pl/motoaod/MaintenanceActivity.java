package pl.motoaod;
import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
public final class MaintenanceActivity extends Activity {
    private NativePanel panel;
    @Override protected void onCreate(Bundle b){super.onCreate(b);ScrollView s=new ScrollView(this);LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(20,20,20,20);s.addView(l);setContentView(s);panel=new NativePanel(this,l,true);}
    @Override protected void onDestroy(){if(panel!=null)panel.close();super.onDestroy();}
}
