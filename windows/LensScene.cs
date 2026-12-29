using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Globalization;
namespace Suijing {
// A world-space calibration grid. Each marker is projected anew onto the
// camera plane before rasterization. No existing image is an input.
sealed class LensScene {
    readonly double yaw,cp,sp,cr,sr,f;
    readonly int w,h;
    const double R=Math.PI/180;
    static Color C(int hex){return Color.FromArgb(unchecked((int)0xff000000)|hex);}
    public LensScene(int width,int height,double fov,double az,double pitch,double roll){
        w=width;h=height;f=.5*h/Math.Tan(fov*.5*R);
        yaw=az;cp=Math.Cos(pitch*R);sp=Math.Sin(pitch*R);
        cr=Math.Cos(roll*R);sr=Math.Sin(roll*R);
    }
    bool Ray(double a,double b,out PointF p){
        double x=Math.Sin((a-yaw)*R),y=Math.Tan(b*R),z=Math.Cos((a-yaw)*R);
        double t=cp*z+sp*y;
        if(t<.025){p=PointF.Empty;return false;}
        double v=cp*y-sp*z;
        p=new PointF((float)(.5*w+f*(cr*x+sr*v)/t),(float)(.5*h+f*(-sr*x+cr*v)/t));return true;
    }
    public static void Paint(Graphics g,int w,int h,float degrees,float yaw,float pitch,float roll){
        var scene=new LensScene(w,h,degrees,yaw,pitch,roll);
        scene.Draw(g,degrees);
    }
    void Draw(Graphics g,float deg){
        g.SmoothingMode=SmoothingMode.AntiAlias;
        g.TextRenderingHint=TextRenderingHint.AntiAliasGridFit;
        float s=h/720f;
        using(var sky=new LinearGradientBrush(new Rectangle(0,0,w,h),C(0x102934),C(0x081817),90))
            g.FillRectangle(sky,0,0,w,h);
        using(var grid=new Pen(C(0x224148),1.1f*s))
        using(var axis=new Pen(C(0x508685),1.4f*s))
        using(var brush=new SolidBrush(C(0xCFF1E8)))
        using(var lime=new SolidBrush(C(0xC5FA74)))
        using(var center=new SolidBrush(C(0x0B262C)))
        using(var ticks=new Pen(C(0x93B4AD),1.4f*s))
        using(var target=new Pen(C(0xC5FA74),2.5f*s))
        using(var letters=new Font("Segoe UI",16*s,FontStyle.Bold,GraphicsUnit.Pixel))
        using(var signed=new Font("Segoe UI",Math.Max(10,13*s),FontStyle.Bold,GraphicsUnit.Pixel))
        using(var align=new StringFormat{Alignment=StringAlignment.Center,LineAlignment=StringAlignment.Center}){
            int start=(int)Math.Floor(yaw/5)*5-180;
            PointF p,q;
            for(int a=start;a<start+360;a+=5){
                if(Ray(a,0,out p)&&Math.Abs(p.X-w*.5)>w*.7&&Math.Abs(cp)>.95)continue;
                for(int b=-85;b<=85;b+=5){
                    if(!Ray(a,b,out p))continue;
                    if(a%15==0&&b<85&&Ray(a,b+5,out q))g.DrawLine(grid,p,q);
                    if(Ray(a+5,b,out q))g.DrawLine(b==0?axis:grid,p,q);
                }
            }
            for(int a=start;a<start+360;a++){
                if(!Ray(a,0,out p)||!Ray(a,a%5==0?.9:.34,out q))continue;
                if(p.X<0||p.X>w||p.Y<0||p.Y>h)continue;
                g.DrawLine(ticks,p,q);
                if(a%5==0&&Ray(a,2.35,out q)&&Math.Abs((float)(f*R*5))>37*s){
                    int value=((a+540)%360)-180;
                    g.DrawString(value+"°",signed,brush,q.X,q.Y,align);
                }
                if(a%15==0&&Ray(a,-2.7,out q)){
                    float r=(float)Math.Max(4*s,Math.Min(h*.12,f*Math.Tan(1.05*R)));
                    g.FillEllipse(center,q.X-r,q.Y-r,r*2,r*2);
                    g.DrawEllipse(target,q.X-r,q.Y-r,r*2,r*2);
                    float d=r*.26f;
                    g.FillEllipse(lime,q.X-d,q.Y-d,d*2,d*2);
                }
            }
            // Paired markers at ±3 degrees are independent of the 2D reticle.
            for(int k=-1;k<=1;k+=2){
                if(Ray(k*3,-1.3,out p)&&Ray(k*3,-.1,out q))g.DrawLine(target,p,q);
            }
            float x0=w/2f,y0=h/2f;
            g.DrawLine(Pens.White,x0-s*6,y0,x0+s*6,y0);g.DrawLine(Pens.White,x0,y0-s*6,x0,y0+s*6);
            g.DrawString("S U I J I N G    /    T E S T",signed,brush,x0,h*.287f,align);
            g.DrawString(String.Format(CultureInfo.InvariantCulture,"FOV   {0:0.0}°",deg),letters,lime,x0,h*.34f,align);
        }
    }
}
}
