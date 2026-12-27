package tv.minimal.home;

import org.json.*;
import java.util.*;

final class StudioOptions {
    static JSONObject defaults() throws Exception {
        return new JSONObject("{\"theme\":\"panorama\",\"size\":102,\"glass\":45,\"accent\":\"#a1f4d0\",\"clock\":86,\"caption\":true,\"forecast\":true,\"motion\":false,\"credits\":true,\"period\":90,\"weather\":30,\"city\":\"Москва\",\"lat\":55.7558,\"lon\":37.6173,\"photo\":\"\",\"labels\":{},\"icons\":{},\"dock\":[],\"source\":\"auto\",\"dim\":80}");
    }
    static void require(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid preference");}
    static String label(Object o,int max){
        require(o instanceof String);
        String t=((String)o).trim();
        require(!t.isEmpty()&&t.length()<=max&&!t.matches("(?s).*\\p{Cntrl}.*"));
        return t;
    }
    interface ImageCheck { void check(String data,int width,int height) throws Exception; }
    static JSONObject clean(JSONObject raw,Set<String> installed,ImageCheck check)throws Exception{
        JSONObject out=defaults();
        for(String k:new String[]{"caption","forecast","motion","credits"}){
            require(raw.get(k) instanceof Boolean);out.put(k,raw.getBoolean(k));
        }
        for(String k:new String[]{"size","glass","clock","period","weather","dim","lat","lon"}){
            require(raw.get(k) instanceof Number);
            double v=raw.getDouble(k);
            if(k.equals("lat")||k.equals("lon")){require(Math.abs(v)<=(k.equals("lat")?90:180));out.put(k,v);}
            else {require(v==(int)v);out.put(k,(int)v);}
        }
        require(out.getInt("size")>=76&&out.getInt("size")<=124);
        require(out.getInt("clock")>=54&&out.getInt("clock")<=100);
        for(String k:new String[]{"glass","dim"})require(out.getInt(k)>=0&&out.getInt(k)<=100);
        require(Arrays.asList(30,60,90,180,300,600,1800).contains(out.getInt("period")));
        require(Arrays.asList(15,30,60).contains(out.getInt("weather")));
        require(Arrays.asList("panorama","glass","compact").contains(raw.getString("theme")));
        String zone=raw.optString("zone","device");
        require(zone.equals("device")||zone.equals("city")||java.time.ZoneId.getAvailableZoneIds().contains(zone));
        out.put("zone",zone);
        require(Arrays.asList("auto","met","open").contains(raw.getString("source")));
        require(raw.getString("accent").matches("#[0-9a-fA-F]{6}"));
        for(String k:new String[]{"theme","accent","source"})out.put(k,raw.getString(k));
        out.put("city",label(raw.get("city"),40));
        String photo=raw.getString("photo");
        if(!photo.isEmpty())check.check(photo,1920,1080);
        out.put("photo",photo);
        Set<String> seen=new HashSet<>();
        JSONArray dock=raw.getJSONArray("dock");
        require(dock.length()<=40);
        for(int i=0;i<dock.length();i++){
            String pkg=dock.getString(i);
            require(installed.contains(pkg)&&seen.add(pkg));out.getJSONArray("dock").put(pkg);
        }
        for(String k:new String[]{"icons","labels"}){
            JSONObject items=raw.getJSONObject(k);
            Iterator<String> keys=items.keys();
            while(keys.hasNext()){
                String pkg=keys.next();require(installed.contains(pkg));
                if(k.equals("icons")){check.check(items.getString(pkg),320,180);out.getJSONObject(k).put(pkg,items.getString(pkg));}
                else out.getJSONObject(k).put(pkg,label(items.get(pkg),36));
            }
        }
        more(out,raw,installed,check);
        return out;
    }
    static void more(JSONObject out, JSONObject raw,Set<String> installed,ImageCheck check)throws Exception{
        String corner=raw.optString("floatCorner","tr"),color=raw.optString("floatColor","#ffffff");
        require(Arrays.asList("tl","tr","bl","br").contains(corner)&&color.matches("#[0-9a-fA-F]{6}"));
        out.put("floatCorner",corner).put("floatColor",color);
        for(String k:new String[]{"floatOn","floatSeconds"}){
            require(!raw.has(k)||raw.get(k) instanceof Boolean);out.put(k,raw.optBoolean(k,false));
        }
        String[] params={"floatX","floatY","floatSize","floatAlpha","floatBg","floatRadius","floatStep","floatShadow"};
        int[] initial={48,32,32,72,0,8,1,87},min={0,0,16,10,0,0,1,0},max={640,360,80,100,100,32,15,100};
        for(int i=0;i<params.length;i++){
            int v=raw.optInt(params[i],initial[i]);
            require(v>=min[i]&&v<=max[i]&&(!raw.has(params[i])||raw.get(params[i]) instanceof Number&&raw.getDouble(params[i])==v));
            out.put(params[i],v);
        }
        for(String k:new String[]{"boot","wake"}){
            String target=raw.optString(k,"");
            require(target.isEmpty()||target.equals("last")||installed.contains(target));
            out.put(k,target);
        }
        for(String k:new String[]{"blockAll","adaptive","recent","horizontal","onlyStars","showClock","animateFocus","useAlbum"}){
            require(!raw.has(k)||raw.get(k) instanceof Boolean);
            out.put(k,raw.optBoolean(k,k.equals("recent")||k.equals("showClock")||k.equals("animateFocus")));
        }
        JSONArray hidden=raw.optJSONArray("hidden"), filtered=new JSONArray();
        Set<String> seen=new HashSet<>();
        if(hidden!=null)for(int i=0;i<hidden.length();i++){
            String id=hidden.getString(i);
            if(installed.contains(id)&&seen.add(id))filtered.put(id);
        }
        out.put("hidden",filtered);
        JSONArray album=raw.optJSONArray("album");
        JSONArray clean=new JSONArray();
        if(album!=null){
            require(album.length()<=12);
            for(int i=0;i<album.length();i++){
                JSONObject img=album.getJSONObject(i);
                String photo=img.getString("src"),period=img.getString("period");
                require(Arrays.asList("all","day","night").contains(period));
                check.check(photo,1280,720);
                clean.put(new JSONObject().put("src",photo).put("period",period).put("star",img.optBoolean("star")).put("skip",img.optBoolean("skip")));
            }
        }
        out.put("album",clean);
        JSONObject keys=new JSONObject();
        JSONObject input=raw.optJSONObject("keys");
        for(String k:TclRemote.BUTTONS){
            JSONArray item=input==null?null:input.optJSONArray(k);
            JSONArray actions=new JSONArray();
            for(int i=0;i<3;i++){
                String action=item==null?"":item.optString(i,"");
                require(action.isEmpty()||"block".equals(action)||"home".equals(action)||installed.contains(action));
                actions.put(action);
            }
            if(actions.getString(0).isEmpty())require(actions.getString(1).isEmpty()&&actions.getString(2).isEmpty());
            keys.put(k,actions);
        }
        out.put("keys",keys);
    }
}
