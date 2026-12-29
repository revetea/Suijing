using System;
using System.Collections.Generic;

namespace Suijing {
// /health echoes "freecam" before the game's camera changes. The request,
// the server's pose and the switcher's actual observation are separate signals.
sealed class FlightStatus {
    public bool Fresh,Drone,Exterior,Calibrating,WorldPose,Exhausted;
    public double Fov;
    public string Target="",Desired="",Observed="",Stage="";
    public bool Matched {get{
        return Fresh&&WorldPose&&Exterior&&!Drone&&!Calibrating&&
            Target=="follow_low"&&Desired=="follow_low"&&Stage=="matched";
    }}
    static object Field(Dictionary<string,object> obj,string name){
        object v;return obj!=null&&obj.TryGetValue(name,out v)?v:null;
    }
    static string Str(Dictionary<string,object> obj,string name){
        return Field(obj,name) as string??"";
    }
    static double Number(object obj){
        return obj is int||obj is long||obj is double||obj is decimal?Convert.ToDouble(obj):-1;
    }
    public static FlightStatus Read(Dictionary<string,object> obj){
        var sw=Field(obj,"switcher") as Dictionary<string,object>;
        var view=Field(obj,"view") as Dictionary<string,object>;
        string observed=Str(view,"active_camera"),kind=Str(view,"active_camera_kind");
        double index=Number(Field(view,"active_camera_index"));
        bool fresh=object.Equals(Field(view,"fresh"),true);
        var state=new FlightStatus{
            Fresh=fresh,Target=Str(obj,"cameraTarget"),Desired=Str(sw,"desired"),
            Observed=observed,Stage=Str(sw,"state"),Fov=Number(Field(view,"angle"))
        };
        state.Drone=fresh&&(observed=="copter"||kind=="copter"||index==20);
        state.Exterior=fresh&&(index==0||(index<0&&(observed=="follow_low"||kind=="follow_low")))&&
            (Number(Field(sw,"observedIndex"))==0||Str(sw,"observed")=="follow_low"||Str(sw,"observedKind")=="follow_low");
        state.Calibrating=object.Equals(Field(view,"exterior_calibrated"),false);
        state.Exhausted=state.Stage=="exhausted";
        var offset=Field(view,"offset") as object[];
        state.WorldPose=Number(Field(view,"mode"))==1&&state.Fov>=10&&state.Fov<=120&&
            offset!=null&&offset.Length==3&&Number(offset[2])< -2;
        return state;
    }
}
}
