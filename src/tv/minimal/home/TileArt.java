package tv.minimal.home;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.widget.ImageView;
import android.view.View;
import java.util.*;
import static tv.minimal.home.MainActivity.AppEntry;

/** UI-owned cache. Only the source lookup and rasterization run off the main thread. */
final class TileArt {
    private final MainActivity home;
    private final LruCache<String,Bitmap> bitmaps=new LruCache<String,Bitmap>(1536*1024){
        @Override protected int sizeOf(String key,Bitmap bmp){return bmp.getAllocationByteCount();}
    };
    // Only attached tiles can wait. A single decode at a time enters the shared executor.
    private final Map<ImageView,Request> waiting=new LinkedHashMap<>();
    private boolean busy;
    private volatile int generation;
    private final Runnable pump=this::next;

    TileArt(MainActivity home){this.home=home;}

    void clear(){
        generation++;
        home.ui.removeCallbacks(pump);
        waiting.clear();
        bitmaps.evictAll();
    }

    void cancelGrid(){
        Iterator<Request> it=waiting.values().iterator();
        while(it.hasNext())if(it.next().grid)it.remove();
    }

    void trim(){bitmaps.evictAll();}
    int bytes(){return bitmaps.size();}

    private final class Request implements View.OnAttachStateChangeListener {
        final AppEntry entry;
        final String key,custom;
        final boolean grid;
        final int epoch=generation;
        Request(AppEntry e,boolean inGrid){
            entry=e;
            grid=inGrid;
            org.json.JSONObject icons=home.options.optJSONObject("icons");
            custom=icons==null?"":icons.optString(e.pkg);
            key=e.pkg+":"+custom;
        }
        @Override public void onViewAttachedToWindow(View v){
            ImageView image=(ImageView)v;
            if(epoch!=generation||image.getDrawable()!=null)return;
            Bitmap cached=bitmaps.get(key);
            if(cached!=null){image.setImageBitmap(cached);return;}
            if(waiting.isEmpty()&&!busy)home.ui.post(pump);
            waiting.put(image,this);
        }
        @Override public void onViewDetachedFromWindow(View v){waiting.remove(v);}
    }

    void bind(ImageView view,AppEntry entry,boolean grid){
        view.addOnAttachStateChangeListener(new Request(entry,grid));
    }

    private void next(){
        if(busy||home.isDestroyed())return;
        Request first=null;
        for(Request request:waiting.values()){
            if(first==null)first=request;
            if(request.grid){first=request;break;}
        }
        if(first==null)return;
        busy=true;
        final Request job=first;
        home.io.execute(()->{
            AppEntry entry=job.entry;
            String custom=job.custom;
            Bitmap image=null;
            try{
                if(job.epoch==generation&&!custom.isEmpty()){
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    opts.inPreferredConfig=Bitmap.Config.RGB_565;
                    image=BitmapFactory.decodeFile(home.media(custom).getPath(),opts);
                }
                if(job.epoch==generation&&image==null)image=render(entry,320,180);
            }catch(Exception ignored){/* A package may have disappeared while loading. */}
            Bitmap result=image;
            home.ui.post(()->{
                busy=false;
                if(home.isDestroyed())return;
                if(job.epoch==generation){
                    boolean used=false;
                    for(Iterator<Map.Entry<ImageView,Request>> it=waiting.entrySet().iterator();it.hasNext();){
                        Map.Entry<ImageView,Request> item=it.next();
                        if(!job.key.equals(item.getValue().key))continue;
                        if(result!=null)item.getKey().setImageBitmap(result);
                        used=true;
                        it.remove();
                    }
                    if(used&&result!=null)bitmaps.put(job.key,result);
                }
                next();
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
