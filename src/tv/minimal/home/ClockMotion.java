package tv.minimal.home;

final class ClockMotion {
    // At every tick one axis moves by one logical pixel; turns never jump.
    static int[] offset(long ticks,int radius){
        if(radius<=0)return new int[]{0,0};
        int width=radius*2+1;
        int col=(int)(ticks%width);
        long row=ticks/width;
        int x=(row%2==0?col:width-1-col)-radius;
        int y=radius-Math.abs((int)(row%(radius*4))-radius*2);
        return new int[]{x,y};
    }
}
