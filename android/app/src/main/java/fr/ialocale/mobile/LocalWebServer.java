package fr.ialocale.mobile;

import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Explicitly started, loopback-only browser session. No remote execution,
 * CORS, filesystem paths supplied by the browser or external resources. */
final class LocalWebServer implements AutoCloseable {
    interface Bridge {
        JSONObject handle(String path,JSONObject body)throws Exception;
        File output()throws Exception;
    }
    private final Context context;
    private final Bridge bridge;
    private final ServerSocket server;
    private final ExecutorService executor;
    private final String token,host;
    private volatile boolean closed;
    private volatile Socket activeSocket;
    LocalWebServer(Context c,Bridge bridge)throws IOException{
        context=c.getApplicationContext();this.bridge=bridge;
        byte[] secret=new byte[32];new SecureRandom().nextBytes(secret);
        StringBuilder text=new StringBuilder();for(byte b:secret)text.append(String.format(Locale.ROOT,"%02x",b&255));
        token=text.toString();
        server=new ServerSocket();
        try{server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),1420),4);}
        catch(IOException e){server.close();throw e;}
        host="127.0.0.1:"+server.getLocalPort();
        executor=Executors.newSingleThreadExecutor();
        executor.execute(this::serve);
    }
    String link(){return "http://"+host+"/#"+token;}
    boolean isOpen(){return !closed;}
    private void serve(){
        while(!closed){
            try(Socket socket=server.accept()){
                activeSocket=socket;
                if(closed)return;
                socket.setSoTimeout(3500);
                serveClient(socket);
            }catch(IOException e){if(closed)return;}
            catch(Exception ignored){}
        }
    }
    private static String line(InputStream in,int max)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        while(out.size()<=max){
            int b=in.read();
            if(b<0)throw new EOFException();
            if(b=='\n'){
                byte[] raw=out.toByteArray();
                if(raw.length==0||raw[raw.length-1]!='\r')throw new IOException("HTTP invalide");
                return new String(raw,0,raw.length-1,StandardCharsets.ISO_8859_1);
            }
            if(b==0)throw new IOException("HTTP invalide");
            out.write(b);
        }
        throw new IOException("En-tête trop long");
    }
    private void serveClient(Socket socket)throws Exception{
        BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
        BufferedOutputStream out=new BufferedOutputStream(socket.getOutputStream());
        String[] first=line(in,2048).split(" ",-1);
        if(first.length!=3||!"HTTP/1.1".equals(first[2])){error(out,400,"Requête invalide");return;}
        String method=first[0],path=first[1];
        Map<String,String> headers=new HashMap<>();
        int count=0,total=0;
        while(true){
            String h=line(in,2048);if(h.isEmpty())break;
            total+=h.length();if(++count>40||total>8192){error(out,400,"En-têtes trop longs");return;}
            int colon=h.indexOf(':');if(colon<1){error(out,400,"En-tête invalide");return;}
            String key=h.substring(0,colon).toLowerCase(Locale.ROOT);
            if(headers.put(key,h.substring(colon+1).trim())!=null){error(out,400,"En-tête dupliqué");return;}
        }
        if(!host.equals(headers.get("host"))||
            (headers.containsKey("origin")&&!headers.get("origin").equals("http://"+host))){
            error(out,403,"Origine refusée");return;
        }
        if(headers.containsKey("transfer-encoding")){error(out,400,"Encodage refusé");return;}
        int length;
        try{length=Integer.parseInt(headers.getOrDefault("content-length","0"));}
        catch(NumberFormatException e){error(out,400,"Taille invalide");return;}
        if(length<0||length>65536){error(out,413,"Requête trop grande");return;}
        if("GET".equals(method)&&length==0&&!path.startsWith("/api/")){
            switch(path){
                case "/":asset(out,"index.html","text/html; charset=utf-8");return;
                case "/app.js":asset(out,"app.js","application/javascript; charset=utf-8");return;
                case "/style.css":asset(out,"style.css","text/css; charset=utf-8");return;
                case "/logo.png":
                    try(InputStream logo=context.getResources().openRawResource(R.drawable.studio_icon)){bytes(out,200,"image/png",readAll(logo,1024*1024));}
                    return;
                default:error(out,404,"Introuvable");return;
            }
        }
        String supplied=headers.getOrDefault("x-claude-token","");
        if(!MessageDigest.isEqual(token.getBytes(StandardCharsets.US_ASCII),supplied.getBytes(StandardCharsets.US_ASCII))){error(out,403,"Session refusée");return;}
        try{
            if("GET".equals(method)&&length==0&&path.equals("/api/output")){
                File file=bridge.output();
                if(file==null||!file.isFile()||file.length()<=0||file.length()>32L*1024*1024){error(out,404,"Création indisponible");return;}
                String type=file.getName().endsWith(".png")?"image/png":file.getName().endsWith(".mp4")?"video/mp4":file.getName().endsWith(".wav")?"audio/wav":null;
                if(type==null){error(out,404,"Format inconnu");return;}
                header(out,200,type,file.length());
                try(InputStream stream=new BufferedInputStream(new FileInputStream(file))){
                    byte[] buf=new byte[65536];for(int n;(n=stream.read(buf))!=-1;)out.write(buf,0,n);
                }
                out.flush();return;
            }
            JSONObject body=new JSONObject();
            if("POST".equals(method)){
                if(!"application/json".equals(headers.get("content-type"))||length==0){error(out,400,"JSON requis");return;}
                byte[] data=new byte[length];int pos=0;
                while(pos<length){int n=in.read(data,pos,length-pos);if(n<0)throw new EOFException();pos+=n;}
                body=new JSONObject(new String(data,StandardCharsets.UTF_8));
            }else if(!"GET".equals(method)||length!=0){error(out,405,"Méthode refusée");return;}
            if(!("GET".equals(method)&&path.equals("/api/status"))&&
                !("POST".equals(method)&&(path.equals("/api/generate")||path.equals("/api/stop")||path.equals("/api/new")))){
                error(out,404,"Introuvable");return;
            }
            bytes(out,200,"application/json; charset=utf-8",bridge.handle(path,body).toString().getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){error(out,400,e.getMessage()==null?"Opération refusée":e.getMessage());}
    }
    private void asset(OutputStream out,String name,String type)throws IOException{
        try(InputStream in=context.getAssets().open("webui/"+name)){bytes(out,200,type,readAll(in,1024*1024));}
    }
    private static byte[] readAll(InputStream in,int max)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[8192];
        for(int n;(n=in.read(b))!=-1;){if(out.size()+n>max)throw new IOException("Fichier trop grand");out.write(b,0,n);}
        return out.toByteArray();
    }
    private static void header(OutputStream out,int status,String type,long length)throws IOException{
        String phrase=status==200?"OK":status==403?"Forbidden":status==404?"Not Found":status==405?"Method Not Allowed":status==413?"Payload Too Large":"Bad Request";
        String h="HTTP/1.1 "+status+" "+phrase+"\r\nContent-Type: "+type+"\r\nContent-Length: "+length+
            "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' blob:; media-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
    }
    private static void bytes(OutputStream out,int status,String type,byte[] b)throws IOException{
        header(out,status,type,b.length);out.write(b);out.flush();
    }
    private static void error(OutputStream out,int status,String message)throws Exception{
        bytes(out,status,"application/json; charset=utf-8",new JSONObject().put("error",message).toString().getBytes(StandardCharsets.UTF_8));
    }
    @Override public void close(){
        closed=true;try{server.close();}catch(IOException ignored){}
        Socket current=activeSocket;if(current!=null)try{current.close();}catch(IOException ignored){}
        executor.shutdownNow();
    }
}
