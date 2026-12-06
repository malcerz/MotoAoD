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
                while((n=in.read(b))!=-1){if(out.size()+n>1000000)throw new IOException("Output too large");out.write(b,0,n);}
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
    public String displayDiagnostics(){
        try{
            StringBuilder s=new StringBuilder(snapshot()).append("\n");
            for(String l:cmd("dumpsys","display").split("\n")){
                String t=l.trim();
                if(t.startsWith("mScreenState=")||t.startsWith("mDisplayState=")||t.startsWith("mReportedScreenStateToPolicy=")||t.startsWith("mDozeState=")||t.startsWith("mDozeScreenState=")||t.startsWith("mGlobalDisplayState="))s.append(t).append("\n");
            }
            return s.toString();
        }catch(Exception e){return "ERROR: "+e;}
    }
    public void destroy(){System.exit(0);}
}
