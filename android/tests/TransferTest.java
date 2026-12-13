package fr.ialocale.mobile;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TransferTest {
    static final byte[] data = new byte[300000];
    static final class Response extends HttpURLConnection {
        final int offset;
        Response(int start) throws Exception {super(new URL("https://example.invalid"));offset=start;}
        public void connect(){}
        public void disconnect(){}
        public boolean usingProxy(){return false;}
        public int getResponseCode(){return offset==0?200:206;}
        public String getHeaderField(String name){return "bytes "+offset+"-299999/300000";}
        public InputStream getInputStream(){return new ByteArrayInputStream(data,offset,data.length-offset);}
    }
    public static void main(String[] args) throws Exception {
        System.arraycopy(new byte[]{71,71,85,70},0,data,0,4);
        StringBuilder sha=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(data))sha.append(String.format("%02x",b));
        ModelCatalog entry=new ModelCatalog("test","",data.length,"test",sha.toString(),"local","test");
        File root=Files.createTempDirectory("transfer").toFile();
        File part=entry.partial(root);
        AtomicBoolean paused=new AtomicBoolean();
        try{
            entry.transfer(root,new Response(0),()->false,paused::get,p->paused.set(true));
            throw new AssertionError("pause");
        }catch(IOException expected){}
        int count=(int)part.length();
        if(count<=0||count>=data.length)throw new AssertionError("partial");
        try{
            entry.transfer(root,new Response(count+1),()->false,()->false,p->{});
            throw new AssertionError("offset");
        }catch(IOException expected){}
        Response resumed=new Response(count);
        File dest=entry.transfer(root,resumed,()->false,()->false,p->{});
        if(!("bytes="+count+"-").equals(resumed.getRequestProperty("Range"))||part.exists()||
           !Arrays.equals(data,Files.readAllBytes(dest.toPath())))throw new AssertionError("resume");
        Files.write(part.toPath(),new byte[200]);
        if(!dest.equals(entry.transfer(root,new Response(0),()->false,()->false,p->{})))throw new AssertionError("restart");
        data[20]=1;
        try{
            entry.transfer(root,new Response(0),()->false,()->false,p->{});
            throw new AssertionError("checksum");
        }catch(IOException expected){}
        if(part.exists())throw new AssertionError("corrupt");
        Files.write(part.toPath(),new byte[200]);
        try{
            entry.transfer(root,new Response(200),()->true,()->false,p->{});
            throw new AssertionError("cancel");
        }catch(IOException expected){}
        if(part.exists())throw new AssertionError("cancel cleanup");
        Files.delete(dest.toPath());Files.delete(part.getParentFile().toPath());Files.delete(root.toPath());
        System.out.println("PASS transfer pause, range, restart, duplicate, digest and cancellation");
    }
}
