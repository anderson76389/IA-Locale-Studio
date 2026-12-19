package fr.ialocale.mobile;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

final class HubSearch {
    private static String json(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("https://huggingface.co/api/models" + path).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] block = new byte[8192];
                int n;
                while ((n = in.read(block)) != -1) {
                    if (out.size() + n > 4 * 1024 * 1024) throw new IOException("Catalogue trop volumineux");
                    out.write(block, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    static String[] repositories(String term) throws Exception {
        JSONArray results = new JSONArray(json("?filter=gguf&limit=25&sort=downloads&search=" + Uri.encode(term)));
        ArrayList<String> ids = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            String id = results.getJSONObject(i).optString("id");
            if (id.matches("[A-Za-z0-9_-][A-Za-z0-9._-]*/[A-Za-z0-9_-][A-Za-z0-9._-]*")) ids.add(id);
        }
        return ids.toArray(new String[0]);
    }

    static ModelCatalog[] files(String repository) throws Exception {
        JSONObject details = new JSONObject(json("/" + repository + "?blobs=true"));
        String revision = details.getString("sha");
        if (!revision.matches("[0-9a-f]{40}")) throw new IOException("Révision du dépôt invalide");
        JSONArray files = details.getJSONArray("siblings");
        ArrayList<ModelCatalog> models = new ArrayList<>();
        for (int i = 0; i < files.length(); i++) {
            JSONObject item = files.getJSONObject(i);
            String path = item.getString("rfilename");
            String lower = path.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".gguf") || !ModelFiles.standalone(lower)) continue;
            JSONObject lfs = item.optJSONObject("lfs");
            if (lfs == null) continue;
            String digest = lfs.optString("sha256");
            long size = lfs.optLong("size");
            if (!digest.matches("[0-9a-f]{64}") || size < 24) continue;
            models.add(new ModelCatalog(path, "", size, revision, digest, repository, Uri.encode(path, "/")));
        }
        models.sort(java.util.Comparator.comparingLong(model -> model.bytes));
        return models.toArray(new ModelCatalog[0]);
    }
}
