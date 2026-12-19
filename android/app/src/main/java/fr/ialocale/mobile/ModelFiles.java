package fr.ialocale.mobile;
import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.function.BooleanSupplier;
final class ModelFiles {
    static boolean standalone(String name) {
        String lower=name.toLowerCase(java.util.Locale.ROOT);
        return !lower.contains("mmproj") && !lower.matches(".*-\\d{5}-of-\\d{5}\\.gguf");
    }

    static File copy(InputStream input, File dir, BooleanSupplier cancelled, long expected,
                     java.util.function.IntConsumer progress) throws IOException {
        try (DataInputStream in = new DataInputStream(input)) {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Dossier inaccessible");
            if (expected > 0 && expected > dir.getUsableSpace() - 16777216L)
                throw new IOException("Stockage insuffisant pour copier ce modèle.");
            byte[] header = new byte[24];
            try { in.readFully(header); }
            catch (EOFException e) { throw new IOException("Fichier GGUF incomplet"); }
            java.nio.ByteBuffer fields = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if (fields.getInt() != 0x46554747) throw new IOException("Fichier GGUF requis");
            int version = fields.getInt();
            if ((version != 2 && version != 3) || fields.getLong() <= 0)
                throw new IOException("Choisissez un GGUF v2 ou v3 contenant les poids du modèle.");
            File part = File.createTempFile("model-", ".part", dir);
            File dest = new File(dir, "modele-" + UUID.randomUUID() + ".gguf");
            try {
                try (FileOutputStream out = new FileOutputStream(part)) {
                    out.write(header);
                    byte[] buf = new byte[128*1024];
                    int n, previous = -1;
                    long total = header.length;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelled.getAsBoolean()) throw new IOException("Import annulé");
                        total += n;
                        if (expected > 0 && total > expected) throw new IOException("Taille du fichier incorrecte");
                        out.write(buf,0,n);
                        if (expected > 0) {
                            int percent = (int)(99.0 * total / expected);
                            if (previous != percent) progress.accept(previous = percent);
                        }
                    }
                    if (total == header.length || (expected > 0 && total != expected))
                        throw new IOException("Fichier GGUF incomplet");
                    out.getFD().sync();
                }
                if (cancelled.getAsBoolean()) throw new IOException("Import annulé");
                File[] candidates=dir.listFiles((folder,name)->name.endsWith(".gguf"));
                if(candidates!=null)for(File existing:candidates){
                    if(existing.length()==part.length() && identical(existing,part,cancelled))return existing;
                }
                Files.move(part.toPath(),dest.toPath()); return dest;
            } finally {part.delete();}
        }
    }
    static boolean identical(File a,File b,BooleanSupplier cancelled) throws IOException {
        try(InputStream left=new BufferedInputStream(new FileInputStream(a));InputStream right=new BufferedInputStream(new FileInputStream(b))){
            byte[] x=new byte[65536],y=new byte[65536];
            while(true){
                if(cancelled.getAsBoolean())throw new IOException("Import annulé");
                int n=left.read(x),m=right.read(y);
                if(n!=m)return false;
                if(n<0)return true;
                for(int i=0;i<n;i++)if(x[i]!=y[i])return false;
            }
        }
    }
}
