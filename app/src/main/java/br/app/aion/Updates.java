package br.app.aion;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

final class Updates {
    private static final String HOST="https://aion-galaxy-updates.israelrodriguesnogueira.workers.dev";
    private final Activity host;
    private final Button button;
    private final BooleanSupplier foreground;
    private final Runnable pause;
    private final SharedPreferences store;
    private boolean busy;
    private String candidate;
    Updates(Activity a,Button b,BooleanSupplier front,Runnable p){
        host=a;button=b;foreground=front;pause=p;
        store=a.getSharedPreferences("updates",0);
        button.setContentDescription("Abrir IQ. Mantenha pressionado para buscar atualizações");
    }
    boolean available(){return candidate!=null;}
    private PackageInfo current()throws Exception{
        return host.getPackageManager().getPackageInfo(host.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
    }
    private PackageInfo verified(File file,long expected)throws Exception{
        PackageInfo old=current(), next=host.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(next==null||!old.packageName.equals(next.packageName)||next.getLongVersionCode()<=old.getLongVersionCode()
          ||(expected>0&&expected!=next.getLongVersionCode())||next.signingInfo==null||old.signingInfo==null
          ||old.signingInfo.getApkContentsSigners().length!=1
          ||!Arrays.equals(old.signingInfo.getApkContentsSigners(),next.signingInfo.getApkContentsSigners()))
            throw new SecurityException("Assinatura ou versão incompatível");
        return next;
    }
    private static byte[] read(InputStream in,int limit)throws IOException{
        try(InputStream src=in;ByteArrayOutputStream buffer=new ByteArrayOutputStream()){
            byte[] block=new byte[8192];int n;
            while((n=src.read(block))!=-1){if(buffer.size()+n>limit)throw new IOException();buffer.write(block,0,n);}
            return buffer.toByteArray();
        }
    }
    private byte[] get(String path,int max)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(HOST+path).openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(8000);c.setReadTimeout(15000);c.setUseCaches(false);
        String key=new String(read(host.getAssets().open("channel.dat"),128),StandardCharsets.US_ASCII).trim();
        if(!key.matches("[0-9a-f]{64}"))throw new IOException();
        c.setRequestProperty("Authorization","Bearer "+key);
        try{if(c.getResponseCode()!=200)throw new IOException();return read(c.getInputStream(),max);}
        finally{c.disconnect();}
    }
    private String fetch(boolean manual)throws Exception{
        File cache=UpdatePackage.file(host);
        if(cache.exists()){
            try{return verified(cache,0).versionName;}
            catch(Exception stale){cache.delete();}
        }
        long age=System.currentTimeMillis()-store.getLong("checked",0);
        if(!manual&&age>=0&&age<21600000L)return null;
        JSONObject data=new JSONObject(new String(get("/stable.json",4096),StandardCharsets.UTF_8));
        if(!host.getPackageName().equals(data.getString("package")))throw new SecurityException();
        long code=data.getLong("versionCode");
        if(code<current().getLongVersionCode())throw new IOException();
        if(code==current().getLongVersionCode()){
            store.edit().putLong("checked",System.currentTimeMillis()).apply();return null;
        }
        byte[] body=get("/stable.apk",8*1024*1024);
        StringBuilder hex=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(body))hex.append(String.format("%02x",b&255));
        if(!hex.toString().equals(data.getString("sha256")))throw new SecurityException();
        File temp=File.createTempFile("check-",".apk",host.getCacheDir());
        try{
            try(FileOutputStream o=new FileOutputStream(temp)){o.write(body);o.getFD().sync();}
            PackageInfo next=verified(temp,code);
            if(!temp.renameTo(cache))throw new IOException();
            return next.versionName;
        }finally{temp.delete();}
    }
    void check(boolean manual){
        if(busy||!foreground.getAsBoolean())return;
        busy=true;
        if(manual)notice("Procurando atualizações…");
        new Thread(()->{
            try{
                String here=current().versionName;String next=fetch(manual);
                host.runOnUiThread(()->{
                    busy=false;if(host.isDestroyed())return;
                    candidate=next;button.setText(next==null?"IQ":"Atualizar");
                    button.setTextSize(next==null?12:10);
                    if(!foreground.getAsBoolean())return;
                    if(manual&&next==null)notice("AION "+here+" atualizado");
                    if(next!=null){button.setContentDescription("Atualizar AION para "+next);
                        if(manual)offer();else notice("AION "+next+" disponível. Toque em Atualizar quando terminar.");}
                });
            }catch(Exception e){host.runOnUiThread(()->{busy=false;if(manual&&foreground.getAsBoolean())notice("Não foi possível validar a atualização. A versão atual foi mantida.");});}
        },"AION-updates").start();
    }
    private void notice(String text){Toast.makeText(host,text,Toast.LENGTH_LONG).show();}
    void offer(){
        if(!available()||!foreground.getAsBoolean())return;
        new AlertDialog.Builder(host).setTitle("AION "+candidate+" disponível")
          .setMessage("Pacote baixado e assinatura conferida. A leitura será interrompida. O Android pode pedir sua confirmação.")
          .setNegativeButton("Depois",null).setPositiveButton("Atualizar",(d,w)->install()).show();
    }
    private void install(){
        try{
            verified(UpdatePackage.file(host),0);
            pause.run();
            if(!host.getPackageManager().canRequestPackageInstalls()){
                notice("Se autorizar esta fonte, volte ao AION e toque em Atualizar.");
                host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+host.getPackageName())));return;
            }
            Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(UpdatePackage.uri(host),UpdatePackage.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            host.startActivity(i);
        }catch(Exception e){notice("Instalação indisponível. A versão atual foi mantida.");}
    }
}
