package pl.motoaod;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

final class AppUpdater {
    private static final String BASE="https://github.com/malcerz/MotoAoD/releases/";
    private static final String ASSET="MotoAoD-release.apk";
    private static final int MAX_APK=50*1024*1024;
    private final Activity a;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final File dir, apk, meta;
    private boolean busy, closed;
    AppUpdater(Activity activity){
        a=activity;dir=new File(a.getCacheDir(),"updates");apk=new File(dir,ASSET);meta=new File(dir,"verified.json");
    }
    void close(){closed=true;worker.shutdownNow();}
    private void ui(Runnable r){a.runOnUiThread(()->{if(!closed&&!a.isFinishing()&&!a.isDestroyed())r.run();});}
    private void toast(String message){Toast.makeText(a,message,Toast.LENGTH_LONG).show();}
    private void error(Exception e){busy=false;toast("Aktualizacja: "+e.getMessage());}
    void check(boolean manual){
        if(busy){if(manual)toast("Sprawdzanie aktualizacji w toku");return;}
        busy=true;
        worker.execute(()->{
            try{
                JSONObject info=new JSONObject(new String(readUrl(BASE+"latest/download/update.json",65536),StandardCharsets.UTF_8));
                validate(info);
                int code=info.getInt("versionCode");
                ui(()->{
                    busy=false;
                    if(code<=BuildConfig.VERSION_CODE){if(manual)toast("Masz aktualną wersję");return;}
                    new AlertDialog.Builder(a).setTitle("MotoAoD "+info.optString("versionName"))
                        .setMessage("Dostępna nowa wersja. Pobrać i zweryfikować APK?")
                        .setNegativeButton("Później",null).setPositiveButton("Pobierz",(d,w)->download(info)).show();
                });
            }catch(Exception e){ui(()->{busy=false;if(manual)toast("Nie można sprawdzić aktualizacji: "+e.getMessage());});}
        });
    }
    private void validate(JSONObject j)throws Exception{
        if(!a.getPackageName().equals(j.getString("packageName")))throw new IOException("Nieprawidłowy pakiet");
        if(j.getInt("versionCode")<=0||!j.getString("versionName").matches("[0-9]+\\.[0-9]+\\.[0-9]+"))throw new IOException("Nieprawidłowa wersja");
        if(!j.getString("sha256").matches("[a-fA-F0-9]{64}"))throw new IOException("Nieprawidłowy SHA-256");
        if(j.getLong("size")<=0||j.getLong("size")>MAX_APK)throw new IOException("Nieprawidłowy rozmiar");
    }
    private void download(JSONObject info){
        if(busy)return;busy=true;toast("Pobieranie aktualizacji…");
        worker.execute(()->{
            File temp=new File(dir,"download.tmp");
            try{
                if(!dir.exists()&&!dir.mkdirs())throw new IOException("Brak katalogu aktualizacji");
                meta.delete();apk.delete();temp.delete();
                String url=BASE+"download/v"+info.getString("versionName")+"/"+ASSET;
                try(OutputStream out=new FileOutputStream(temp)){transfer(url,out,MAX_APK);}
                verify(temp,info);
                if(!temp.renameTo(apk))throw new IOException("Nie można zapisać APK");
                try(OutputStream out=new FileOutputStream(meta)){out.write(info.toString().getBytes(StandardCharsets.UTF_8));}
                ui(()->{busy=false;installPending();});
            }catch(Exception e){temp.delete();meta.delete();apk.delete();ui(()->error(e));}
        });
    }
    void installPending(){
        if(busy){toast("Aktualizacja w toku");return;}
        if(!meta.isFile()||!apk.isFile()){toast("Brak pobranej aktualizacji");return;}
        busy=true;worker.execute(()->{
            try{
                JSONObject j;
                try(InputStream in=new FileInputStream(meta)){ByteArrayOutputStream out=new ByteArrayOutputStream();copy(in,out,65536);j=new JSONObject(out.toString("UTF-8"));}
                validate(j);verify(apk,j);
                ui(()->{
                    busy=false;
                    if(!a.getPackageManager().canRequestPackageInstalls()){
                        new AlertDialog.Builder(a).setTitle("Zezwól na instalowanie aktualizacji")
                            .setMessage("Po zezwoleniu wróć do MotoAoD i naciśnij Zainstaluj pobraną aktualizację.")
                            .setNegativeButton("Anuluj",null).setPositiveButton("Ustawienia",(d,w)->{
                                try{a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));}catch(Exception e){toast(e.getMessage());}
                            }).show();return;
                    }
                    try{
                        if(AodService.instance!=null)AodService.instance.stopTest("app update");
                        Uri uri=FileProvider.getUriForFile(a,a.getPackageName()+".updates",apk);
                        Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        a.startActivity(i);
                    }catch(Exception e){error(e);}
                });
            }catch(Exception e){ui(()->error(e));}
        });
    }
    private void verify(File file,JSONObject j)throws Exception{
        if(file.length()!=j.getLong("size"))throw new IOException("Niepoprawny rozmiar APK");
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
        StringBuilder hex=new StringBuilder();for(byte b:md.digest())hex.append(String.format(java.util.Locale.US,"%02x",b&255));
        if(!hex.toString().equalsIgnoreCase(j.getString("sha256")))throw new IOException("Błędna suma SHA-256");
        PackageManager pm=a.getPackageManager();
        PackageInfo candidate=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo current=pm.getPackageInfo(a.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(candidate==null||!a.getPackageName().equals(candidate.packageName)||candidate.getLongVersionCode()!=j.getInt("versionCode")||candidate.getLongVersionCode()<=current.getLongVersionCode())throw new IOException("Niezgodny pakiet lub wersja");
        if(candidate.signingInfo==null||current.signingInfo==null)throw new IOException("Brak podpisu APK");
        android.content.pm.Signature[] x=candidate.signingInfo.getApkContentsSigners(),y=current.signingInfo.getApkContentsSigners();
        if(x==null||y==null||x.length!=1||y.length!=1||!Arrays.equals(x[0].toByteArray(),y[0].toByteArray()))throw new IOException("Podpis APK nie pasuje do zainstalowanej aplikacji");
    }
    private static byte[] readUrl(String url,int max)throws Exception{ByteArrayOutputStream out=new ByteArrayOutputStream();transfer(url,out,max);return out.toByteArray();}
    private static void transfer(String url,OutputStream out,int max)throws Exception{
        URL u=new URL(url);
        for(int i=0;i<8;i++){
            String host=u.getHost();
            if(!"https".equals(u.getProtocol())||!(host.equals("github.com")||host.endsWith(".githubusercontent.com")))throw new IOException("Niedozwolony adres aktualizacji");
            HttpsURLConnection c=(HttpsURLConnection)u.openConnection();
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(30000);c.setRequestProperty("User-Agent","MotoAoD-updater");
            try{
                int code=c.getResponseCode();
                if(code>=300&&code<400){String loc=c.getHeaderField("Location");if(loc==null)throw new IOException("Brak przekierowania");u=new URL(u,loc);continue;}
                if(code!=200)throw new IOException("HTTP "+code);
                if(c.getContentLengthLong()>max)throw new IOException("Plik zbyt duży");
                try(InputStream in=c.getInputStream()){copy(in,out,max);}return;
            }finally{c.disconnect();}
        }
        throw new IOException("Zbyt wiele przekierowań");
    }
    private static void copy(InputStream in,OutputStream out,int max)throws IOException{
        byte[] b=new byte[16384];long total=0;int n;while((n=in.read(b))!=-1){total+=n;if(total>max||Thread.currentThread().isInterrupted())throw new IOException("Przerwano pobieranie lub przekroczono limit");out.write(b,0,n);}
    }
}
