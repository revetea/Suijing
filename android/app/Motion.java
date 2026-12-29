package cn.suijing.lens;
import android.content.Context;
import android.hardware.*;

final class Motion implements SensorEventListener {
    final SensorManager sm;
    final Sensor sensor;
    final float[] R=new float[9];
    LensLink link;
    boolean ready;
    long time;
    double yaw,pitch,fx,fy;
    float sensitivity=1f;
    Motion(Context c){
        sm=(SensorManager)c.getSystemService(Context.SENSOR_SERVICE);
        Sensor v=sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if(v==null)v=sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if(v==null)v=sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        sensor=v;
    }
    boolean start(LensLink l){
        stop();link=l;ready=false;l.optics.rebase();
        if(sensor==null)return false;
        try{return sm.registerListener(this,sensor,10000);}
        catch(RuntimeException unavailable){link=null;return false;}
    }
    void zero(){ready=false;fx=fy=0;}
    void stop(){sm.unregisterListener(this);link=null;zero();}
    public void onAccuracyChanged(Sensor s,int a){}
    public void onSensorChanged(SensorEvent e){
        if(link==null||!link.active)return;
        double dt=(e.timestamp-time)*1e-9;time=e.timestamp;
        if(e.sensor.getType()==Sensor.TYPE_GYROSCOPE){
            if(dt<=0||dt>.08)return;
            smooth(-e.values[1]*dt*57.29578,-e.values[0]*dt*57.29578,dt);
        }else{
            SensorManager.getRotationMatrixFromVector(R,e.values);
            if(link.localLens()){if(link.optics.live)link.optics.sample(R,e.timestamp);else link.optics.track(R);return;}
            double y=Math.toDegrees(Math.atan2(-R[2],-R[5]));
            double p=Math.toDegrees(Math.asin(Math.max(-1f,Math.min(1f,R[8]))));
            if(Math.abs(p)>84){zero();return;}
            if(ready&&dt>0&&dt<.12){
                double dx=(y-yaw+540)%360-180,dy=p-pitch;
                if(Math.abs(dx)<20&&Math.abs(dy)<20)smooth(dx,dy,dt);
            }
            yaw=y;pitch=p;ready=true;
        }
    }
    void smooth(double x,double y,double dt){
        double alpha=1-Math.exp(-dt/.026);
        fx+=x;fy+=y;double ox=fx*alpha,oy=fy*alpha;fx-=ox;fy-=oy;
        if(Math.abs(ox)+Math.abs(oy)<dt*.16)return;
        link.move((float)(ox*sensitivity),(float)(oy*sensitivity));
    }
}
