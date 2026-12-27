package tv.minimal.home;

import android.graphics.*;
import android.graphics.drawable.*;
import java.io.ByteArrayOutputStream;
import java.util.*;
import org.json.*;
import static tv.minimal.home.MainActivity.*;

final class StudioController {
    private final MainActivity home;
    StudioController(MainActivity home){this.home=home;}

    private final android.util.LruCache<String,String> cache=new android.util.LruCache<String,String>(512*1024){
        protected int sizeOf(String key,String value){return 2*value.length()+32;}
    };
    int cachedBytes(){return cache.size();}
    void clear(){cache.evictAll();}

    String handle(StudioServer session,String route,String body)throws Exception{
        if(session!=home.studio || !session.active())throw new IllegalStateException();
        if(route.equals("/diagnostics"))return Diagnostics.read(home,session).toString();
        if(route.equals("/preview"))return preview(session,new JSONObject(body)).toString();
        JSONObject input=new JSONObject(body);
        JSONObject clean=null;
        Map<String,Drawable> banners=new LinkedHashMap<>();
        if(route.equals("/apply")){
            Set<String> installed=home.onUi(()->new HashSet<>(home.apps.keySet()));
            JSONObject config=input.getJSONObject("config");
            StudioOptions.require(config.toString().replace("\\/","/").getBytes("UTF-8").length<=2400000);
            clean=StudioOptions.clean(config,installed,MainActivity::checkImage);
            home.storeMedia(clean);
            home.decodeBanners(clean,banners);
        }
        final JSONObject cfg=clean;
        JSONObject snapshot=home.onUi(()->{
            if(home.studio!=session||!home.studio.active()||!home.visible||home.isDestroyed())throw new IllegalStateException();
            if(cfg!=null){
                if(input.getInt("revision")!=home.revision)throw new java.util.ConcurrentModificationException();
                home.applyStudio(cfg,banners);
            }
            if(home.pairing!=null){home.pairing.dismiss();home.pairing=null;}
            return home.snapshot();
        });
        home.expandMedia(snapshot.getJSONObject("config"));
        return snapshot.toString();
    }

    private JSONObject preview(StudioServer session,JSONObject request)throws Exception{
        String id=request.getString("id");
        int rev=request.getInt("revision");
        // Copy only drawable state on the main thread. Never mutate the displayed drawable.
        Object source=home.onUi(()->{
            if(home.studio!=session||home.revision!=rev)throw new ConcurrentModificationException();
            if(id.isEmpty()){
                Drawable wall=(home.aOnTop?home.wallA:home.wallB).getDrawable();
                return wall instanceof BitmapDrawable?((BitmapDrawable)wall).getBitmap():null;
            }
            AppEntry e=home.apps.get(id);
            if(e==null)throw new IllegalArgumentException();
            String cached=cache.get(id);
            if(cached!=null)return cached;
            Drawable icon=e.banner!=null?e.banner:e.icon;
            if(icon==null||icon.getConstantState()==null)return null;
            Drawable copy=icon.getConstantState().newDrawable(home.getResources()).mutate();
            if(e.banner!=null)copy.setBounds(0,0,160,90);else copy.setBounds(46,11,114,79);
            return copy;
        });
        String value="";
        if(source instanceof String)value=(String)source;
        else if(source!=null){
            Bitmap bmp;
            if(source instanceof Bitmap)bmp=Bitmap.createScaledBitmap((Bitmap)source,768,432,true);
            else{
                bmp=Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888);
                Canvas canvas=new Canvas(bmp);canvas.drawColor(0xff223533);
                ((Drawable)source).draw(canvas);
            }
            try{
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG,78,bytes);
                value="data:image/jpeg;base64,"+android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
            }finally{if(bmp!=source)bmp.recycle();}
            final String result=value;
            if(!id.isEmpty())home.ui.post(()->{if(home.studio==session&&home.revision==rev)cache.put(id,result);});
        }
        return new JSONObject().put("img",value);
    }
}
