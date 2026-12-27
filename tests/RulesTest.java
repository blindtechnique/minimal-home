package tv.minimal.home;
import java.util.*;
import org.json.*;
public class RulesTest{
 public static void main(String[] args)throws Exception{
    String bt="BT_RC813A_C9 Consumer Control";
    for(int r=0;r<=32;r++){
        int[] prev=ClockMotion.offset(0,r);
        for(int i=1;i<=20000;i++){
            int[] now=ClockMotion.offset(i,r);
            assert Math.abs(now[0])<=r&&Math.abs(now[1])<=r;
            assert Math.abs(now[0]-prev[0])+Math.abs(now[1]-prev[1])==(r==0?0:1);
            prev=now;
        }
    }
    System.out.println("OLED step tests passed");
    int count=0;
    for(int k=0;k<5000;k++) if(TclRemote.match(k,240,bt))count++;
    assert count==6;
    for(int k:new int[]{4143,4100,4185,4164,4020,4186}){
        assert TclRemote.match(k,240,bt);
        assert !TclRemote.match(k,240,"usb");
        assert !TclRemote.match(k,239,bt);
    }
    assert !Rules.newBoot(99,99)&&Rules.newBoot(100,99)&&!Rules.newBoot(99,-1);
    assert Rules.checkRemoteAfterUpdate(10,20,0,true);
    assert !Rules.checkRemoteAfterUpdate(10,10,0,true);
    assert !Rules.checkRemoteAfterUpdate(10,20,20,true);
    assert !Rules.checkRemoteAfterUpdate(10,20,0,false);
    assert Rules.history("a,b,c","b").equals("b,a,c");
    assert Rules.active("day",7)&&Rules.active("night",20)&&!Rules.active("night",19);
    assert Rules.next(3,Arrays.asList(1,3))==1&&Rules.next(3,Collections.emptyList())==-1;
    Set<String> installed=Collections.singleton("ar.tvplayer.tv");
    JSONObject cfg=StudioOptions.defaults();
    cfg.put("keys",new JSONObject().put("4143",new JSONArray().put("block").put("ar.tvplayer.tv").put("home")));
    cfg.put("blockAll",true).put("boot","last").put("wake","ar.tvplayer.tv");
    StudioOptions.ImageCheck check=(s,w,h)->{if(w!=1280||h!=720)throw new AssertionError();};
    cfg.put("album",new JSONArray().put(new JSONObject().put("period","day").put("src","example")));
    JSONObject saved=StudioOptions.clean(cfg,installed,check);
    assert saved.getBoolean("blockAll");
    assert saved.getJSONObject("keys").getJSONArray("4143").getString(1).equals("ar.tvplayer.tv");
    assert saved.getJSONArray("album").length()==1;
    cfg.put("zone","Europe/Berlin");
    assert StudioOptions.clean(cfg,installed,check).getString("zone").equals("Europe/Berlin");
    cfg.put("zone","Mars/Test");
    try{StudioOptions.clean(cfg,installed,check);throw new AssertionError();}catch(IllegalArgumentException correct){}
    cfg.put("zone","device");
    cfg.put("boot","unavailable");
    try{StudioOptions.clean(cfg,installed,check);throw new AssertionError();}catch(IllegalArgumentException correct){}
    System.out.println("Rules: 6 exact codes, device filtering, history, boot, albums, configuration OK");
 }
}
