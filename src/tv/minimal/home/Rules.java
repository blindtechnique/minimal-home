package tv.minimal.home;

import java.util.*;

final class Rules {
    static String history(String prev,String id){
        List<String> list=new ArrayList<>(Arrays.asList(prev.split(",")));
        list.remove("");list.remove(id);list.add(0,id);
        return String.join(",",list.subList(0,Math.min(list.size(),8)));
    }
    static String target(String action,String recent,Set<String> installed){
        String id="last".equals(action)?recent:action;
        return installed.contains(id)?id:"";
    }
    static boolean checkRemoteAfterUpdate(long installed,long updated,long checked,boolean assigned){
        return assigned && updated>installed && updated>checked;
    }
    static boolean newBoot(int now,int last){return now>=0&&last>=0&&now!=last;}
    static boolean active(String period,int hour){
        boolean day=hour>=7&&hour<20;
        return period.equals("all")||period.equals(day?"day":"night");
    }
    static int next(int current,List<Integer> choices){
        return choices.isEmpty()?-1:choices.get((choices.indexOf(current)+1)%choices.size());
    }
}
