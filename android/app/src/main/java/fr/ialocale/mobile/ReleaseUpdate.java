package fr.ialocale.mobile;

import android.content.Context;
import android.content.Intent;
import android.content.ClipData;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.HashSet;
import java.util.Set;

final class ReleaseUpdate {
    static final class Offer {
        final String current,version,certificate;
        final long size;
        final boolean available;
        Offer(String current,String version,long size){this(current,version,size,"");}
        Offer(String current,String version,long size,String certificate){
            this.current=current;this.version=version;this.size=size;this.certificate=certificate;
            available=UpdateMetadata.newer(version,current);
        }
    }
    private ReleaseUpdate(){}
    static String current(Context c){
        try{return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName;}
        catch(PackageManager.NameNotFoundException e){return "0.2.0";}
    }
    private static HttpURLConnection connect(String address)throws IOException{
        for(int i=0;i<5;i++){
            if(!UpdateMetadata.allowed(address))throw new IOException("Adresse de mise à jour refusée.");
            HttpURLConnection c=(HttpURLConnection)new URL(address).openConnection();
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(12000);c.setReadTimeout(25000);
            c.setUseCaches(false);
            if(address.startsWith("https://api.github.com/"))c.setRequestProperty("Cache-Control","no-cache");
            c.setRequestProperty("User-Agent","Claude-local-updater");
            c.setRequestProperty("Accept",address.startsWith("https://api.github.com/")?"application/vnd.github+json":"application/octet-stream");
            int status;
            try{status=c.getResponseCode();}catch(IOException e){c.disconnect();throw e;}
            if(status==200)return c;
            String redirect=c.getHeaderField("Location");c.disconnect();
            if(status>=300&&status<400&&redirect!=null){address=new URL(new URL(address),redirect).toString();continue;}
            throw new IOException("GitHub : HTTP "+status);
        }
        throw new IOException("Trop de redirections.");
    }
    private static String text(String address,int max)throws IOException{
        HttpURLConnection c=connect(address);
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            for(int n;(n=in.read(buf))!=-1;){if(out.size()+n>max)throw new IOException("Métadonnées trop volumineuses.");out.write(buf,0,n);}
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }finally{c.disconnect();}
    }
    static Offer check(Context context)throws Exception{
        JSONObject r=new JSONObject(text("https://api.github.com/repos/"+UpdateMetadata.REPO+"/releases/latest",1024*1024));
        String tag=r.getString("tag_name");
        if(r.optBoolean("draft",true)||r.optBoolean("prerelease",true)||!tag.startsWith("v")||UpdateMetadata.version(tag)==null)
            throw new IOException("Release officielle incompatible.");
        long size=0;int files=0,checks=0;
        JSONArray assets=r.getJSONArray("assets");
        for(int i=0;i<assets.length();i++){
            JSONObject a=assets.getJSONObject(i);
            String name=a.getString("name");long bytes=a.getLong("size");
            if(UpdateMetadata.ASSET.equals(name)){files++;size=bytes;}
            if(UpdateMetadata.CHECKSUM.equals(name)&&bytes>0&&bytes<=16384)checks++;
        }
        if(files!=1||checks!=1||size<=0||size>UpdateMetadata.MAX_BYTES)throw new IOException("Fichiers de release invalides.");
        return new Offer(current(context),tag.substring(1),size,UpdateMetadata.announcedCertificate(r.optString("body","")));
    }
    private static String hex(byte[] value){
        StringBuilder s=new StringBuilder(value.length*2);
        for(byte b:value)s.append(Character.forDigit((b&255)>>4,16)).append(Character.forDigit(b&15,16));
        return s.toString();
    }
    static String installedCertificate(Context c){
        try{
            PackageManager pm=c.getPackageManager();
            int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
            PackageInfo p=pm.getPackageInfo(c.getPackageName(),flags);
            Signature[] signatures=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;
            if(signatures==null||signatures.length!=1)return "";
            return hex(MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray()));
        }catch(Exception e){return "";}
    }
    private static File dir(Context c){return new File(c.getCacheDir(),"claude-updates");}
    static File stagedFile(Context c){return new File(dir(c),"verified.apk");}
    private static File receipt(Context c){return new File(dir(c),"receipt.txt");}
    static boolean hasStaged(Context c){return stagedFile(c).isFile()&&receipt(c).isFile();}
    // A receipt only describes a pending download. The full digest and
    // package certificate are verified again before every installation.
    static String stagedVersion(Context c){
        try{
            File r=receipt(c);
            if(!hasStaged(c)||r.length()>512||stagedFile(c).length()<=0||stagedFile(c).length()>UpdateMetadata.MAX_BYTES)return "";
            String[] parts=new String(java.nio.file.Files.readAllBytes(r.toPath()),StandardCharsets.UTF_8).split("\\r?\\n");
            if(parts.length==2&&UpdateMetadata.newer(parts[0],current(c))&&UpdateMetadata.validDigest(parts[1]))return parts[0];
        }catch(Exception ignored){}
        return "";
    }
    private static String hash(File f)throws Exception{
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        long count=0;
        try(InputStream in=new BufferedInputStream(new FileInputStream(f))){
            byte[] b=new byte[65536];for(int n;(n=in.read(b))!=-1;){
                count+=n;if(count>UpdateMetadata.MAX_BYTES)throw new IOException("APK trop volumineux.");
                sha.update(b,0,n);
            }
        }
        if(count==0)throw new IOException("APK vide.");
        return hex(sha.digest());
    }
    static void download(Context context,Offer offer,BooleanSupplier cancelled,IntConsumer progress)throws Exception{
        Offer fresh=check(context);
        if(!offer.available||!fresh.available||!fresh.version.equals(offer.version)||fresh.size!=offer.size)
            throw new IOException("La release a changé. Vérifiez à nouveau.");
        File folder=dir(context);
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("Dossier de mise à jour inaccessible.");
        if(folder.getUsableSpace()<offer.size+16L*1024*1024)throw new IOException("Stockage insuffisant.");
        String expected=UpdateMetadata.digest(text(UpdateMetadata.releaseUrl(offer.version,UpdateMetadata.CHECKSUM),16384),UpdateMetadata.ASSET);
        File part=new File(folder,"download.part.apk");
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        HttpURLConnection c=connect(UpdateMetadata.releaseUrl(offer.version,UpdateMetadata.ASSET));
        try{
            long count=0;int last=-1;
            try(InputStream in=new BufferedInputStream(c.getInputStream());FileOutputStream out=new FileOutputStream(part)){
                byte[] b=new byte[65536];
                for(int n;(n=in.read(b))!=-1;){
                    if(cancelled.getAsBoolean())throw new IOException("Téléchargement annulé.");
                    count+=n;if(count>offer.size)throw new IOException("Taille de téléchargement incorrecte.");
                    sha.update(b,0,n);out.write(b,0,n);
                    int percent=(int)(count*100/offer.size);
                    if(percent!=last){last=percent;progress.accept(percent);}
                }
                out.getFD().sync();
            }
            if(cancelled.getAsBoolean()||count!=offer.size||!expected.equals(hex(sha.digest())))
                throw new IOException("Téléchargement incomplet ou empreinte incorrecte.");
            verifyPackage(context,part,offer.version);
            // Never replace an already installed package or its data here.
            // A valid APK and receipt are staged privately until confirmation.
            File dest=stagedFile(context);
            java.nio.file.Files.move(part.toPath(),dest.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            try(FileOutputStream out=new FileOutputStream(receipt(context))){
                out.write((offer.version+"\n"+expected+"\n").getBytes(StandardCharsets.UTF_8));out.getFD().sync();
            }
        }finally{c.disconnect();part.delete();}
    }
    private static long code(PackageInfo p){
        return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;
    }
    private static Set<String> signers(PackageInfo p){
        Signature[] values=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;
        Set<String> result=new HashSet<>();
        if(values!=null)for(Signature sig:values)result.add(sig.toCharsString());
        return result;
    }
    static void verifyPackage(Context c,File f,String version)throws Exception{
        PackageManager pm=c.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo installed=pm.getPackageInfo(c.getPackageName(),flags);
        PackageInfo candidate=pm.getPackageArchiveInfo(f.getAbsolutePath(),flags);
        if(candidate==null||!c.getPackageName().equals(candidate.packageName))throw new IOException("APK ou identifiant d’application incorrect.");
        if(!version.equals(candidate.versionName)||!UpdateMetadata.newer(version,installed.versionName)||code(candidate)<=code(installed))
            throw new IOException("La version téléchargée n’est pas une mise à jour.");
        Set<String> old=signers(installed),next=signers(candidate);
        if(old.isEmpty()||!old.equals(next))
            throw new IOException("Signature Android différente. Installation bloquée pour protéger vos modèles et conversations. Ne désinstallez pas Claude.");
    }
    static String verifyStaged(Context c)throws Exception{
        File receipt=receipt(c),apk=stagedFile(c);
        if(!receipt.isFile()||receipt.length()>512||!apk.isFile())throw new IOException("Aucune mise à jour téléchargée.");
        String[] parts=new String(java.nio.file.Files.readAllBytes(receipt.toPath()),StandardCharsets.UTF_8).split("\\r?\\n");
        if(parts.length!=2||UpdateMetadata.version(parts[0])==null||!UpdateMetadata.validDigest(parts[1])||!parts[1].equals(hash(apk)))
            throw new IOException("APK en cache non valide.");
        verifyPackage(c,apk,parts[0]);return parts[0];
    }
    static Intent installIntent(Context c){
        Uri uri=Uri.parse("content://"+c.getPackageName()+".updates/apk");
        Intent i=new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri,"application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("Mise à jour Claude",uri));
        return i;
    }
}
