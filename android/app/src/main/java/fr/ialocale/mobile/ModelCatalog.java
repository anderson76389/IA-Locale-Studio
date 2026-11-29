package fr.ialocale.mobile;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.DigestInputStream;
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

    File install(File files, BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        if (files.getUsableSpace() < bytes + 16 * 1048576L) throw new IOException("Stockage insuffisant");
        URL url = new URL("https://huggingface.co/" + repository + "/resolve/" + revision + "/" + filename);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            try (InputStream input = connection.getInputStream()) {
                return installVerified(input, new File(files, "models"), cancelled, progress);
            }
        } finally {
            connection.disconnect();
        }
    }

    File installVerified(InputStream input, File directory, BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        InputStream verified = new FilterInputStream(new DigestInputStream(input, digest)) {
            long count;
            int previous = -1;
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                int read = super.read(buffer, offset, length);
                if (read < 0) {
                    StringBuilder hex = new StringBuilder(64);
                    for (byte b : digest.digest()) {
                        hex.append(Character.forDigit((b & 255) >> 4, 16));
                        hex.append(Character.forDigit(b & 15, 16));
                    }
                    if (count != bytes || !checksum.contentEquals(hex)) throw new IOException("Fichier incomplet ou empreinte incorrecte");
                } else {
                    count += read;
                    if (count > bytes) throw new IOException("Taille du modèle incorrecte");
                    int percent = (int)(count * 100 / bytes);
                    if (percent != previous) {
                        previous = percent;
                        progress.accept(percent);
                    }
                }
                return read;
            }
        };
        return ModelFiles.copy(verified, directory, cancelled);
    }
}
