package tv.minimal.home;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.widget.ImageView;
import java.lang.ref.WeakReference;
import java.util.*;
import static tv.minimal.home.MainActivity.AppEntry;

/** UI-owned cache. Only the source lookup and rasterization run off the main thread. */
final class TileArt {
    private final MainActivity home;
    private final LruCache<String,Bitmap> bitmaps=new LruCache<String,Bitmap>(1536*1024){
        @Override protected int sizeOf(String key,Bitmap bmp){return bmp.getAllocationByteCount();}
    };
    private final Map<String,List<WeakReference<ImageView>>> pending=new HashMap<>();
    private volatile int generation;

    TileArt(MainActivity home){this.home=home;}

    void clear(){
        generation++;
        pending.clear();
        bitmaps.evictAll();
    }

    void trim(){bitmaps.evictAll();}
    int bytes(){return bitmaps.size();}

    void bind(ImageView view,AppEntry entry){
        org.json.JSONObject icons=home.options.optJSONObject("icons");
        String custom=icons==null?"":icons.optString(entry.pkg);
        String key=entry.pkg+":"+custom;
        Bitmap cached=bitmaps.get(key);
        if(cached!=null){view.setImageBitmap(cached);return;}
        List<WeakReference<ImageView>> views=pending.get(key);
        if(views!=null){views.add(new WeakReference<>(view));return;}
        List<WeakReference<ImageView>> targets=new ArrayList<>();
        targets.add(new WeakReference<>(view));
        pending.put(key,targets);
        int epoch=generation;
        home.io.execute(()->{
            if(epoch!=generation)return;
            Bitmap image=null;
            try{
                if(!custom.isEmpty()){
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    opts.inPreferredConfig=Bitmap.Config.RGB_565;
                    image=BitmapFactory.decodeFile(home.media(custom).getPath(),opts);
                }
                if(image==null)image=render(entry,320,180);
            }catch(Exception ignored){/* A package may have disappeared while loading. */}
            Bitmap result=image;
            home.ui.post(()->{
                if(epoch!=generation||home.isDestroyed())return;
                pending.remove(key);
                if(result==null)return;
                bitmaps.put(key,result);
                for(WeakReference<ImageView> ref:targets){
                    ImageView dest=ref.get();
                    if(dest!=null)dest.setImageBitmap(result);
                }
            });
        });
    }

    Bitmap render(AppEntry entry,int width,int height)throws Exception{
        android.content.pm.PackageManager pm=home.getPackageManager();
        Drawable drawable=pm.getActivityBanner(entry.component);
        if(drawable==null)drawable=pm.getApplicationBanner(entry.pkg);
        boolean icon=drawable==null;
        if(icon)drawable=pm.getActivityIcon(entry.component);
        if(drawable==null)return null;
        drawable=drawable.mutate();
        boolean opaque=!icon&&drawable.getOpacity()==PixelFormat.OPAQUE;
        Bitmap image=Bitmap.createBitmap(width,height,opaque?Bitmap.Config.RGB_565:Bitmap.Config.ARGB_8888);
        int w=Math.max(1,drawable.getIntrinsicWidth()),h=Math.max(1,drawable.getIntrinsicHeight());
        float scale=icon?height*.62f/Math.max(w,h):Math.max(width/(float)w,height/(float)h);
        int dx=Math.round(w*scale/2),dy=Math.round(h*scale/2);
        drawable.setBounds(width/2-dx,height/2-dy,width/2+dx,height/2+dy);
        drawable.draw(new Canvas(image));
        return image;
    }
}
