package fr.ialocale.mobile;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

public class ModelFilesTest {
    static void check(boolean b) { if(!b)throw new AssertionError(); }
    static void rejected(byte[] bytes,File dir,boolean cancel,long size) throws Exception {
        int before=dir.list().length;
        try {
            ModelFiles.copy(new ByteArrayInputStream(bytes),dir,()->cancel,size,p->{});
            throw new AssertionError("Fichier invalide accepté");
        } catch(IOException expected) { check(dir.list().length==before); }
    }
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("gguf-test").toFile();
        byte[] valid=new byte[300000];
        System.arraycopy(new byte[]{'G','G','U','F',3,0,0,0,1},0,valid,0,9);
        List<Integer> events=new ArrayList<>();
        File f=ModelFiles.copy(new ByteArrayInputStream(valid),dir,()->false,valid.length,events::add);
        check(Arrays.equals(valid,Files.readAllBytes(f.toPath())));
        check(events.size()==3 && events.get(0)>0 && events.get(2)==99);
        rejected(new byte[64],dir,false,64);
        rejected(Arrays.copyOf(valid,8),dir,false,-1);
        rejected(Arrays.copyOf(valid,24),dir,false,-1);
        rejected(valid,dir,true,-1);
        rejected(valid,dir,false,valid.length+1);
        rejected(valid,dir,false,valid.length-1);
        rejected(valid,dir,false,Long.MAX_VALUE);
        byte[] bad=valid.clone();
        bad[4]=1;
        rejected(bad,dir,false,-1);
        bad[4]=3;
        bad[8]=0;
        rejected(bad,dir,false,-1);
        File g=ModelFiles.copy(new ByteArrayInputStream(valid),dir,()->false,-1,p->{});
        check(f.equals(g)&&dir.list().length==1);
        check(ModelFiles.standalone("Qwen-Q4_K_M.GGUF"));
        check(!ModelFiles.standalone("mmproj-F16.gguf"));
        check(!ModelFiles.standalone("example-00001-of-00002.GGUF"));
        System.out.println("OK import GGUF, progression, taille, en-tête, stockage, annulation et doublons");
    }
}
