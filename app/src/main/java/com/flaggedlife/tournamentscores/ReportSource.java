package com.flaggedlife.tournamentscores;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class ReportSource {
    static final int LIMIT = 256 * 1024;
    record Entry(String key, String revision, Uri uri, String path) {}

    static String read(InputStream input, int max) throws IOException {
        if (input == null) throw new IOException("File unavailable");
        try (input; var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) != -1;) {
                if (bytes.size() + n > max) throw new IOException("File is too large");
                bytes.write(buffer, 0, n);
            }
            return bytes.toString(StandardCharsets.UTF_8.name());
        }
    }

    static List<Entry> folder(Context context, Uri tree) throws IOException {
        var result = new ArrayList<Entry>();
        var resolver = context.getContentResolver();
        var children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (var cursor = resolver.query(children, new String[]{"document_id","_display_name","last_modified","_size"}, null,null,null)) {
            if (cursor == null) throw new IOException("Report folder unavailable");
            while (cursor.moveToNext()) {
                String name = cursor.getString(1);
                if (name != null && name.toLowerCase(Locale.ROOT).endsWith(".json") && cursor.getLong(3) <= LIMIT) {
                    String id = cursor.getString(0);
                    result.add(new Entry(id, cursor.getLong(2)+":"+cursor.getLong(3),
                        DocumentsContract.buildDocumentUriUsingTree(tree,id), null));
                }
            }
        }
        return result;
    }

    static List<Entry> dropbox(String token, String folder) throws Exception {
        var files = new ArrayList<Entry>();
        JSONObject body = new JSONObject().put("path", folder).put("recursive", false);
        String action = "list_folder";
        while (true) {
            JSONObject page = new JSONObject(request("https://api.dropboxapi.com/2/files/"+action, token, body.toString(), false, 4*1024*1024));
            JSONArray entries = page.getJSONArray("entries");
            for (int i=0;i<entries.length();i++) {
                JSONObject file = entries.getJSONObject(i);
                if (file.optString(".tag").equals("file") && file.optString("name").toLowerCase(Locale.ROOT).endsWith(".json") &&
                    file.optLong("size") <= LIMIT) {
                    files.add(new Entry(file.getString("id"),file.getString("rev"),null,file.getString("path_lower")));
                }
            }
            if (!page.optBoolean("has_more")) return files;
            action = "list_folder/continue";
            body = new JSONObject().put("cursor",page.getString("cursor"));
        }
    }

    static String open(Context context, Entry file, String token) throws Exception {
        if (file.uri() != null) return read(context.getContentResolver().openInputStream(file.uri()), LIMIT);
        return request("https://content.dropboxapi.com/2/files/download", token,
            new JSONObject().put("path", file.path()).toString(), true, LIMIT);
    }

    private static String request(String url,String token,String argument,boolean download,int max) throws IOException {
        var conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Authorization","Bearer "+token);
            if (download) conn.setRequestProperty("Dropbox-API-Arg", argument);
            else {
                conn.setRequestProperty("Content-Type","application/json");
                conn.setDoOutput(true);
                try (var output=conn.getOutputStream()) {output.write(argument.getBytes(StandardCharsets.UTF_8));}
            }
            int status=conn.getResponseCode();
            if (status!=200) throw new IOException("Dropbox returned HTTP "+status);
            return read(conn.getInputStream(),max);
        } finally {conn.disconnect();}
    }
}
