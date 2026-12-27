package tv.minimal.home;

import org.json.*;
import java.util.Locale;
import java.security.MessageDigest;

final class Release {
    static final String REPO = "blindtechnique/minimal-home";
    static final String API = "https://api.github.com/repos/"+REPO+"/releases/latest";
    final String version, url, digest, notes;
    final int size;

    static String numeric(String s) {
        if (!s.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))
            throw new IllegalArgumentException("Invalid version");
        return s;
    }

    Release(String json) throws Exception {
        JSONObject r = new JSONObject(json);
        String tag = r.getString("tag_name");
        if (!tag.startsWith("v") || r.getBoolean("draft") || r.getBoolean("prerelease"))
            throw new IllegalArgumentException("Unstable release");
        String text=r.optString("body","").trim();
        notes=text.length()>650?text.substring(0,650)+"…":text;
        version = numeric(tag.substring(1));
        url = "https://github.com/"+REPO+"/releases/download/"+tag+"/MinimalHome.apk";
        JSONArray assets = r.getJSONArray("assets");
        for (int i=0; i<assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if (!url.equals(a.optString("browser_download_url"))) continue;
            digest = a.getString("digest");
            long bytes = a.getLong("size");
            if (bytes<=0 || bytes>8*1024*1024 || !digest.matches("sha256:[a-f0-9]{64}"))
                throw new IllegalArgumentException("Invalid asset");
            size = (int)bytes;
            return;
        }
        throw new IllegalArgumentException("Missing APK");
    }

    boolean newer(String installed) {
        String[] parts = version.split("\\.");
        String[] local = numeric(installed).split("\\.");
        for(int i=0;i<3;i++) {
            int diff = Integer.parseInt(parts[i])-Integer.parseInt(local[i]);
            if(diff!=0) return diff>0;
        }
        return false;
    }

    boolean matches(byte[] bytes) throws Exception {
        if(bytes.length!=size) return false;
        StringBuilder hash = new StringBuilder("sha256:");
        for(byte b: MessageDigest.getInstance("SHA-256").digest(bytes))
            hash.append(String.format(Locale.ROOT,"%02x",b&255));
        return digest.equals(hash.toString());
    }
}
