package cn.suijing.lens;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    static final int BG=0xff111519,PANEL=0xff20262b,MUTED=0xffa1adb6,WHITE=0xfff5f7f4,ACCENT=0xffc5fa74,RED=0xffff5842,GLASS=0xa8202429;
    float density;
    final Handler main=new Handler(Looper.getMainLooper());
    SharedPreferences prefs;
    Album album;
    Motion motion;
    EditText address;
    TextView hint,searchBtn;
    FrameLayout root;
    LinearLayout home;
    LinearLayout discovered;
    TextView stat,waitLabel,gyro,scale,photo,video,center,clock,pause;
    CaptureKey shutter;
    SurfaceView screen;
    volatile Camera current;
    volatile boolean movie;
    boolean follow,paused,shown;
    int screenW,screenH,discovery;
    float zoom=1f,pan;
    long recStart;
    volatile boolean resumed;
    int dp(float n){return Math.round(n*density);}
    GradientDrawable box(int color,float radius){GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(dp(radius));return b;}
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setIncludeFontPadding(false);t.setGravity(Gravity.CENTER_VERTICAL);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);return t;
    }
    TextView pill(String s,int fg,int bg,View.OnClickListener click){
        TextView t=text(s,14,fg,true);t.setBackground(box(bg,30));t.setGravity(Gravity.CENTER);t.setPadding(dp(14),0,dp(14),0);t.setOnClickListener(click);
        return t;
    }
    LinearLayout group(boolean horizontal){LinearLayout v=new LinearLayout(this);v.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    void add(LinearLayout row,View view,int width,int height,int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(width==0?0:width>0?dp(width):width,height>0?dp(height):height,width==0?1:0);
        if(row.getOrientation()==LinearLayout.VERTICAL)lp.topMargin=dp(gap);else lp.leftMargin=dp(gap);row.addView(view,lp);
    }
    void overlay(View v,int gravity,int w,int h,int side,int vertical){
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(w>0?dp(w):w,h>0?dp(h):h,gravity);
        lp.leftMargin=lp.rightMargin=dp(side);if((gravity&Gravity.VERTICAL_GRAVITY_MASK)==Gravity.TOP)lp.topMargin=dp(vertical);else lp.bottomMargin=dp(vertical);root.addView(v,lp);
    }
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        density=getResources().getDisplayMetrics().density;
        prefs=getSharedPreferences("suijing",MODE_PRIVATE);album=new Album(this);motion=new Motion(this);
        Window w=getWindow();w.setStatusBarColor(BG);w.setNavigationBarColor(BG);
        WindowManager.LayoutParams lp=w.getAttributes();lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;w.setAttributes(lp);
        DisplayMetricsCompat();
        connectPage(null);
    }
    void DisplayMetricsCompat(){
        Point p=new Point();getWindowManager().getDefaultDisplay().getRealSize(p);screenW=Math.min(p.x,p.y);screenH=Math.max(p.x,p.y);
    }
    void bars(boolean hide){
        int flags=View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if(hide)flags|=View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        if(hide)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus&&current!=null)bars(true);}
    void connectPage(String msg){
        if(isFinishing()||isDestroyed())return;
        bars(false);shown=false;motion.stop();
        ScrollView sc=new ScrollView(this);sc.setBackgroundColor(BG);sc.setFillViewport(true);
        home=group(false);home.setGravity(Gravity.TOP);home.setPadding(dp(26),dp(72),dp(26),dp(55));sc.addView(home);
        LinearLayout top=group(true);
        ImageView mark=new ImageView(this);mark.setImageResource(cn.suijing.lens.R.drawable.lens);
        add(top,mark,44,44,0);
        add(top,text("随镜",23,WHITE,true),0,44,10);add(home,top,-1,46,0);
        add(home,text("连接电脑",27,WHITE,true),-1,-2,32);
        add(home,text("同一网络下，在电脑上点「开始等待」",14,MUTED,false),-1,-2,10);
        discovered=group(false);add(home,discovered,-1,-2,12);
        LinearLayout fields=group(false);fields.setBackground(box(PANEL,23));fields.setPadding(dp(19),dp(18),dp(19),dp(21));add(home,fields,-1,-2,32);
        LinearLayout line=group(true);add(line,text("电脑 IP",13,MUTED,true),0,40,0);
        searchBtn=pill("搜索电脑",ACCENT,0xff303c38,v->find());add(line,searchBtn,-2,38,0);add(fields,line,-1,42,0);
        address=new EditText(this);address.setSingleLine();address.setTextColor(WHITE);address.setHintTextColor(0xff79848c);address.setHint("电脑局域网 IP");
        address.setTextSize(24);address.setText(prefs.getString("ip",""));address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        address.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);address.setOnEditorActionListener((v,a,e)->{connect();return true;});
        address.setBackgroundColor(Color.TRANSPARENT);address.setPadding(0,0,0,0);add(fields,address,-1,64,4);
        View line2=new View(this);line2.setBackgroundColor(0xff41484f);add(fields,line2,-1,1,0);
        TextView go=pill("连接",BG,ACCENT,v->connect());go.setTextSize(17);add(fields,go,-1,54,22);
        TextView usb=pill("USB 直连  ·  ADB",WHITE,0xff30383e,v->{address.setText("127.0.0.1");connect();});add(fields,usb,-1,46,12);
        hint=text(msg==null?"":msg,14,msg==null?MUTED:0xffffbc83,false);add(home,hint,-1,-2,14);
        add(home,text("照片与视频  ·  DCIM / Suijing",12,MUTED,false),-1,-2,16);
        home.setFocusableInTouchMode(true);home.requestFocus();setContentView(sc);
        find();
    }
    void find(){
        final int job=++discovery;searchBtn.setText("搜索中…");searchBtn.setEnabled(false);
        new Thread(()->{
            android.net.wifi.WifiManager.MulticastLock wifiLock=null;
            final Map<String,String> ips;
            try{
                try{
                    android.net.wifi.WifiManager wifi=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
                    wifiLock=wifi.createMulticastLock("suijing-local");wifiLock.acquire();
                }catch(Exception ignored){}
                ips=LensLink.find();
            }finally{if(wifiLock!=null&&wifiLock.isHeld())wifiLock.release();}
            main.post(()->{
                if(job!=discovery||current!=null||isDestroyed()||isFinishing())return;
                searchBtn.setText("搜索电脑");searchBtn.setEnabled(true);
                discovered.removeAllViews();
                if(ips.isEmpty()){if(hint.getCurrentTextColor()!=0xffffbc83)hint.setText("未找到电脑，可手动输入 IP");return;}
                for(final String ip:ips.keySet()){
                    TextView node=pill("●  "+ips.get(ip)+"     ·     "+ip+"   →",ACCENT,0xff233b32,v->{address.setText(ip);connect();});
                    node.setGravity(Gravity.CENTER_VERTICAL);node.setMaxLines(2);add(discovered,node,-1,57,8);
                }
                if(!address.hasFocus()&&address.length()==0)address.setText(ips.keySet().iterator().next());
                if(hint.getCurrentTextColor()!=0xffffbc83)hint.setText("");
            });
        },"sj-find").start();
    }
    void connect(){
        if(current!=null)return;
        String ip=address.getText().toString().trim();
        if(!LensLink.validIP(ip)){hint.setText("请输入局域网 IPv4 地址");return;}
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(address.getWindowToken(),0);
        discovery++;bars(true);pairPage("正在连接…","等待电脑响应",ip);
        Camera c=new Camera(ip);current=c;new Thread(c.link,"sj-frames").start();
    }
    void pairPage(String code,String tip,String ip){
        LinearLayout p=group(false);p.setGravity(Gravity.CENTER);p.setPadding(dp(26),dp(26),dp(26),dp(26));p.setBackgroundColor(BG);
        TextView logo=text("随镜    /    "+ip,16,WHITE,true);logo.setGravity(Gravity.CENTER);add(p,logo,-1,42,0);
        TextView pin=text(code,code.length()==6?49:32,ACCENT,true);pin.setGravity(Gravity.CENTER);pin.setLetterSpacing(.09f);add(p,pin,-1,95,12);
        TextView t=text(tip,15,MUTED,false);t.setGravity(Gravity.CENTER);t.setLineSpacing(dp(5),1);add(p,t,-1,-2,4);
        add(p,pill("取消连接",WHITE,PANEL,v->leave(null)),160,48,35);setContentView(p);
    }
    class Camera implements LensLink.Events {
        final LensLink link;
        final AtomicBoolean shoot=new AtomicBoolean();
        final BitmapFactory.Options opts=new BitmapFactory.Options();
        final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
        volatile SurfaceHolder holder;
        volatile boolean record,saving;
        volatile GamePcm takeSound;
        boolean soundOn=prefs.getBoolean("fh6-sound",true);
        boolean lastSupport;
        TextView soundButton;
        void updateSoundButton(){
            if(soundButton==null)return;
            boolean ok=link.audioCapable;
            soundButton.setVisibility(movie&&!record&&!clean&&link.selection!=14?View.VISIBLE:View.GONE);
            soundButton.setText(!ok?"需更新电脑":soundOn?"原声 · 开":"原声 · 关");
            soundButton.setTextColor(ok&&soundOn?ACCENT:WHITE);
            soundButton.setContentDescription(!ok?"游戏原声需要新版电脑端":soundOn?"关闭游戏原声":"开启游戏原声");
        }
        void stopRecording(){
            if(record)saving=true;
            record=false;link.endSound();
        }
        volatile boolean rendering;
        volatile int output=1440,recordFps=60;
        GpuView gpu;
        LinearLayout settings,header,modes,dock;
        View lensTools;
        TextView seat;
        int lastFlightHint=-1;
        Dialog panel;
        boolean clean,nativeKeys;
        int lastSerial=-1;
        TextView streamSize,source;
        Album.Film film;
        int last=-9,frames;
        long tick;
        int lensState=-1,lensTenths=-1;
        void drawLens(){
            if(!link.direct()||scale==null)return;
            DrivingLens l=link.lens;
            if(link.hub()){
                int m=link.selection;
                boolean available=l.state==9||l.state==12||l.ready();
                if(link.hl()&&shown&&l.state!=lastFlightHint){
                    lastFlightHint=l.state;
                    if(l.state==15)say("未确认车外机位。关闭镜头，切到近车尾视角后重试");
                    if(l.state==16)say("请先关闭镜头，退出 FH6 自带无人机后再起飞");
                    if(link.air()&&l.state==2&&!prefs.getBoolean("flight27",false)){
                        say("左摇杆平移，右侧升降。上下滑调视野，点归位回到车后");
                        prefs.edit().putBoolean("flight27",true).apply();
                    }
                }
                if(seat!=null){seat.setText(link.viewName()+" ▾");seat.setTextColor(WHITE);}
                center.setText(link.air()?"归位":"回正");
                if(dock!=null)dock.setVisibility(shown&&!clean&&!paused&&available&&(!link.drone||link.flying)?View.VISIBLE:View.GONE);
                pause.setText(link.drone?(link.flying?"放开":"接管"):(paused?"继续":"暂停"));
                pause.setTextColor(link.drone?(link.flying?0xffffbe8a:l.state==8&&shown?ACCENT:MUTED):paused?ACCENT:WHITE);
                if(!link.hl()){
                    String hint=l.state==11?"释放超时":!shown?"等待画面":l.state==7?"切换中…":paused?"已暂停":
                        link.drone?(link.arrowKeys?"方向键 ▾":"鼠标 ▾"):m==14?"返回取景":m==12?"镜头选择":m==5?"独立取景":"切换镜头";
                    scale.setText(hint);scale.setTextColor(l.state==11?0xffffb890:ACCENT);scale.setContentDescription(hint);
                    return;
                }
            }
            scale.setContentDescription("目标视野，点按复位");
            if(seat!=null){
                int profile=l.profile();
                boolean pending=l.state==1||(l.ready()&&l.confirmed!=0&&l.confirmed!=profile);
                boolean legacy=l.ready()&&l.confirmed==0;
                seat.setText(legacy?"旧版电脑":pending?"切换中…":link.air()?"随镜无人机 ▾":DrivingLens.seat(profile)+" ▾");
                seat.setTextColor(pending||legacy?0xffffc786:WHITE);
            }
            if(!l.ready()||paused||!shown){
                scale.setText(paused?"已放开镜头":!shown?"等待画面":l.label());
                scale.setTextColor(0xffffc786);
            }else{
                scale.setText(String.format(Locale.US,"%.1f°",l.target()));
                scale.setTextColor(ACCENT);
            }
        }
        Camera(String ip){link=new LensLink(ip,screenW,screenH,this);opts.inMutable=true;opts.inPreferredConfig=Bitmap.Config.ARGB_8888;}
        void ui(Runnable r){main.post(()->{if(current==this&&!isFinishing()&&!isDestroyed())r.run();});}
        public void pairing(LensLink l,String code,int mode){ui(()->pairPage(code,"数字一致后，在电脑上允许连接\n"+LensLink.MODES[mode]+"   ·   40 秒内有效",l.ip));}
        public void accepted(LensLink l){
            ui(()->{if(!l.ip.equals("127.0.0.1"))prefs.edit().putString("ip",l.ip).apply();cameraPage(this);});
            if(l.localLens()){rendering=true;gpu=new GpuView(MainActivity.this,this);new Thread(gpu,"sj-optics").start();}
        }
        void stopFilm(){
            if(film==null){saving=false;takeSound=null;return;}
            saving=true;record=false;link.endSound();
            boolean asked=takeSound!=null,ok=film.save(),audible=film.audioOK;
            film=null;takeSound=null;saving=false;
            main.post(()->{
                say(!ok?"视频未能保存，请检查存储空间":!asked?"视频已保存":audible?"已保存 · 含游戏原声":"视频已保存 · 未检测到完整原声");
                if(current==this)updateKeys();
            });
        }
        void draw(Bitmap bm){
            SurfaceHolder hd=holder;if(hd==null||!hd.getSurface().isValid())return;
            Canvas canvas=null;
            try{
                canvas=hd.lockCanvas();if(canvas==null)return;
                canvas.drawColor(Color.BLACK);
                if(bm!=null){
                    float z=Math.max(canvas.getWidth()/(float)bm.getWidth(),canvas.getHeight()/(float)bm.getHeight());
                    float x=(canvas.getWidth()-z*bm.getWidth())/2,y=(canvas.getHeight()-z*bm.getHeight())/2;
                    canvas.drawBitmap(bm,null,new RectF(x,y,canvas.getWidth()-x,canvas.getHeight()-y),paint);
                }
            }catch(Exception ignored){}finally{if(canvas!=null)try{hd.unlockCanvasAndPost(canvas);}catch(Exception ignored){}}
        }
        public void frame(LensLink l,int status,int id,byte[] buf,int n)throws Exception{
            if(current!=this)return;
            if(l.audioCapable!=lastSupport){lastSupport=l.audioCapable;ui(this::updateSoundButton);}
            if(status!=last){
                last=status;
                ui(()->{
                    shown=status==0;
                    waitLabel.setVisibility(shown?View.GONE:View.VISIBLE);
                    waitLabel.setText(status==1?"等待 FH6 回到前台":"没有读到画面\n请尝试无边框窗口");
                    motion.zero();shutter.setAlpha(shown?1f:.45f);
                    if(l.hub())drawLens();
                    if(!shown){stat.setText(l.viewName()+"   ·   已暂停");updateKeys();if(source!=null)source.setText("");}
                });
                    if(status!=0){
                        tick=0;frames=0;
                        if(gpu!=null)gpu.pause(id);else draw(null);
                        shoot.set(false);stopRecording();link.key(-1,false);
                    }else if(l.localLens())l.optics.zero();
            }
            if(l.direct()&&(l.lens.serial!=lastSerial||l.lens.state!=lensState||Math.round(l.lens.target()*10)!=lensTenths)){
                lastSerial=l.lens.serial;lensState=l.lens.state;lensTenths=Math.round(l.lens.target()*10);
                ui(this::drawLens);
            }
            if(!l.localLens()&&!record&&(film!=null||saving))stopFilm();
            if(status!=0)return;
            if(gpu!=null){gpu.accept(id,buf,n);updateStat(l);return;}
            if(opts.inBitmap==null){
                BitmapFactory.Options check=new BitmapFactory.Options();check.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(buf,0,n,check);
                if(check.outWidth<=0||check.outWidth>4096||check.outHeight!=l.frameHeight)throw new java.io.IOException();
            }
            Bitmap bitmap=BitmapFactory.decodeByteArray(buf,0,n,opts);if(bitmap==null)throw new java.io.IOException();
            opts.inBitmap=bitmap;
            draw(bitmap);
            if(shoot.getAndSet(false)){
                byte[] jpg=Arrays.copyOf(buf,n);
                new Thread(()->{try{album.photo(jpg);main.post(()->say("照片已保存至相册 / Suijing"));}catch(Exception ex){main.post(()->say("照片保存失败，请检查存储空间"));}},"sj-photo").start();
            }
            if(record){
                try{
                    if(film==null){
                        film=album.new Film(bitmap.getWidth(),bitmap.getHeight(),l.fps);
                        film.sound(takeSound,l.frameTick);
                    }
                    film.push(bitmap);
                }catch(Exception ex){
                    stopRecording();stopFilm();
                    ui(()->{say("录像编码中断，请试用 720 档");updateKeys();});
                }
            }
            updateStat(l);
        }
        void updateStat(LensLink l){
            long t=SystemClock.elapsedRealtime();frames++;
            if(t-tick>=1000){
                int rate=tick==0?0:(int)(frames*1000L/(t-tick));frames=0;tick=t;
                ui(()->{
                    stat.setText(l.viewName()+(rate==0?"":"   ·   "+rate+" FPS"));
                    if(streamSize!=null){
                        streamSize.setText(l.frameHeight==l.requestedHeight?"串流 "+label(l.frameHeight):"切换中…");
                        source.setText((l.mode==2||l.mode==9?"场景 ":"窗口 ")+l.sourceWidth+" × "+l.sourceHeight+"    /    "+(l.avc?"H.264":"JPEG"));
                    }
                });
            }
        }
        public void ended(LensLink l,String why){
            rendering=false;if(!l.localLens())stopFilm();ui(()->{if(panel!=null)panel.dismiss();current=null;connectPage(why);});
        }
    }
    void cameraPage(Camera c){
        DisplayMetricsCompat();bars(true);root=new FrameLayout(this);root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            DisplayCutout cut=insets.getDisplayCutout();
            if(cut!=null)v.setPadding(0,Math.max(0,cut.getSafeInsetTop()-dp(44)),0,Math.max(0,cut.getSafeInsetBottom()-dp(32)));
            return insets;
        });
        screen=new SurfaceView(this);
        if(c.link.localLens()){
            int width=Math.min(screenW,screenH*9/16);
            root.addView(screen,new FrameLayout.LayoutParams(width,width*16/9,Gravity.CENTER));
        }else overlay(screen,Gravity.CENTER,-1,-1,0,0);
        c.holder=screen.getHolder();
        waitLabel=text("正在准备画面…",17,WHITE,true);waitLabel.setGravity(Gravity.CENTER);waitLabel.setLineSpacing(dp(6),1);
        overlay(waitLabel,Gravity.CENTER,-1,120,20,0);
        LinearLayout top=group(true);
        c.header=top;
        TextView back=pill("退出",WHITE,GLASS,v->leave(null));add(top,back,-2,42,0);
        stat=text(c.link.viewName(),13,WHITE,true);stat.setSingleLine(true);stat.setShadowLayer(4,0,1,Color.BLACK);stat.setGravity(Gravity.CENTER);add(top,stat,0,42,4);
        TextView hide=pill("净屏",WHITE,GLASS,v->cleanScreen(c,true));
        hide.setContentDescription("隐藏选项，轻点画面恢复");add(top,hide,-2,42,4);
        gyro=pill("跟随",ACCENT,GLASS,v->{if(c.link.mode==3)return;follow=!follow;switchMotion();});add(top,gyro,-2,42,4);
        for(TextView b:new TextView[]{back,hide,gyro})b.setPadding(dp(11),0,dp(11),0);
        overlay(top,Gravity.TOP|Gravity.CENTER_HORIZONTAL,-1,46,14,48);
        clock=pill("",WHITE,0xd2bd372b,null);clock.setVisibility(View.GONE);overlay(clock,Gravity.TOP|Gravity.CENTER_HORIZONTAL,-2,34,0,102);
        if(c.link.localLens()){
            int[] target=VideoProfiles.recording(Math.max(720,c.link.frameHeight),Math.min(60,c.link.fps));
            c.output=target[0];c.recordFps=target[1];
            int compatible=VideoProfiles.stream(c.link.frameHeight,c.link.fps);
            if(compatible<c.link.frameHeight){
                c.link.requestedHeight=compatible;
                say("已按本机解码能力选择 "+label(compatible));
            }
            LinearLayout settings=c.settings=group(true);
            TextView streamSize=c.streamSize=pill("串流 "+label(c.link.frameHeight),ACCENT,GLASS,v->{
                if(c.record||c.link.frameHeight!=c.link.requestedHeight)return;
                String[] levels={"720p     1280 × 720","1080p     1920 × 1080","2K           2560 × 1440","4K           3840 × 2160"};
                new AlertDialog.Builder(this).setTitle("串流分辨率").setItems(levels,(dialog,index)->{
                    if(current!=c||c.record)return;
                    int h=VideoProfiles.HEIGHTS[index];
                    if(h==c.link.frameHeight)return;
                    c.link.requestedHeight=h;
                    c.streamSize.setText("切换中…");
                    say(c.link.sourceHeight>0&&c.link.sourceHeight<h?"游戏窗口只有 "+c.link.sourceHeight+"p，放大串流不会补出更多细节":"串流切至 "+label(h)+"，保存尺寸不变");
                }).show();
            });
            TextView size=pill("保存 "+label(c.output),WHITE,GLASS,null);
            TextView rate=pill(c.recordFps+" 帧",WHITE,GLASS,null);
            size.setOnClickListener(v->{
                if(c.record||c.saving)return;
                ArrayList<String> names=new ArrayList<>();
                ArrayList<int[]> profiles=new ArrayList<>();
                for(int h:VideoProfiles.HEIGHTS){
                    int[] best=VideoProfiles.recording(h,60);
                    if(best[0]!=h)continue;
                    profiles.add(best);names.add(label(h)+"     "+h+" × "+(h*16/9)+"    最高 "+best[1]+" 帧");
                }
                new AlertDialog.Builder(this).setTitle("录像尺寸").setItems(names.toArray(new String[0]),(d,index)->{
                    if(current!=c||c.record||c.saving)return;
                    int[] best=profiles.get(index);
                    c.output=best[0];
                    if(!VideoProfiles.available(true,c.output,c.recordFps))c.recordFps=best[1];
                    size.setText("保存 "+label(c.output));rate.setText(c.recordFps+" 帧");
                }).show();
            });
            rate.setOnClickListener(v->{
                if(c.record||c.saving)return;
                int[] choices=c.recordFps==60?new int[]{30,24}:c.recordFps==30?new int[]{60,24}:new int[]{60,30};
                for(int f:choices){
                    if(f==c.recordFps||!VideoProfiles.available(true,c.output,f))continue;
                    c.recordFps=f;rate.setText(f+" 帧");return;
                }
                say("当前尺寸仅支持 "+c.recordFps+" 帧");
            });
            for(TextView item:new TextView[]{streamSize,size,rate}){item.setTextSize(13);item.setPadding(dp(4),0,dp(4),0);item.setSingleLine(true);}
            add(settings,streamSize,0,38,0);add(settings,size,0,38,7);add(settings,rate,72,38,7);
            overlay(settings,Gravity.TOP|Gravity.CENTER_HORIZONTAL,-1,38,27,100);
            c.source=text("",12,WHITE,false);c.source.setGravity(Gravity.CENTER);c.source.setShadowLayer(5,0,1,Color.BLACK);
        }
        if(c.link.gameAudio()){
            LinearLayout audioRow=group(true);
            if(c.source!=null){c.source.setSingleLine(true);c.source.setTextSize(11);add(audioRow,c.source,0,32,0);}
            else audioRow.setGravity(Gravity.CENTER);
            c.soundButton=pill("",ACCENT,GLASS,v->{
                if(current!=c||c.record||c.saving)return;
                if(!c.link.audioCapable){say("原声需要新版电脑端");return;}
                c.soundOn=!c.soundOn;
                prefs.edit().putBoolean("fh6-sound",c.soundOn).apply();
                c.updateSoundButton();
            });
            c.soundButton.setTextSize(13);c.soundButton.setPadding(dp(4),0,dp(4),0);
            add(audioRow,c.soundButton,96,40,0);
            overlay(audioRow,Gravity.TOP|Gravity.CENTER_HORIZONTAL,-1,42,18,c.source==null?101:143);
        }else if(c.source!=null)overlay(c.source,Gravity.TOP|Gravity.CENTER_HORIZONTAL,-1,25,12,143);
        clock.bringToFront();
        zoom=1;pan=0;paused=false;movie=false;follow=c.link.mode!=3;
        LinearLayout bottom=group(false);bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        scale=pill(c.link.direct()?"等待镜头":"1.0×",ACCENT,GLASS,v->{
            if(c.link.drone){droneOptions(c);return;}
            if(c.link.hub()&&!c.link.hl()){if(c.link.selection==14)selectCamera(c,12,false);else modePanel(c);return;}
            if(c.link.direct()){
                if(!c.link.lens.ready()){
                    if(c.link.lens.state==15||c.link.lens.state==16||c.link.lens.state==4||c.link.lens.state==6)modePanel(c);
                    else say(c.link.lens.label()+"，请看随镜电脑端");return;
                }
                c.link.lens.reset();c.drawLens();
            }else setZoom(zoom<1.45f?1.5f:zoom<1.95f?2:1);
        });
        if(c.link.direct()){
            scale.setPadding(dp(5),0,dp(5),0);scale.setSingleLine(true);scale.setContentDescription("目标视野，点按恢复基准角度");
        }
        if(c.link.optics.live){
            final LensGeometry optics=c.link.optics;
            LinearLayout options=group(true);c.lensTools=options;
            String[] speedNames={"柔和","原速","慢速"};
            optics.response=Math.max(0,Math.min(2,prefs.getInt("speed13",0)));
            TextView pace=pill(speedNames[optics.response],WHITE,GLASS,v->{
                optics.response=(optics.response+1)%3;optics.rebase();
                ((TextView)v).setText(speedNames[optics.response]);
                prefs.edit().putInt("speed13",optics.response).apply();

            });
            boolean compact=screenW<dp(370);
            if(c.link.direct()){
                TextView type;
                if(c.link.hub())type=c.seat=pill("模式 ▾",WHITE,GLASS,v->modePanel(c));
                else type=pill("试拍",WHITE,GLASS,v->say("上下滑调视野，点角度复位"));
                type.setPadding(0,0,0,0);type.setSingleLine(true);type.setTextSize(compact?12:14);add(options,type,compact?92:105,38,0);
            }
            pace.setPadding(dp(3),0,dp(3),0);
            add(options,scale,c.link.direct()?(compact?96:112):82,38,compact?5:10);add(options,pace,compact?63:76,38,compact?5:10);
            add(bottom,options,-2,38,0);
        }else{c.lensTools=scale;add(bottom,scale,-2,38,0);}
        LinearLayout modes=c.modes=group(true);modes.setPadding(dp(4),dp(4),dp(4),dp(4));modes.setBackground(box(GLASS,25));
        photo=pill("照片",BG,WHITE,v->{if(!c.record){movie=false;updateKeys();}});
        video=pill("视频",WHITE,Color.TRANSPARENT,v->{movie=true;updateKeys();});
        add(modes,photo,74,36,0);add(modes,video,74,36,0);add(bottom,modes,-2,44,16);
        LinearLayout row=group(true);row.setGravity(Gravity.CENTER);
        center=pill("回正",WHITE,GLASS,v->{motion.zero();pan=0;setZoom(1);c.link.center();});
        pause=pill("暂停",WHITE,GLASS,v->{if(c.link.drone){flightAction(c);return;}paused=!paused;switchMotion();});
        shutter=new CaptureKey();shutter.setContentDescription("拍照或录像");shutter.setOnClickListener(v->capture());
        add(row,center,74,42,0);add(row,shutter,84,84,24);add(row,pause,74,42,24);add(bottom,row,-2,88,16);
        overlay(bottom,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,-1,-2,0,36);
        if(c.link.hub()){
            c.link.steer(prefs.getBoolean("droneKeys",true),prefs.getBoolean("droneFlip",false));
            c.link.zoomFlip=prefs.getBoolean("droneZoomFlip",false);
        }
        c.nativeKeys=prefs.getBoolean("nativeKeys27",false);
        if(c.link.hub()&&(c.link.drone||c.link.selection==1||c.link.selection==4))cameraControls(c);
        setContentView(root);gestures(c);switchMotion();updateKeys();
        if(c.link.hub()&&c.link.initial==8)main.post(()->modePanel(c));
        else if(c.link.hub())say("点左下模式名切换镜头和 HorizonLens");
        else if(c.link.direct()&&!prefs.getBoolean("taughtLens23",false)){
            say("上下滑调视野，点角度复位");prefs.edit().putBoolean("taughtLens23",true).apply();
        }
    }
    // Keep the SurfaceView and capture session intact when hiding the overlay.
    void cleanScreen(Camera c,boolean hide){
        if(current!=c||c.header==null)return;
        c.clean=hide;
        int visible=hide?View.INVISIBLE:View.VISIBLE;
        c.header.setVisibility(visible);
        if(c.lensTools!=null)c.lensTools.setVisibility(visible);
        if(c.dock!=null){c.dock.setVisibility(visible);c.link.key(-1,false);}
        if(c.link.direct())c.drawLens();
        center.setVisibility(visible);pause.setVisibility(visible);
        updateKeys();
        if(hide&&!prefs.getBoolean("cleanTip",false)){
            say("轻点画面恢复选项");
            prefs.edit().putBoolean("cleanTip",true).apply();
        }
    }
    boolean hit(View v,MotionEvent e){
        if(v==null||!v.isShown())return false;
        Rect rect=new Rect();
        return v.getGlobalVisibleRect(rect)&&rect.contains((int)e.getRawX(),(int)e.getRawY());
    }
    boolean restoreTap;
    float tapX,tapY;
    @Override public boolean dispatchTouchEvent(MotionEvent e){
        Camera c=current;
        int action=e.getActionMasked();
        if(c==null||!c.clean){restoreTap=false;return super.dispatchTouchEvent(e);}
        if(action==MotionEvent.ACTION_DOWN){
            tapX=e.getRawX();tapY=e.getRawY();
            restoreTap=!hit(c.modes,e)&&!hit(shutter,e);
        }
        if(e.getPointerCount()!=1||action==MotionEvent.ACTION_CANCEL||
            Math.hypot(e.getRawX()-tapX,e.getRawY()-tapY)>ViewConfiguration.get(this).getScaledTouchSlop())restoreTap=false;
        boolean restore=restoreTap&&action==MotionEvent.ACTION_UP&&e.getEventTime()-e.getDownTime()<380;
        boolean consumed=super.dispatchTouchEvent(e);
        if(restore){restoreTap=false;cleanScreen(c,false);return true;}
        return consumed||restoreTap;
    }
    // All fields are committed in one phone packet, including when recording.
    void choices(LinearLayout panel,String label,String[] names,int[] selection,int slot){
        TextView title=text(label,13,MUTED,true);
        add(panel,title,-1,24,14);
        LinearLayout row=group(true);add(panel,row,-1,44,5);
        TextView[] buttons=new TextView[names.length];
        for(int i=0;i<names.length;i++){
            final int k=i;
            TextView t=buttons[i]=pill(names[i],WHITE,0xff30383e,v->{
                selection[slot]=k;
                for(int j=0;j<buttons.length;j++){
                    buttons[j].setTextColor(k==j?BG:WHITE);
                    buttons[j].setBackground(box(k==j?ACCENT:0xff30383e,14));
                }
            });
            t.setSingleLine(true);t.setPadding(dp(3),0,dp(3),0);
            boolean active=i==selection[slot];
            t.setTextColor(active?BG:WHITE);t.setBackground(box(active?ACCENT:0xff30383e,14));
            add(row,t,0,44,i==0?0:6);
        }
    }
    void selectCamera(Camera c,int pick,boolean consent){
        if(current!=c||!c.link.hub())return;
        c.link.key(-1,false);
        if(c.dock!=null){root.removeView(c.dock);c.dock=null;}
        c.lastFlightHint=-1;
        c.link.nativeFast=false;
        c.link.select(pick,consent);
        paused=false;motion.zero();stat.setText(c.link.viewName());
        if(pick==10||pick==11||pick==14||pick==1||pick==4)cameraControls(c);
        switchMotion();updateKeys();c.drawLens();
        if(pick==10)say("游戏无人机就绪后点「接管」");
        if(pick==14)say("Esc 打开菜单，摄影 P 切换游戏摄影模式");
    }
    void askEngine(Camera c,int pick){
        if(c.link.hl()&&c.link.approved){
            int state=c.link.lens.state;
            if(state==11){say("镜头释放超时，请退出随镜并重启游戏");return;}
            if(state==3||state==4||state==6||state==15||state==16){
                say("请先点「关闭并释放」，再重新开启");return;
            }
            selectCamera(c,pick,true);return;
        }
        new AlertDialog.Builder(this).setTitle(pick==11?"随镜无人机起飞":"开启 HorizonLens？")
            .setMessage((pick==11?"从驾驶场景起飞，自动切到车外。\n":"")+"请先退出游戏原生无人机或摄影模式，在单人离线驾驶中停车。\n\n第三方镜头组件会在 FH6 中加载，可能造成封号、游戏崩溃，离线也有风险。关闭会请求释放镜头，完全卸载可能需要退出游戏。")
            .setNegativeButton("取消",null)
            .setPositiveButton("已停车，同意开启",(dlg,n)->{
                if(current!=c||!shown){say("请先回到 FH6 画面");return;}
                selectCamera(c,pick,true);
            }).show();
    }
    void menuRow(Camera c,Dialog dialog,LinearLayout p,int a,int b){
        LinearLayout row=group(true);add(p,row,-1,45,8);
        for(int pick:new int[]{a,b}){
            boolean active=c.link.selection==pick;
            String name=pick==11?"随镜无人机":pick==8?"车内变焦":pick==10?"原生无人机":pick==6?"实时车内":pick==13?"环视":pick==7?"双轴摄影":pick==5?"独立取景":LensLink.MODES[pick];
            TextView t=pill(name,active?BG:WHITE,active?ACCENT:0xff313940,v->{
                dialog.dismiss();
                if(pick==8||pick==11){askEngine(c,pick);return;}
                if(pick==1||pick==4||pick==7||pick==0||pick==6||pick==13){
                    boolean photo=pick==1||pick==4||pick==7;
                    new AlertDialog.Builder(this).setTitle(name)
                        .setMessage(photo?"请先进入游戏摄影模式。此模式使用游戏键鼠操作。":"请先返回单人驾驶画面。跟随时会使用鼠标右键转向。")
                        .setNegativeButton("取消",null).setPositiveButton("切换",(d,i)->selectCamera(c,pick,false)).show();
                }else selectCamera(c,pick,false);
            });
            t.setSingleLine(true);t.setPadding(dp(3),0,dp(3),0);add(row,t,0,45,pick==a?0:8);
        }
    }
    void modePanel(Camera c){
        if(current!=c||!c.link.hub()||c.panel!=null)return;
        c.link.key(-1,false);
        Dialog dialog=c.panel=new Dialog(this);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout p=group(false);p.setGravity(Gravity.TOP);p.setPadding(dp(19),dp(18),dp(19),dp(20));
        LinearLayout head=group(true);add(p,head,-1,40,0);
        add(head,text("切换镜头",21,WHITE,true),0,40,0);
        add(head,pill("完成",ACCENT,0xff30383e,v->dialog.dismiss()),78,38,0);
        LinearLayout bar=group(true);add(p,bar,-1,40,16);
        add(bar,text("HorizonLens · 推荐",16,WHITE,true),0,40,0);
        boolean on=c.link.hl();
        TextView power=pill(on?"关闭并释放":"开启",on?0xffffc294:ACCENT,on?0xff48352d:0xff2b3c31,v->{
            dialog.dismiss();
            if(on)selectCamera(c,12,false);else askEngine(c,11);
        });
        power.setContentDescription(on?"关闭 HorizonLens 并释放镜头":"开启 HorizonLens 随镜无人机");
        add(bar,power,-2,38,0);
        menuRow(c,dialog,p,8,11);
        add(p,text("车内变焦拍座舱，随镜无人机从车外起飞。",13,WHITE,false),-1,-2,9);
        TextView note=text("从驾驶画面起飞 · 单人离线也有封号和崩溃风险",12,0xffffc291,false);
        add(p,note,-1,-2,8);
        if(on){
            add(p,pill("镜头设置   ·   机位 / 防抖 / 水平",ACCENT,0xff30383e,v->{
                dialog.dismiss();main.post(()->lensPanel(c));
            }),-1,42,10);
        }
        add(p,text("游戏原生",14,MUTED,true),-1,23,16);
        menuRow(c,dialog,p,10,14);menuRow(c,dialog,p,12,5);
        menuRow(c,dialog,p,6,13);menuRow(c,dialog,p,0,7);menuRow(c,dialog,p,1,4);
        add(p,text("选原生模式会关闭 HorizonLens",12,MUTED,false),-1,-2,12);
        ScrollView sc=new ScrollView(this);sc.addView(p);
        dialog.setContentView(sc);dialog.setOnDismissListener(d->{if(c.panel==dialog)c.panel=null;});
        Window win=dialog.getWindow();win.setBackgroundDrawable(box(PANEL,24));win.setDimAmount(.46f);
        dialog.show();win.setLayout(Math.min(dp(398),screenW-dp(24)),Math.min(dp(on?662:606),screenH-dp(94)));
    }
    void flightAction(Camera c){
        if(current!=c||!c.link.drone)return;
        if(c.link.flying){
            c.link.arm(false);motion.zero();c.drawLens();return;
        }
        if(!shown||c.link.lens.state!=8){
            say(c.link.lens.state==5?"请更新电脑端":c.link.lens.state==11?"请停止随镜并重启游戏":!shown?"请切回游戏无人机画面":"请等待驾驶位释放");return;
        }
        new AlertDialog.Builder(this).setTitle("接管无人机")
            .setMessage("请先在 FH6 内进入无人机模式。接管后转动手机控制视角，可用摇杆或按键移动。原生镜头的变焦取决于游戏键位。退出无人机前先点「放开」。")
            .setNegativeButton("仅取景",null).setPositiveButton("已进入，接管",(d,w)->{
                if(current!=c||!shown||!c.link.drone||c.link.lens.state!=8)return;
                motion.zero();c.link.arm(true);c.drawLens();
            }).show();
    }
    void droneOptions(Camera c){
        if(current!=c||!c.link.drone)return;
        String[] items={(c.link.arrowKeys?"✓  ":"")+"方向键转向",(!c.link.arrowKeys?"✓  ":"")+"鼠标转向",
            c.link.verticalFlip?"恢复俯仰方向":"反转俯仰方向",c.link.zoomFlip?"恢复变焦方向":"反转变焦方向","随镜无人机 · 真实变焦","切换镜头 / HorizonLens",c.nativeKeys?"改用飞行摇杆":"改用按键面板（含 Z / C）"};
        new AlertDialog.Builder(this).setTitle("原生无人机").setItems(items,(dlg,i)->{
            if(current!=c||!c.link.drone)return;
            if(i==6){
                c.link.key(-1,false);c.link.nativeFast=false;
                c.nativeKeys=!c.nativeKeys;prefs.edit().putBoolean("nativeKeys27",c.nativeKeys).apply();
                if(c.dock!=null)root.removeView(c.dock);
                cameraControls(c);c.drawLens();return;
            }
            if(i==5){modePanel(c);return;}
            if(i==4){
                if(c.link.flying){c.link.arm(false);c.drawLens();}
                askEngine(c,11);return;
            }
            if(i==3){
                c.link.zoomFlip=!c.link.zoomFlip;
                prefs.edit().putBoolean("droneZoomFlip",c.link.zoomFlip).apply();return;
            }
            c.link.steer(i<2?i==0:c.link.arrowKeys,i==2?!c.link.verticalFlip:c.link.verticalFlip);
            prefs.edit().putBoolean("droneKeys",c.link.arrowKeys).putBoolean("droneFlip",c.link.verticalFlip).apply();
            motion.zero();c.drawLens();
        }).show();
    }
    void lensPanel(Camera c){
        if(current!=c||!c.link.hl()||c.panel!=null)return;
        int profile=c.link.lens.profile();
        int[] options={(profile&7)==1?1:(profile&7)==2?2:0,(profile>>4)&3,(profile>>3)&1,(profile>>6)&3};
        Dialog dialog=c.panel=new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout p=group(false);p.setGravity(Gravity.TOP);p.setPadding(dp(21),dp(20),dp(21),dp(22));
        LinearLayout header=group(true);add(p,header,-1,42,0);
        add(header,text("镜头",21,WHITE,true),0,42,0);
        add(header,text(c.link.air()?"随镜无人机":"HorizonLens",13,ACCENT,true),-2,40,0);
        if(!c.link.air())choices(p,"机位",new String[]{"驾驶位","副驾","车窗"},options,0);
        choices(p,"防抖",new String[]{"关","标准","电影"},options,1);
        choices(p,"水平锁定",new String[]{"关","开"},options,2);
        choices(p,"模拟手持",new String[]{"关","轻微","明显"},options,3);
        LinearLayout buttons=group(true);add(p,buttons,-1,48,24);
        add(buttons,pill("取消",WHITE,0xff30383e,v->dialog.dismiss()),0,48,0);
        add(buttons,pill("应用",BG,ACCENT,v->{
            if(current==c){
                int value=new int[]{5,1,2}[options[0]]|(options[1]<<4)|(options[2]<<3)|(options[3]<<6);
                c.link.lens.configure(value);
                c.drawLens();
            }
            dialog.dismiss();
        }),0,48,10);
        ScrollView wrap=new ScrollView(this);wrap.addView(p);
        dialog.setContentView(wrap);
        dialog.setOnDismissListener(d->{if(c.panel==dialog)c.panel=null;});
        Window window=dialog.getWindow();window.setBackgroundDrawable(box(PANEL,24));
        window.setDimAmount(.44f);window.setGravity(Gravity.CENTER);
        dialog.show();
        window.setLayout(Math.min(dp(394),screenW-dp(28)),Math.min(dp(c.link.air()?454:534),screenH-dp(96)));
    }
    String label(int n){return n==2160?"4K":n==1440?"2K":n==720?"720p":"1080p";}
    void flightControls(Camera c){
        LinearLayout dock=c.dock=group(true);
        dock.setGravity(Gravity.CENTER_VERTICAL);dock.setMotionEventSplittingEnabled(true);
        FlightStick pad=new FlightStick(this,c.link);
        add(dock,pad,130,130,0);
        add(dock,new Space(this),0,1,0);
        LinearLayout right=group(false);right.setGravity(Gravity.CENTER);
        add(dock,right,74,150,0);
        for(int i=0;i<2;i++){
            final int bit=i+4;
            TextView k=pill(i==0?"升 ↑":"降 ↓",WHITE,GLASS,null);
            k.setPadding(0,0,0,0);k.setContentDescription(i==0?"按住上升":"按住下降");
            k.setOnTouchListener((v,e)->{
                int a=e.getActionMasked();
                if(a==MotionEvent.ACTION_DOWN){
                    if(current!=c||!shown||!c.link.canFly()||paused||c.clean)return false;
                    c.link.key(bit,true);k.setTextColor(BG);k.setBackground(box(ACCENT,20));
                }else if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_CANCEL||a==MotionEvent.ACTION_OUTSIDE){
                    c.link.key(bit,false);k.setTextColor(WHITE);k.setBackground(box(GLASS,20));
                }
                return true;
            });
            add(right,k,70,46,i==0?0:6);
        }
        String[] speeds={"标准","慢飞","快飞"};
        boolean game=c.link.drone;
        TextView speed=pill(game?(c.link.nativeFast?"加速":"常速"):speeds[c.link.flightSpeed],ACCENT,GLASS,v->{
            if(game){
                c.link.nativeFast=!c.link.nativeFast;
                ((TextView)v).setText(c.link.nativeFast?"加速":"常速");return;
            }
            c.link.flightSpeed=(c.link.flightSpeed+1)%3;
            ((TextView)v).setText(speeds[c.link.flightSpeed]);
        });
        speed.setPadding(0,0,0,0);
        speed.setContentDescription("切换飞行速度");
        add(right,speed,70,40,6);
        overlay(dock,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,-1,152,18,256);
        dock.setVisibility(View.GONE);
    }
    void cameraControls(Camera c){
        int id=c.link.selection;
        if(id==11||(id==10&&!c.nativeKeys)){flightControls(c);return;}
        boolean nav=id==14,nativeDrone=id==10;
        LinearLayout dock=c.dock=group(false);
        dock.setBackground(box(0xb312181d,20));dock.setPadding(dp(6),dp(6),dp(6),dp(7));
        LinearLayout controls=group(false);
        if(!nav){
            controls.setVisibility(View.GONE);
            String title=nativeDrone?"飞行 ＋":"运镜 ＋";
            add(dock,pill(title,ACCENT,GLASS,v->{
                boolean opened=controls.getVisibility()!=View.VISIBLE;
                controls.setVisibility(opened?View.GONE:View.VISIBLE);c.link.key(-1,false);
                ((TextView)v).setText(opened?"收起 −":title);
            }),116,40,0);
        }
        String[] names=nav?new String[]{"Esc","确定","←","→","↑","↓","上页","下页","返回","摄影 P"}:
            nativeDrone?new String[]{"前","后","左","右","升","降","加速","Z","C"}:
            new String[]{"前","后","左","右","升","降","Z","C","左滚","右滚"};
        int[] layout=nav?new int[]{0,4,1,2,5,3,6,7,8,9}:nativeDrone?new int[]{0,1,2,3,4,5,7,8,6}:null;
        int n=0;
        while(n<names.length){
            LinearLayout row=group(true);row.setGravity(Gravity.CENTER);
            int cols=nav?(n==6?4:3):Math.min(2,names.length-n);
            for(int j=0;j<cols;j++){
                final int bit=layout==null?n:layout[n];n++;
                TextView key=pill(names[bit],WHITE,0xcf343e46,null);
                key.setContentDescription(nav?names[bit]:bit==7&&nativeDrone?"视野 Z":bit==8&&nativeDrone?"视野 C":names[bit]);
                key.setPadding(0,0,0,0);
                if(nav)key.setOnClickListener(v->{
                    if(!shown||paused||c.link.selection!=14||c.link.lens.state!=12)return;
                    c.link.navigate(bit);v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                });
                else key.setOnTouchListener((v,e)->{
                    int a=e.getActionMasked();
                    if(a==MotionEvent.ACTION_DOWN){
                        if(!shown||paused||c.link.selection!=id||(nativeDrone&&!c.link.flying))return false;
                        v.setBackground(box(ACCENT,16));((TextView)v).setTextColor(BG);c.link.key(bit,true);
                    }else if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_CANCEL||a==MotionEvent.ACTION_OUTSIDE){
                        v.setBackground(box(0xcf343e46,16));((TextView)v).setTextColor(WHITE);c.link.key(bit,false);
                    }
                    return true;
                });
                add(row,key,0,42,j==0?0:6);
            }
            add(controls,row,nav?262:116,42,5);
        }
        add(dock,controls,nav?262:116,-2,0);
        if(nav)overlay(dock,Gravity.TOP|Gravity.CENTER_HORIZONTAL,274,-2,0,126);
        else overlay(dock,Gravity.TOP|Gravity.END,128,-2,13,196);
        dock.setVisibility(View.GONE);
    }
    void setZoom(float f){
        if(current!=null&&current.link.direct()){current.link.lens.reset();current.drawLens();return;}
        zoom=Math.max(1,Math.min(4,f));scale.setText(String.format(Locale.US,"%.1f×",zoom));
        if(current!=null)current.link.field(zoom,pan);
    }
    void switchMotion(){
        Camera c=current;if(c==null)return;
        motion.stop();
        if(follow&&!paused&&!motion.start(c.link)){follow=false;say("已改为手动转向，双指变焦");}
        gyro.setText(c.link.mode==3?"平移":follow?"跟随":"手动");
        gyro.setTextColor(follow?ACCENT:WHITE);
        pause.setText(paused?"继续":"暂停");pause.setTextColor(paused?ACCENT:WHITE);
        c.link.control(!paused);
        if(c.link.direct()){if(paused)c.link.lens.reset();c.drawLens();}
    }
    void gestures(Camera c){
        if(c.link.direct()){
            int slop=ViewConfiguration.get(this).getScaledTouchSlop();
            ScaleGestureDetector lensPinch=new ScaleGestureDetector(this,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(ScaleGestureDetector detector){
                    float factor=detector.getScaleFactor();
                    if(!shown||paused||factor<=0||Float.isNaN(factor)||Float.isInfinite(factor))return false;
                    if(c.link.drone&&c.link.flying){
                        if(Math.abs(factor-1)<.008f)return false;
                        c.link.zoomKey(factor>1);
                    }else if(c.link.optical()&&c.link.lens.ready()){
                        c.link.lens.multiply(factor);c.drawLens();
                    }
                    return true;
                }
            });
            lensPinch.setQuickScaleEnabled(false);
            screen.setOnTouchListener(new View.OnTouchListener(){
                int serial,axis;
                float x,y;
                boolean cancelled;
                public boolean onTouch(View v,MotionEvent e){
                    lensPinch.onTouchEvent(e);
                    DrivingLens lens=c.link.lens;
                    int event=e.getActionMasked();
                    if(c.link.hub()&&!c.link.hl()){
                        if(event==MotionEvent.ACTION_DOWN){
                            x=e.getX();y=e.getY();
                            cancelled=!shown||paused||c.link.selection==12||c.link.selection==14||
                                (c.link.drone?!c.link.flying:follow);
                            return true;
                        }
                        if(!shown||paused||e.getPointerCount()!=1||event==MotionEvent.ACTION_CANCEL)cancelled=true;
                        if(!cancelled&&event==MotionEvent.ACTION_MOVE){
                            float dx=e.getX()-x,dy=e.getY()-y;
                            if(follow&&c.link.drone){
                                if(Math.abs(dy)>=slop&&Math.abs(dy)>Math.abs(dx)){
                                    c.link.zoomKey(dy<0);x=e.getX();y=e.getY();
                                }
                            }else if(!follow){
                                c.link.move(dx*85/v.getWidth(),dy*85/v.getHeight());x=e.getX();y=e.getY();
                            }
                        }
                        return true;
                    }
                    if(event==MotionEvent.ACTION_DOWN){
                        x=e.getX();y=e.getY();axis=0;serial=lens.serial;
                        cancelled=paused||!shown||!lens.ready();return true;
                    }
                    if(e.getPointerCount()!=1||serial!=lens.serial||event==MotionEvent.ACTION_CANCEL||paused||!shown||!lens.ready())cancelled=true;
                    if(cancelled||event!=MotionEvent.ACTION_MOVE)return true;
                    float dx=e.getX()-x,dy=e.getY()-y;
                    if(axis==0){
                        if(Math.max(Math.abs(dx),Math.abs(dy))<slop)return true;
                        axis=Math.abs(dy)>=Math.abs(dx)?1:2;
                    }
                    if(!follow)c.link.move(-dx*75/v.getWidth(),dy*85/v.getHeight());
                    else if(axis==1){lens.slide(dy,v.getHeight());c.drawLens();}
                    x=e.getX();y=e.getY();return true;
                }
            });
            return;
        }
        ScaleGestureDetector pinch=new ScaleGestureDetector(this,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            public boolean onScale(ScaleGestureDetector d){setZoom(zoom*d.getScaleFactor());return true;}
        });
        screen.setOnTouchListener(new View.OnTouchListener(){
            float x,y;boolean multi;
            public boolean onTouch(View v,MotionEvent e){
                pinch.onTouchEvent(e);
                if(e.getActionMasked()==MotionEvent.ACTION_DOWN){x=e.getX();y=e.getY();multi=false;}
                if(e.getPointerCount()>1)multi=true;
                if(!paused&&!multi&&e.getActionMasked()==MotionEvent.ACTION_MOVE){
                    float dx=e.getX()-x,dy=e.getY()-y;x=e.getX();y=e.getY();
                    if(c.link.mode==3){
                        pan=Math.max(-1,Math.min(1,pan-dx/screenW*1.05f));setZoom(zoom*(float)Math.exp(-dy*2/screenH));
                    }else if(follow){if(!c.link.localLens())setZoom(zoom*(float)Math.exp(-dy*2/screenH));}
                    else c.link.move(-dx*60/screenW,-dy*90/screenH);
                }
                return true;
            }
        });
    }
    void capture(){
        Camera c=current;
        if(c==null||!shown){say("请等待画面就绪");return;}
        if(c.saving){say("正在保存上一段视频");return;}
        if(!c.record&&c.link.requestedHeight!=c.link.frameHeight){say("请等待串流切换完成");return;}
        shutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        if(!movie){
            c.shoot.set(true);shutter.animate().scaleX(.82f).scaleY(.82f).setDuration(85).withEndAction(()->shutter.animate().scaleX(1).scaleY(1).setDuration(130).start()).start();
        }else{
            if(!c.record){
                boolean asked=c.link.gameAudio()&&c.soundOn;
                c.takeSound=asked?c.link.startSound():null;
                if(asked&&c.takeSound==null)say("电脑端未提供原声，本次无声录像");
                c.record=true;recStart=SystemClock.elapsedRealtime();ticker.run();
            }else{c.stopRecording();main.removeCallbacks(ticker);}
            updateKeys();
        }
    }
    final Runnable ticker=new Runnable(){public void run(){
        Camera c=current;if(c==null||!c.record)return;
        long sec=(SystemClock.elapsedRealtime()-recStart)/1000;
        GamePcm sound=c.takeSound;
        String tag=sound==null?"无声":sound.failed?"原声异常":sound.signal?"原声":"等待原声";
        clock.setText(String.format(Locale.US,"●  %02d:%02d   %s",sec/60,sec%60,tag));main.removeCallbacks(this);main.postDelayed(this,300);
    }};
    void updateKeys(){
        Camera c=current;if(c==null)return;
        photo.setTextColor(movie?WHITE:BG);video.setTextColor(movie?BG:WHITE);
        photo.setBackground(box(movie?0:WHITE,20));video.setBackground(box(movie?WHITE:0,20));
        c.updateSoundButton();
        clock.setVisibility(c.record&&!c.clean?View.VISIBLE:View.GONE);shutter.invalidate();
        if(c.settings!=null){
            boolean hide=c.record||c.clean||c.link.selection==14;
            c.settings.setVisibility(hide?View.INVISIBLE:View.VISIBLE);
            c.source.setVisibility(hide?View.GONE:View.VISIBLE);
        }
    }
    class CaptureKey extends View{
        Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        CaptureKey(){super(MainActivity.this);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        protected void onDraw(Canvas canvas){
            float mid=getWidth()/2f;brush.setShadowLayer(dp(4),0,dp(2),0x88000000);brush.setColor(WHITE);brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(dp(3));canvas.drawCircle(mid,mid,mid-dp(5),brush);
            brush.clearShadowLayer();brush.setStyle(Paint.Style.FILL);brush.setColor(movie?RED:WHITE);
            if(current!=null&&current.record)canvas.drawRoundRect(mid-dp(15),mid-dp(15),mid+dp(15),mid+dp(15),dp(5),dp(5),brush);
            else canvas.drawCircle(mid,mid,mid-dp(10),brush);
        }
    }
    void say(String msg){Toast.makeText(getApplicationContext(),msg,Toast.LENGTH_SHORT).show();}
    void leave(String why){
        Camera c=current;if(c==null)return;
        c.link.control(false);if(c.panel!=null)c.panel.dismiss();
        c.stopRecording();current=null;motion.stop();main.removeCallbacks(ticker);c.rendering=false;c.holder=null;
        new Thread(c.link::close,"sj-close").start();connectPage(why);
    }
    @Override public void onBackPressed(){if(current!=null&&current.clean)cleanScreen(current,false);else if(current!=null)leave(null);else super.onBackPressed();}
    @Override protected void onResume(){super.onResume();resumed=true;}
    @Override protected void onPause(){resumed=false;if(current!=null)leave("连接已暂停");super.onPause();}
    @Override protected void onDestroy(){discovery++;motion.stop();main.removeCallbacks(ticker);super.onDestroy();}
}
