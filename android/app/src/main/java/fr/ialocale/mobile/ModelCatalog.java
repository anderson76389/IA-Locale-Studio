package fr.ialocale.mobile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

final class ModelCatalog {
    final String name;
    final String usage;
    final long bytes;
    final String repository;
    final String filename;
    private final String revision;
    private final String checksum;

    static final ModelCatalog[] MODELS = {
        new ModelCatalog("SmolLM2-135M-Instruct", "Découverte", 105454432L,
                "09816acd5d99df7be770d85ea30822623dab342c",
                "2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d"),
        new ModelCatalog("Qwen2.5-0.5B-Instruct", "Texte", 397808192L,
                "41ba88dbac95fed2528c92514c131d73eb5a174b",
                "6eb923e7d26e9cea28811e1a8e852009b21242fb157b26149d3b188f3a8c8653"),
        new ModelCatalog("Qwen2.5-Coder-1.5B-Instruct", "Code", 986048800L,
                "1af47f78b1f9b0c242fabe43f7a365d5a67f3207",
                "f530705d447660a4336c329981af164b471b60b974b1d808d57e8ec9fe23b239")
    };

    private ModelCatalog(String name, String usage, long bytes, String revision, String checksum) {
        this(name, usage, bytes, revision, checksum, "bartowski/" + name + "-GGUF", name + "-Q4_K_M.gguf");
    }

    ModelCatalog(String name, String usage, long bytes, String revision, String checksum, String repository, String filename) {
        this.repository = repository;
        this.filename = filename;
        this.name = name;
        this.usage = usage;
        this.bytes = bytes;
        this.revision = revision;
        this.checksum = checksum;
    }

    String label() {
        return name + " · " + (bytes >> 20) + " Mio";
    }

    File partial(File files) {
        if (!checksum.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Empreinte invalide");
        return new File(files, "models/" + checksum + ".part");
    }

    File install(File files, BooleanSupplier cancelled, BooleanSupplier paused, IntConsumer progress) throws IOException {
        URL url = new URL("https://huggingface.co/" + repository + "/resolve/" + revision + "/" + filename);
        return transfer(files, (HttpURLConnection) url.openConnection(), cancelled, paused, progress);
    }

    File transfer(File files, HttpURLConnection connection, BooleanSupplier cancelled,
                  BooleanSupplier paused, IntConsumer progress) throws IOException {
        File part = partial(files);
        File directory = part.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Dossier inaccessible");
        long count = part.length();
        try {
            if (count > bytes || bytes < 24) {
                Files.deleteIfExists(part.toPath());
                throw new IOException("Taille du modèle incorrecte");
            }
            if (count < bytes) {
                if (files.getUsableSpace() - 16777216L < bytes - count) throw new IOException("Stockage insuffisant");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (count > 0) connection.setRequestProperty("Range", "bytes=" + count + "-");
                int code = connection.getResponseCode();
                if (code == 200) {
                    if (files.getUsableSpace() - 16777216L < bytes) throw new IOException("Stockage insuffisant");
                    count = 0;
                } else if (code != 206 || !("bytes " + count + "-" + (bytes - 1) + "/" + bytes)
                        .equals(connection.getHeaderField("Content-Range"))) {
                    throw new IOException("Réponse de reprise incorrecte · HTTP " + code);
                }
                byte[] buffer = new byte[131072];
                try (InputStream input = connection.getInputStream();
                     FileOutputStream out = new FileOutputStream(part, count > 0)) {
                    int previous = -1;
                    while (count < bytes) {
                        if (cancelled.getAsBoolean() || paused.getAsBoolean()) throw new IOException("Interrompu");
                        int n = input.read(buffer);
                        if (n < 0) throw new IOException("Transfert incomplet");
                        if (n > bytes - count) throw new IOException("Taille incorrecte");
                        out.write(buffer,0,n);
                        count += n;
                        int percent = (int)(99.0 * count / bytes);
                        if (percent != previous) progress.accept(previous = percent);
                    }
                    out.getFD().sync();
                }
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new FileInputStream(part)) {
                byte[] buffer = new byte[131072];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (cancelled.getAsBoolean() || paused.getAsBoolean()) throw new IOException("Interrompu");
                    digest.update(buffer,0,n);
                }
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) {
                hex.append(Character.forDigit((b & 255) >> 4,16));
                hex.append(Character.forDigit(b & 15,16));
            }
            try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(part))) {
                if (part.length() != bytes || in.readInt() != 0x47475546 || !checksum.contentEquals(hex)) {
                    Files.deleteIfExists(part.toPath());
                    throw new IOException("Fichier incomplet ou empreinte incorrecte");
                }
            }
            File[] candidates = directory.listFiles((dir,name)->name.endsWith(".gguf"));
            if (candidates != null) for (File existing : candidates) {
                if (existing.length() == bytes && ModelFiles.identical(existing,part,cancelled)) {
                    Files.delete(part.toPath());
                    return existing;
                }
            }
            if (cancelled.getAsBoolean() || paused.getAsBoolean()) throw new IOException("Interrompu");
            File dest = new File(directory,"modele-" + java.util.UUID.randomUUID() + ".gguf");
            Files.move(part.toPath(),dest.toPath());
            progress.accept(100);
            return dest;
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        } finally {
            connection.disconnect();
            if (cancelled.getAsBoolean() && !paused.getAsBoolean()) part.delete();
        }
    }
}
