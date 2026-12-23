package pl.motoaod;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.graphics.*;
import android.os.*;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.*;

/** Whole-device discharge, attributed only to observed AoD / smart-sleep intervals. */
final class EnergyStats {
    private static final long HOUR=3600000L, DAY=24*HOUR, KEEP=8*DAY;
    private static Store store;
    private static synchronized Store db(Context c){
        if(store==null)store=new Store(c.getApplicationContext());
        return store;
    }
    private static final class Store extends SQLiteOpenHelper {
        Store(Context c){super(c,"energy.db",null,1);}
        @Override public void onCreate(SQLiteDatabase d){
            d.execSQL("CREATE TABLE samples (start INTEGER NOT NULL, end INTEGER NOT NULL, ms INTEGER NOT NULL, mode TEXT NOT NULL, factor INTEGER NOT NULL, pct REAL NOT NULL, mah REAL, mwh REAL, current REAL, estimated INTEGER NOT NULL)");
            d.execSQL("CREATE INDEX sample_end ON samples(end)");
        }
        @Override public void onUpgrade(SQLiteDatabase d,int oldVersion,int newVersion){}
    }
    private static final class Sample {
        long wall, elapsed, charge;
        int level, voltage, factor;
        String mode;
        double current;
    }
    private final Context context;
    private final BatteryManager battery;
    private Sample previous;
    private long lastPrune;
    EnergyStats(Context c){context=c.getApplicationContext();battery=c.getSystemService(BatteryManager.class);}
    private Sample read(){
        Intent b=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if(b==null||b.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1)!=0||battery==null||battery.isCharging())return null;
        int level=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1), scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
        if(level<0||scale<=0||level>scale)return null;
        Sample s=new Sample();s.wall=System.currentTimeMillis();s.elapsed=SystemClock.elapsedRealtime();
        s.level=Math.round(level*100f/scale);s.voltage=b.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1);
        s.charge=battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        int current=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        s.current=current==Integer.MIN_VALUE?Double.NaN:-current/1000.0;
        return s;
    }
    // Called on the service's existing main-thread callbacks, never schedules wakeups.
    void observe(String mode,int factor,boolean discard){
        try{
            if(mode==null&&previous==null)return;
            Sample next=read(), old=previous;
            if(next!=null){next.mode=mode;next.factor=factor;}
            if(!discard&&old!=null&&next!=null){
                long dt=next.elapsed-old.elapsed, wallDt=next.wall-old.wall;
                boolean same=Objects.equals(old.mode,mode)&&old.factor==factor;
                if(dt<1000&&dt>=0&&same)return;
                if(dt>=1000&&dt<=KEEP&&wallDt>0&&Math.abs(wallDt-dt)<120000){
                    write(old,next,dt);
                }
            }
            previous=mode==null?null:next;
        }catch(RuntimeException e){previous=null;android.util.Log.w("MotoAoD","Energy sample skipped",e);}
    }
    void finish(){observe(null,0,false);}
    private void write(Sample a,Sample b,long dt){
        // Charge counter is in microampere-hours. Keep signed deltas to avoid
        // upward bias from fuel-gauge noise; exclude implausible counter resets.
        double mah=Double.NaN,mwh=Double.NaN,pct=a.level-b.level;
        boolean estimated=true;
        if(a.charge>0&&b.charge>0&&a.charge<30000000L&&b.charge<30000000L){
            double delta=(a.charge-b.charge)/1000.0;
            if(Math.abs(delta)<=Math.max(20,dt/(double)HOUR*15000)){
                mah=delta;
                if(a.voltage>=2500&&a.voltage<=5000&&b.voltage>=2500&&b.voltage<=5000)
                    mwh=mah*(a.voltage+b.voltage)/2000.0;
                // Estimate full charge from the reported remaining charge and SOC.
                // At low SOC the integer percentage is too coarse for this estimate.
                if(a.level>=20&&b.level>=20){
                    double full=(a.charge/1000.0*100/a.level+b.charge/1000.0*100/b.level)/2;
                    if(full>=500&&full<=30000){pct=100*mah/full;estimated=false;}
                }
            }
        }
        ContentValues v=new ContentValues();
        v.put("start",a.wall);v.put("end",b.wall);v.put("ms",dt);v.put("mode",a.mode);v.put("factor",a.factor);
        v.put("pct",pct);if(Double.isFinite(mah))v.put("mah",mah);if(Double.isFinite(mwh))v.put("mwh",mwh);
        if(Double.isFinite(b.current))v.put("current",b.current);v.put("estimated",estimated?1:0);
        SQLiteDatabase d=db(context).getWritableDatabase();d.insertOrThrow("samples",null,v);
        if(b.elapsed-lastPrune>=HOUR||lastPrune==0){d.delete("samples","end < ?",new String[]{Long.toString(b.wall-KEEP)});lastPrune=b.elapsed;}
    }
    static void clear(Context c){db(c).getWritableDatabase().delete("samples",null,null);}
    static final class Totals {
        double ms,pct,mah,mwh,chargeMs,powerMs,coarseMs;
        void add(double duration,double p,double q,double e,boolean coarse,double fraction){
            ms+=duration*fraction;pct+=p*fraction;
            if(Double.isFinite(q)){mah+=q*fraction;chargeMs+=duration*fraction;}
            if(Double.isFinite(e)){mwh+=e*fraction;powerMs+=duration*fraction;}
            if(coarse)coarseMs+=duration*fraction;
        }
        double rate(){return ms>=(coarseMs>0?HOUR:15*60000L)?pct*HOUR/ms:Double.NaN;}
        String rateText(Context c){double r=rate();return Double.isFinite(r)?String.format(c.getResources().getConfiguration().getLocales().get(0),"%.2f %%/h%s",r,coarseMs>0?c.getString(R.string.coarse):""):"—";}
        String duration(){long m=(long)(ms/60000);return String.format(Locale.getDefault(),"%d h %02d min",m/60,m%60);}
        String line(Context c){return rateText(c)+"  ·  "+duration();}
    }
    static final class Report {
        final Totals active=new Totals();
        final Map<String,Totals> modes=new LinkedHashMap<>();
        final Map<Integer,Totals> factors=new TreeMap<>();
        final Totals[] history;
        double current=Double.NaN;
        long currentAt;
        Report(int bins){history=new Totals[bins];for(int i=0;i<bins;i++)history[i]=new Totals();}
    }
    static Report report(Context c,int days){
        int bins=days==1?24:7;long step=days==1?HOUR:DAY, now=System.currentTimeMillis(), from=now-bins*step;
        Report r=new Report(bins);
        try(Cursor cur=db(c).getReadableDatabase().rawQuery("SELECT start,end,ms,mode,factor,pct,mah,mwh,current,estimated FROM samples WHERE end > ? AND start < ? ORDER BY end",new String[]{Long.toString(from),Long.toString(now)})){
            while(cur.moveToNext()){
                long a=cur.getLong(0),b=cur.getLong(1),dt=cur.getLong(2);
                if(b<=a||dt<=0)continue;
                long left=Math.max(a,from),right=Math.min(b,now);
                if(right<=left)continue;
                double f=(right-left)/(double)(b-a),pct=cur.getDouble(5),mah=cur.isNull(6)?Double.NaN:cur.getDouble(6),mwh=cur.isNull(7)?Double.NaN:cur.getDouble(7);
                boolean coarse=cur.getInt(9)!=0;
                String mode=cur.getString(3);
                if("active".equals(mode)){
                    r.active.add(dt,pct,mah,mwh,coarse,f);
                    r.factors.computeIfAbsent(cur.getInt(4),k->new Totals()).add(dt,pct,mah,mwh,coarse,f);
                    if(!cur.isNull(8)){r.current=cur.getDouble(8);r.currentAt=b;}
                    int first=(int)((left-from)/step),last=(int)((right-1-from)/step);
                    for(int i=first;i<=last&&i<bins;i++){
                        long overlap=Math.min(right,from+(i+1)*step)-Math.max(left,from+i*step);
                        if(overlap>0)r.history[i].add(dt,pct,mah,mwh,coarse,overlap/(double)(b-a));
                    }
                }else r.modes.computeIfAbsent(mode,k->new Totals()).add(dt,pct,mah,mwh,coarse,f);
            }
        }
        return r;
    }
    static String describe(Context c,Report r){
        Totals a=r.active;Locale l=c.getResources().getConfiguration().getLocales().get(0);
        StringBuilder s=new StringBuilder(c.getString(R.string.active_aod)).append(a.rateText(c)).append("\n"+c.getString(R.string.measure_time)).append(a.duration());
        s.append("\n"+c.getString(R.string.avg_power)).append(a.powerMs>0?String.format(l,"%.3f W",a.mwh*HOUR/a.powerMs/1000):"—");
        s.append("\n"+c.getString(R.string.avg_current)).append(a.chargeMs>0?String.format(l,"%.0f mA",a.mah*HOUR/a.chargeMs):"—");
        s.append("\n"+c.getString(R.string.used_charge)).append(a.chargeMs>0?String.format(l,"%.1f mAh",a.mah):"—");
        if(a.chargeMs>0&&a.chargeMs<a.ms-1000)s.append(c.getString(R.string.partial_measure));
        s.append("\n"+c.getString(R.string.last_current)).append(Double.isFinite(r.current)?String.format(l,"%.0f mA (%s)",r.current,new SimpleDateFormat("dd.MM HH:mm",l).format(new Date(r.currentAt))):"—");
        s.append("\n\n"+c.getString(R.string.paused_aod));
        String[] keys={"pocket","desk","face-down","night","battery"}, labels={c.getString(R.string.pocket),c.getString(R.string.desk),c.getString(R.string.face_down),c.getString(R.string.night),c.getString(R.string.low_battery)};
        for(int i=0;i<keys.length;i++){Totals t=r.modes.get(keys[i]);s.append("\n").append(labels[i]).append(": ").append(t==null?"—":t.line(c));}
        s.append("\n\n"+c.getString(R.string.by_factor));
        if(r.factors.isEmpty())s.append("\n"+c.getString(R.string.no_data));
        for(Map.Entry<Integer,Totals> e:r.factors.entrySet())s.append("\n").append(e.getKey()).append("%: ").append(e.getValue().line(c));
        return s.toString();
    }
    static final class HistoryView extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private Totals[] bins=new Totals[0];
        HistoryView(Context c){super(c);setContentDescription(c.getString(R.string.history_accessibility));}
        void setReport(Report r){
            bins=r.history;StringBuilder desc=new StringBuilder(getContext().getString(R.string.history_description));
            for(Totals t:bins)desc.append(t.rateText(getContext())).append("; ");
            setContentDescription(desc.toString());invalidate();
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);if(bins.length==0)return;
            float density=getResources().getDisplayMetrics().density, left=44*density, right=getWidth()-8*density, top=14*density,bottom=getHeight()-24*density;
            if(right<=left||bottom<=top)return;
            double max=1;boolean has=false;
            for(Totals t:bins){double rate=t.rate();if(Double.isFinite(rate)){has=true;max=Math.max(max,Math.abs(rate));}}
            float mid=(top+bottom)/2;
            p.setColor(0xff9e9e9e);p.setTextSize(10*density);
            c.drawText(String.format(getContext().getResources().getConfiguration().getLocales().get(0),"%.1f",max),0,top+4*density,p);
            c.drawText("0",0,mid+4*density,p);
            c.drawText(String.format(getContext().getResources().getConfiguration().getLocales().get(0),"−%.1f",max),0,bottom,p);
            c.drawLine(left,mid,right,mid,p);
            float w=(right-left)/bins.length;
            for(int i=0;i<bins.length;i++){
                double rate=bins[i].rate();if(!Double.isFinite(rate))continue;
                float y=mid-(float)(rate/max)*(bottom-top)/2;
                p.setColor(0xff80cbc4);c.drawRect(left+i*w+1,Math.min(mid,y),left+(i+1)*w-1,Math.max(mid,y)+1,p);
            }
            p.setColor(0xffbdbdbd);c.drawText(bins.length==24?"−24 h":getContext().getString(R.string.minus_7d),left,getHeight()-5*density,p);
            p.setTextAlign(Paint.Align.RIGHT);c.drawText(getContext().getString(R.string.now),right,getHeight()-5*density,p);p.setTextAlign(Paint.Align.LEFT);
            if(!has)c.drawText(getContext().getString(R.string.insufficient_data),left+8*density,top+16*density,p);
        }
    }
}
