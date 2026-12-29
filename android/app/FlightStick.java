package cn.suijing.lens;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

// The left thumb owns this stick. A second finger remains available to lift
// or zoom. Moving the thumb close to center produces no camera drift.
final class FlightStick extends View {
    private final LensLink link;
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
    private int finger=-1;
    private float x,y;
    FlightStick(Context context,LensLink l){
        super(context);link=l;
        setContentDescription("无人机平移摇杆，向上推前进，松开悬停");
    }
    private float radius(){return Math.min(getWidth(),getHeight())*.49f;}
    private void move(float px,float py){
        float span=radius()*.65f;if(span<=0)return;
        float dx=(px-getWidth()*.5f)/span,dy=(py-getHeight()*.5f)/span;
        float r=(float)Math.hypot(dx,dy),limit=Math.max(1,r);
        x=dx/limit;y=dy/limit;
        float m=Math.min(r,1f);
        float gain=m<=.075f?0:(m-.075f)/(.925f*m);
        link.stick(x*gain,-y*gain);invalidate();
    }
    private void release(){
        if(finger<0)return;
        finger=-1;x=y=0;link.stick(0,0);invalidate();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            if(!link.canFly())return false;
            finger=e.getPointerId(0);move(e.getX(),e.getY());
        }else if(action==MotionEvent.ACTION_MOVE){
            int i=e.findPointerIndex(finger);
            if(i>=0)move(e.getX(i),e.getY(i));else release();
        }else if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_UP||
                (action==MotionEvent.ACTION_POINTER_UP&&e.getPointerId(e.getActionIndex())==finger))release();
        return true;
    }
    @Override protected void onVisibilityChanged(View changed,int visibility){
        super.onVisibilityChanged(changed,visibility);
        if(visibility!=VISIBLE&&link!=null)release();
    }
    @Override protected void onDetachedFromWindow(){release();super.onDetachedFromWindow();}
    @Override protected void onDraw(Canvas canvas){
        float cx=getWidth()*.5f,cy=getHeight()*.5f,r=radius();
        canvas.save();canvas.translate(cx,cy);
        brush.setStyle(Paint.Style.FILL);brush.setColor(0x9220252a);canvas.drawCircle(0,0,r,brush);
        brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(r*.021f);
        brush.setColor(0x8affffff);canvas.drawCircle(0,0,r*.96f,brush);
        brush.setStrokeCap(Paint.Cap.ROUND);brush.setStrokeWidth(r*.045f);
        for(int k=0;k<4;k++){
            brush.setColor(k==0?0xffc5fa74:0xc8ffffff);
            canvas.drawLine(-r*.09f,-r*.74f,0,-r*.83f,brush);
            canvas.drawLine(r*.09f,-r*.74f,0,-r*.83f,brush);
            canvas.rotate(90);
        }
        float a=x*r*.65f,b=y*r*.65f;
        brush.setColor(0x95c5fa74);brush.setStrokeWidth(r*.09f);canvas.drawLine(0,0,a,b,brush);
        brush.setStyle(Paint.Style.FILL);brush.setColor(finger<0?0xeef5f7f4:0xffc5fa74);
        canvas.drawCircle(a,b,r*.28f,brush);canvas.restore();
    }
}
