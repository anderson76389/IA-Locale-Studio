package fr.ialocale.mobile;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure Java validation shared by the Android updater and JVM tests. */
final class UpdateMetadata {
    static final String REPO="anderson76389/IA-Locale-Studio";
    static final String ASSET="IA-Locale-Studio.apk";
    static final String CHECKSUM="SHA256SUMS.txt";
    static final long MAX_BYTES=200L*1024*1024;
    private static final Pattern VERSION=Pattern.compile("v?([0-9]{1,6})\\.([0-9]{1,6})\\.([0-9]{1,6})");
    private static final Pattern HASH=Pattern.compile("[a-fA-F0-9]{64}");
    private UpdateMetadata(){}
    static int[] version(String value){
        Matcher m=VERSION.matcher(value==null?"":value);
        if(!m.matches())return null;
        return new int[]{Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3))};
    }
    static boolean newer(String a,String b){
        int[] x=version(a),y=version(b);
        if(x==null||y==null)return false;
        for(int i=0;i<3;i++)if(x[i]!=y[i])return x[i]>y[i];
        return false;
    }
    static String releaseUrl(String version,String name)throws IOException{
        if(version(version)==null||version.startsWith("v")||!(ASSET.equals(name)||CHECKSUM.equals(name)))
            throw new IOException("Version ou fichier interdit.");
        return "https://github.com/"+REPO+"/releases/download/v"+version+"/"+name;
    }
    static boolean allowed(String raw){
        try{
            URI u=URI.create(raw);
            if(!"https".equals(u.getScheme())||u.getUserInfo()!=null||u.getPort()!=-1||u.getFragment()!=null)return false;
            String h=u.getHost();
            if("api.github.com".equals(h))return ("/repos/"+REPO+"/releases/latest").equals(u.getPath());
            if("github.com".equals(h))return u.getPath().startsWith("/"+REPO+"/releases/download/");
            return "release-assets.githubusercontent.com".equals(h)||"objects.githubusercontent.com".equals(h);
        }catch(Exception e){return false;}
    }
    static String digest(String text,String name)throws IOException{
        String result=null;
        for(String line:text.split("\\r?\\n")){
            String[] fields=line.trim().split("\\s+");
            if(fields.length!=2||!(fields[1].equals(name)||fields[1].equals("*"+name)))continue;
            if(result!=null||!HASH.matcher(fields[0]).matches())throw new IOException("Empreinte ambiguë ou invalide.");
            result=fields[0].toLowerCase(Locale.ROOT);
        }
        if(result==null)throw new IOException("Empreinte du fichier absente.");
        return result;
    }
    static boolean validDigest(String value){return value!=null&&HASH.matcher(value).matches();}
    static String announcedCertificate(String notes){
        if(notes==null)return "";
        String found="";
        for(String line:notes.split("\\r?\\n")){
            Matcher m=Pattern.compile("^Android certificate \\((?:debug|production)\\): ([a-fA-F0-9]{64})$").matcher(line.trim());
            if(!m.matches())continue;
            String value=m.group(1).toLowerCase(Locale.ROOT);
            if(!found.isEmpty()&&!found.equals(value))return "";
            found=value;
        }
        return found;
    }
    static boolean certificateMismatch(String installed,String announced){
        return validDigest(installed)&&validDigest(announced)&&!installed.equalsIgnoreCase(announced);
    }
}
