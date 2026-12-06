package pl.motoaod;
import java.io.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public final class NativeAodService extends INativeAod.Stub {
    public NativeAodService(){}
    private String cmd(String... args)throws Exception{
        Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
        try{
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=p.getInputStream()){
                byte[] b=new byte[4096];int n;
                while((n=in.read(b))!=-1){if(out.size()+n>8000000)throw new IOException("Output too large");out.write(b,0,n);}
            }
            if(!p.waitFor(10,TimeUnit.SECONDS))throw new IOException("Command timeout");
            String s=out.toString("UTF-8").trim();
            if(p.exitValue()!=0)throw new IOException(s);return s;
        }finally{p.destroy();}
    }
    private String get(String key)throws Exception{return cmd("settings","--user","current","get","secure",key);}
    private void set(String key,String value)throws Exception{
        if("null".equals(value))cmd("settings","--user","current","delete","secure",key);
        else if("0".equals(value)||"1".equals(value))cmd("settings","--user","current","put","secure",key,value);
        else throw new IOException("Unexpected setting value");
    }
    private String snapshot()throws Exception{
        return new JSONObject().put("doze_enabled",get("doze_enabled")).put("doze_always_on",get("doze_always_on")).toString();
    }
    public String readSettings(){try{return snapshot();}catch(Exception e){return "ERROR: "+e;}}
    public String writeSettings(String enabled,String alwaysOn){
        try{
            if(!valid(enabled)||!valid(alwaysOn))throw new IOException("Invalid value");
            String a=get("doze_enabled"),b=get("doze_always_on");
            try{set("doze_enabled",enabled);set("doze_always_on",alwaysOn);
                if(!enabled.equals(get("doze_enabled"))||!alwaysOn.equals(get("doze_always_on")))throw new IOException("Settings verification failed");
            }catch(Exception e){try{set("doze_enabled",a);set("doze_always_on",b);}catch(Exception rollback){return "ERROR: "+e+"; rollback: "+rollback;}throw e;}
            return snapshot();
        }catch(Exception e){return "ERROR: "+e;}
    }
    private static boolean valid(String v){return "0".equals(v)||"1".equals(v)||"null".equals(v);}
    private void diagnostic(StringBuilder out,String title,String[] command,String filter){
        out.append("\n=== ").append(title).append(" ===\n");
        try{
            String data=cmd(command);
            int count=0;
            for(String l:data.split("\n")){
                if(filter==null||l.toLowerCase(java.util.Locale.ROOT).matches(filter)){
                    out.append(l.trim()).append("\n");if(++count>=100)break;
                }
            }
            if(count==0)out.append("(no matching lines)\n");
        }catch(Exception e){out.append("ERROR: ").append(e).append("\n");}
    }
    public String displayDiagnostics(){
        StringBuilder s=new StringBuilder(readSettings());
        for(String target:new String[]{"android","com.android.systemui"}){
            for(String name:new String[]{"config_dozeAlwaysOnDisplayAvailable","config_dozeAlwaysOnEnabled","config_dozeAfterScreenOff"}){
                diagnostic(s,target+" / "+name,new String[]{"cmd","overlay","lookup","--user","current",target,target+":bool/"+name},null);
            }
            diagnostic(s,target+" / component string",new String[]{"cmd","overlay","lookup","--user","current",target,target+":string/config_dozeComponent"},null);
        }
        diagnostic(s,"RRO",new String[]{"cmd","overlay","list","--user","current"},".*(doze|ambient|aod|motorola|systemui|framework).*");
        diagnostic(s,"Dreams",new String[]{"dumpsys","dreams"},".*(doze|ambient|dreaming|dreamcomponent|canstartdream).*");
        diagnostic(s,"Power",new String[]{"dumpsys","power"},".*(wakefulness|doze|ambient|displaypower|battery saver|lowpower).*");
        diagnostic(s,"Display",new String[]{"dumpsys","display"},".*(mscreenstate|mdisplaystate|mreportedscreenstate|mdozestate|mdozescreenstate|mglobaldisplaystate|state=doze|state=off|state=on).*");
        diagnostic(s,"SystemUI",new String[]{"dumpsys","activity","service","com.android.systemui/.SystemUIService"},".*(alwayson|always_on|aod|doze|ambient).*");
        return s.toString();
    }
    public void destroy(){System.exit(0);}
}
