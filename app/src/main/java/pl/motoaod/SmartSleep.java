package pl.motoaod;

import android.content.SharedPreferences;
import java.util.Calendar;

final class SmartSleep {
    static final long DEBOUNCE=2000;
    private static final float G=9.80665f;
    private final SharedPreferences p;
    boolean nearKnown,near,accKnown,faceDown,flatUp;
    long nearSince=-1,faceSince=-1,stillSince=-1;
    private float ax,ay,az;
    SmartSleep(SharedPreferences prefs){p=prefs;}
    void reset(){nearKnown=near=accKnown=faceDown=flatUp=false;nearSince=faceSince=stillSince=-1;}
    void proximity(boolean isNear,long now){
        if(!nearKnown||near!=isNear)nearSince=isNear?now:-1;
        nearKnown=true;near=isNear;
    }
    boolean acceleration(float x,float y,float z,long now){
        float norm=(float)Math.sqrt(x*x+y*y+z*z);
        boolean moved=accKnown&&(Math.sqrt((x-ax)*(x-ax)+(y-ay)*(y-ay)+(z-az)*(z-az))>.70f||Math.abs(norm-G)>.9f);
        if(!accKnown||moved){ax=x;ay=y;az=z;}
        boolean down=norm>7&&norm<12&&z/norm<-.85f,up=norm>7&&norm<12&&z/norm>.88f;
        if(!down)faceSince=-1;else if(!faceDown||faceSince<0)faceSince=now;
        if(!up)stillSince=-1;else if(!flatUp||moved||stillSince<0)stillSince=now;
        faceDown=down;flatUp=up;accKnown=true;return moved;
    }
    void motion(long now){if(flatUp)stillSince=now;}
    boolean motionWake(){return p.getBoolean("motionWake",true);}
    boolean needsAccel(){return p.getBoolean("desk",true)||p.getBoolean("faceDown",true)||motionWake();}
    boolean needsProximity(){return p.getBoolean("pocket",true);}
    boolean night(){
        if(!p.getBoolean("night",false))return false;
        Calendar c=Calendar.getInstance();int now=c.get(Calendar.HOUR_OF_DAY)*60+c.get(Calendar.MINUTE);
        int start=p.getInt("nightStart",1380),end=p.getInt("nightEnd",360);
        return start==end|| (start<end ? now>=start&&now<end : now>=start||now<end);
    }
    String reason(long now,boolean charging,boolean immediate){
        if(night())return "night";
        if(needsProximity()&&nearKnown&&near&&(immediate||now-nearSince>=DEBOUNCE))return "pocket";
        if(p.getBoolean("faceDown",true)&&accKnown&&faceDown&&(immediate||now-faceSince>=DEBOUNCE))return "face-down";
        if(p.getBoolean("desk",true)&&accKnown&&flatUp&&stillSince>=0&&now-stillSince>=p.getInt("deskMinutes",5)*60000L
            &&!(charging&&p.getBoolean("deskCharging",true)))return "desk";
        return null;
    }
}
