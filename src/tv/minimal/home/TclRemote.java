package tv.minimal.home;

// Measured on TCL C7L, T653T01 V627. Consumer HID usages in button order:
// 000c007d, 000c0037, 000c016e, 000c0161, 000c0053, 000c016f.
final class TclRemote {
    static final String[] BUTTONS={"4143","4100","4185","4164","4020","4186"};
    static boolean allowed(int k){return k==4143||k==4100||k==4185||k==4164||k==4020||k==4186;}
    static String buttonName(int k){
        switch(k){
            case 4143:return "Иви";case 4100:return "Okko";case 4185:return "PREMIER";
            case 4164:return "Wink";case 4020:return "TCL Channel";case 4186:return "ВК Видео";
            default:return "";
        }
    }
    static boolean match(int code,int scan,String device){
        return allowed(code)&&scan==240&&device!=null&&
                (device.equals("BT_RC813A_C9 Consumer Control")||device.equals("BT_RC813A_C9"));
    }
}
