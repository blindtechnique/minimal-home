package tv.minimal.home;

import java.nio.file.*;
import org.json.*;

public class ReleaseTest {
    static void reject(JSONObject r) throws Exception {
        try{new Release(r.toString());throw new AssertionError();}
        catch(IllegalArgumentException | JSONException expected){}
    }
    public static void main(String[] args) throws Exception {
        String tag="v2.3.10";
        JSONObject asset=new JSONObject().put("browser_download_url","https://github.com/"+Release.REPO+"/releases/download/"+tag+"/MinimalHome.apk")
            .put("size",3).put("digest","sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        JSONObject r=new JSONObject().put("tag_name",tag).put("draft",false).put("prerelease",false)
            .put("assets",new JSONArray().put(asset));
        Release rel=new Release(r.toString());
        assert rel.newer("2.3.9") && !rel.newer("2.3.10") && !rel.newer("2.4.0");
        assert rel.matches("abc".getBytes()) && !rel.matches("abd".getBytes()) && !rel.matches(new byte[0]);
        reject(r.put("draft",true));reject(r.put("draft",false).put("prerelease",true));
        reject(r.put("prerelease",false).put("tag_name","v2.3.10-rc"));
        r.put("tag_name",tag);asset.put("size",99999999);reject(r);
        asset.put("size",3).put("browser_download_url","https://example.com/a.apk");reject(r);
        if(args.length==2){
            Release live=new Release(new String(Files.readAllBytes(Paths.get(args[0])),"UTF-8"));
            assert live.matches(Files.readAllBytes(Paths.get(args[1])));
            System.out.println("Verified GitHub release "+live.version);
        }
        System.out.println("Release tests passed");
    }
}
