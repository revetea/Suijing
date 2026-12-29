using System;
namespace Suijing {
static class MobileRoutes {
    public static bool Valid(int mode){
        return mode>=0&&mode<=14&&mode!=2&&mode!=3&&mode!=9;
    }
    public static bool Engine(int mode){return mode==8||mode==11;}
    public static string Name(int mode){
        switch(mode){
            case 0:return "驾驶舱 · 鼠标";
            case 1:return "摄影 · 鼠标";
            case 4:return "摄影 · 方向键";
            case 5:return "独立取景";
            case 6:return "实时车内";
            case 7:return "双轴摄影";
            case 8:return "HorizonLens · 车内";
            case 10:return "原生无人机";
            case 11:return "随镜无人机 · HorizonLens";
            case 13:return "实时环视";
            case 14:return "游戏菜单遥控";
            default:return "仅取景";
        }
    }
}
// Navigation and photo toggle keys from the game profile. No automatic path through
// menus and no automatic Escape on selection.
sealed class MenuKeys {
    static readonly ushort[] codes={0x01,0x1c,0x14b,0x14d,0x148,0x150,0x149,0x151,0x0e,0x19};
    int held;
    public void Set(int mask){
        mask&=(1<<codes.Length)-1;
        if((mask&(mask-1))!=0)mask=0;
        for(int k=0;k<codes.Length;k++){
            int bit=1<<k;
            if(((mask^held)&bit)!=0&&WindowApi.KeyEvent(codes[k],(mask&bit)!=0))held^=bit;
        }
    }
}
}
