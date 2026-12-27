package tv.minimal.home;

import java.net.*;
import java.util.*;
import java.nio.file.*;
import org.json.*;

public class Loopback {
    static JSONObject current;
    static int revision;
    static synchronized String request(String path,String json)throws Exception{
        JSONObject req=new JSONObject(json);
        if(path.equals("/preview"))return "{\"img\":\"\"}";
        if(path.equals("/diagnostics"))return "{\"CPU\":\"Тестовый замер\"}";
        if(path.equals("/apply")){
            if(req.getInt("revision")!=revision)throw new ConcurrentModificationException();
            current=StudioOptions.clean(req.getJSONObject("config"),Collections.singleton("ar.tvplayer.tv"),
                (v,w,h)->StudioOptions.require(v.startsWith("data:image/jpeg;base64,")));
            revision++;
        }
        return new JSONObject().put("config",current).put("revision",revision).put("model","Тест")
            .put("diag",new JSONObject()).put("apps",new JSONObject().put("ar.tvplayer.tv",new JSONObject().put("name","TiviMate"))).toString();
    }
    public static void main(String[] args)throws Exception{
        current=StudioOptions.defaults();
        current.getJSONArray("dock").put("ar.tvplayer.tv");
        StudioServer server=new StudioServer(InetAddress.getByName("127.0.0.1"),0,Files.readAllBytes(Paths.get("assets/index.html")),Loopback::request);
        server.start();
        System.out.println(server.host+" "+server.pin);
        System.in.read();
        server.close();
    }
}
