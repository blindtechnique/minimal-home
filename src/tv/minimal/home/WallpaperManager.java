package tv.minimal.home;

import java.io.*;
import android.graphics.*;
import java.util.*;
import org.json.*;
import static tv.minimal.home.MainActivity.*;

final class WallpaperManager {
    private final MainActivity home;
    WallpaperManager(MainActivity home){this.home=home;}

    boolean refreshPending;
    final Runnable refreshTick=this::refreshWallsIfStale;
    final List<String> wallFiles = new ArrayList<>();
    int wallIdx = -1;

    int albumIndex=-1;
    private String previousWall="";
    File wallDir() {
        File d = new File(home.getFilesDir(), "walls");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    void loadCachedWalls() {
        wallFiles.clear();
        File[] files = wallDir().listFiles();
        if (files == null) return;
        for (File f : files) if (f.getName().endsWith(".jpg")) wallFiles.add(f.getName());
        Collections.shuffle(wallFiles);
    }

    final Runnable wallTick = new Runnable() {
        @Override
        public void run() {
            if(home.options.optString("photo").isEmpty())showNextWall();
            home.ui.postDelayed(this, home.wallDelay());
        }
    };

    void showNextWall() {
        if (!home.visible) return;
        final int version=home.wallEpoch;
        int lastAlbum=albumIndex;
        final String custom=home.options.optString("photo").isEmpty()?albumPhoto():home.options.optString("photo");
        if(lastAlbum>=0&&custom.isEmpty())refreshWallsIfStale();
        if(!custom.isEmpty()){
            home.io.execute(()->{
                if(!home.visible||version!=home.wallEpoch)return;
                BitmapFactory.Options opts=new BitmapFactory.Options();
                opts.inPreferredConfig=Bitmap.Config.RGB_565;
                Bitmap b=BitmapFactory.decodeFile(new File(home.getFilesDir(),custom).getPath(),opts);
                if(b!=null)home.ui.post(()->{if(home.visible&&version==home.wallEpoch)home.crossfade(b,"");});
            });
            return;
        }
        if(wallFiles.isEmpty())return;
        wallIdx = (wallIdx + 1) % wallFiles.size();
        if(wallFiles.size()>1&&wallFiles.get(wallIdx).equals(previousWall))wallIdx=(wallIdx+1)%wallFiles.size();
        final String name = wallFiles.get(wallIdx);
        previousWall=name;
        final int w = home.getResources().getDisplayMetrics().widthPixels;
        home.io.execute(() -> {
            if (!home.visible) return;
            File f = new File(wallDir(), name);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= w) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            o.inPreferredConfig=Bitmap.Config.RGB_565;
            if (!home.visible) return;
            final Bitmap bmp = BitmapFactory.decodeFile(f.getPath(), o);
            if (bmp == null) {
                f.delete();
                return;
            }
            final String credit = home.prefs.getString("credit_" + name, "");
            home.ui.post(() -> { if (home.visible && version==home.wallEpoch) home.crossfade(bmp, credit); });
        });
    }

    void refreshWallsIfStale() {
        if (!home.visible || refreshPending || !home.options.optString("photo").isEmpty()) return;
        home.ui.removeCallbacks(refreshTick);
        if(home.options.optBoolean("useAlbum")&&albumIndex>=0)return;
        long age = System.currentTimeMillis() - home.prefs.getLong("walls_fetched", 0);
        if (age >= 0 && age < WALL_REFRESH_MS && !wallFiles.isEmpty()) {
            home.ui.postDelayed(refreshTick, WALL_REFRESH_MS - age);
            return;
        }
        refreshPending = true;
        final int epoch = home.wallEpoch;
        home.downloads.execute(() -> {
            boolean complete = true;
            Set<String> seen = new HashSet<>();
            for (int idx : new int[]{0, 7}) {
                if (!home.visible || epoch != home.wallEpoch) { complete = false; break; }
                try {
                    JSONObject j = new JSONObject(new String(home.download(
                            "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&mkt=ru-RU&idx=" + idx, epoch), "UTF-8"));
                    JSONArray imgs = j.getJSONArray("images");
                    for (int i = 0; i < imgs.length(); i++) {
                        if (!home.visible || epoch != home.wallEpoch) { complete = false; break; }
                        JSONObject im = imgs.getJSONObject(i);
                        String base = im.getString("urlbase");
                        String credit = im.optString("copyright", "");
                        if (!seen.add(base) || NOT_NATURE.matcher(credit).find()) continue;
                        String name = base.replaceAll("[^A-Za-z0-9_]", "_") + ".jpg";
                        File f = new File(wallDir(), name);
                        if (!f.exists()) {
                            byte[] data = home.download("https://www.bing.com" + base + "_1920x1080.jpg",epoch);
                            if (!home.visible || epoch != home.wallEpoch) { complete = false; break; }
                            BitmapFactory.Options bounds = new BitmapFactory.Options();
                            bounds.inJustDecodeBounds = true;
                            BitmapFactory.decodeByteArray(data,0,data.length,bounds);
                            if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 4096 ||
                                    bounds.outHeight > 2160) { complete = false; continue; }
                            File tmp = new File(wallDir(), name + ".part");
                            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                                fo.write(data);
                            }
                            if (!tmp.renameTo(f)) { tmp.delete(); complete = false; continue; }
                        }
                        home.prefs.edit().putString("credit_" + name, credit).apply();
                    }
                } catch (Exception ignored) {
                    complete = false;
                }
            }
            trimWalls();
            final boolean success = complete;
            home.ui.post(() -> {
                refreshPending = false;
                if (epoch != home.wallEpoch) { if (home.visible) refreshWallsIfStale(); return; }
                if (success) home.prefs.edit().putLong("walls_fetched", System.currentTimeMillis()).apply();
                if (!home.visible) return;
                loadCachedWalls();
                if (home.wallA.getDrawable() == null && home.wallB.getDrawable() == null) showNextWall();
                home.ui.postDelayed(refreshTick, success && !wallFiles.isEmpty() ? WALL_REFRESH_MS : 15 * 60_000L);
            });
        });
    }

    void trimWalls() {
        File[] files = wallDir().listFiles((d, n) -> n.endsWith(".jpg"));
        if (files == null || files.length <= MAX_WALLS) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - MAX_WALLS; i++) files[i].delete();
    }

    String albumPhoto(){
        if(!home.options.optBoolean("useAlbum"))return "";
        JSONArray list=home.options.optJSONArray("album");
        if(list==null)return "";
        List<Integer> choices=new ArrayList<>();
        int hour=java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        for(int i=0;i<list.length();i++){
            JSONObject row=list.optJSONObject(i);
            if(row==null||row.optBoolean("skip")||home.options.optBoolean("onlyStars")&&!row.optBoolean("star"))continue;
            if(Rules.active(row.optString("period","all"),hour)&&new File(home.getFilesDir(),row.optString("src")).isFile())choices.add(i);
        }
        albumIndex=Rules.next(albumIndex,choices);
        return albumIndex<0?"":list.optJSONObject(albumIndex).optString("src");
    }
}
