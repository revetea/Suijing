using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Windows.Forms;
using System.Threading;

namespace Suijing {
class LensMark {
    public static void Paint(Graphics g,int left,int top,int size){
        GraphicsState prev=g.Save();g.TranslateTransform(left,top);g.ScaleTransform(size/108f,size/108f);
        g.SmoothingMode=SmoothingMode.AntiAlias;
        using(var lime=new SolidBrush(Color.FromArgb(197,250,116)))
        using(var pen=new Pen(lime,6)){
            pen.StartCap=pen.EndCap=LineCap.Round;pen.LineJoin=LineJoin.Round;
            for(int i=0;i<4;i++){
                g.DrawLines(pen,new Point[]{new Point(16,36),new Point(16,16),new Point(36,16)});
                g.TranslateTransform(108,0);g.RotateTransform(90);
            }
            g.FillEllipse(lime,30,30,48,48);
            using(var dark=new SolidBrush(Color.FromArgb(18,23,27)))g.FillPolygon(dark,new Point[]{new Point(48,43),new Point(67,54),new Point(48,65)});
        }
        g.Restore(prev);
    }
}
class FlatAction:Button{
    public FlatAction(){
        FlatStyle=FlatStyle.Flat;FlatAppearance.BorderSize=0;UseVisualStyleBackColor=false;
        Cursor=Cursors.Hand;SetStyle(ControlStyles.AllPaintingInWmPaint|ControlStyles.OptimizedDoubleBuffer,true);
        BackColor=MainWindow.Lime;ForeColor=MainWindow.Bg;
    }
    protected override void OnSizeChanged(EventArgs e){
        base.OnSizeChanged(e);if(Width<26||Height<26)return;
        using(var gp=new GraphicsPath()){
            gp.AddArc(0,0,22,22,180,90);gp.AddArc(Width-22,0,22,22,270,90);gp.AddArc(Width-22,Height-22,22,22,0,90);gp.AddArc(0,Height-22,22,22,90,90);gp.CloseFigure();
            var old=Region;Region=new Region(gp);if(old!=null)old.Dispose();
        }
    }
}
class Picker:Button {
    public readonly System.Collections.Generic.List<string> Items=new System.Collections.Generic.List<string>();
    int ix=-1;
    public int SelectedIndex{
        get{return ix;}
        set{
            ix=value;Text=value>=0&&value<Items.Count?Items[value]:"暂无局域网地址";Invalidate();
            if(SelectedIndexChanged!=null)SelectedIndexChanged(this,EventArgs.Empty);
        }
    }
    public event EventHandler SelectedIndexChanged;
    public Picker(){
        Cursor=Cursors.Hand;ForeColor=Color.White;BackColor=Color.FromArgb(48,56,64);Font=MainWindow.Face(14);
        FlatStyle=FlatStyle.Flat;FlatAppearance.BorderSize=0;
        Padding=new Padding(10,0,28,0);TextAlign=ContentAlignment.MiddleLeft;
        UseVisualStyleBackColor=false;SetStyle(ControlStyles.OptimizedDoubleBuffer,true);
    }
    protected override void OnPaint(PaintEventArgs e){
        var g=e.Graphics;g.SmoothingMode=SmoothingMode.AntiAlias;
        using(var b=new SolidBrush(BackColor))g.FillRectangle(b,0,0,Width,Height);
        if(Focused)g.DrawRectangle(Pens.DimGray,0,0,Width-1,Height-1);
        Color col=Enabled?ForeColor:Color.FromArgb(185,193,201);
        TextRenderer.DrawText(g,Text,Font,new Rectangle(10,0,Width-34,Height),col,TextFormatFlags.Left|TextFormatFlags.VerticalCenter|TextFormatFlags.EndEllipsis);
        if(Enabled)using(var p=new Pen(MainWindow.Lime,1.6f))g.DrawLines(p,new Point[]{new Point(Width-24,16),new Point(Width-19,21),new Point(Width-14,16)});
    }
    protected override void OnClick(EventArgs e){
        base.OnClick(e);if(Items.Count==0)return;
        var menu=new ContextMenuStrip{ShowImageMargin=false,ShowCheckMargin=false,BackColor=BackColor,ForeColor=ForeColor,Font=Font,AutoSize=true,RenderMode=ToolStripRenderMode.System};
        for(int k=0;k<Items.Count;k++){
            int choice=k;
            var item=new ToolStripMenuItem(Items[k]){AutoSize=false,Size=new Size(Width-2,35),ForeColor=ix==k?MainWindow.Lime:ForeColor,BackColor=BackColor};
            item.Click+=(s,a)=>{SelectedIndex=choice;};
            menu.Items.Add(item);
        }
        menu.Closed+=(s,a)=>{BeginInvoke((Action)(()=>menu.Dispose()));};
        menu.Show(this,0,Height);
    }
}
class MainWindow:Form {
    public static Color Bg=Color.FromArgb(17,21,25),Lime=Color.FromArgb(197,250,116);
    static Color Card=Color.FromArgb(30,36,42),Thin=Color.FromArgb(48,56,64),Mute=Color.FromArgb(171,183,192),TextColor=Color.FromArgb(244,247,244);
    Picker mode,ip,quality;
    CheckBox invert;
    TrackBar sensitivity;
    Label status,title,explain,display,prompt,sub,detail,helper,value,tip,hot,tuningLabel;
    Panel panel;
    FlatAction toggle,accept,deny;
    PictureBox preview;
    Receiver receiver;
    System.Windows.Forms.Timer timer;
    int phase=-1;
    const string Usb="USB 直连   /   ADB";
    bool registered;
    bool MobileSession {get{return mode.SelectedIndex!=2&&mode.SelectedIndex!=3&&mode.SelectedIndex!=9;}}
    readonly string[] names={"驾驶舱 · 鼠标","自由镜头 · 鼠标","试拍场景","桌面取景","自由镜头 · 方向键","独立取景","实时环视","双轴摄影","HorizonLens · 车内 / 无人机","FOV 试拍","FH6 · 手机选镜头"};
    readonly string[] desc={
        "进入驾驶舱，随镜将按住右键并移动鼠标。",
        "进入摄影模式，用手机转动镜头。",
        "本机模拟场景，可拍照、录像。",
        "传输主屏中部，请先隐藏私人窗口。",
        "进入摄影模式，手机转动对应方向键。",
        "电脑视角固定，手机在画面内取景。",
        "手机可切换视角和三档转速。",
        "需游戏支持鼠标双轴自由转向。",
        "车内变焦拍座舱，随镜无人机拍车外。",
        "本机渲染，无需游戏。上下滑调视野。",
        "推荐在手机选 HorizonLens。拍车内用「车内变焦」，绕车用「随镜无人机」。"};
    public static Font Face(int size,bool bold=false){return new Font("Microsoft YaHei UI",size,bold?FontStyle.Bold:FontStyle.Regular,GraphicsUnit.Pixel);}
    Label Txt(Control parent,string s,int x,int y,int w,int h,int size,Color color,bool bold=false,ContentAlignment align=ContentAlignment.MiddleLeft){
        var t=new Label{Text=s,AutoSize=false,TextAlign=align,ForeColor=color,BackColor=Color.Transparent,Font=Face(size,bold),Bounds=new Rectangle(x,y,w,h),UseMnemonic=false};
        parent.Controls.Add(t);return t;
    }
    FlatAction Btn(Control parent,string s,int x,int y,int w,int h,EventHandler action){
        var b=new FlatAction{Text=s,Bounds=new Rectangle(x,y,w,h),Font=Face(15,true)};b.Click+=action;parent.Controls.Add(b);return b;
    }
    Picker SelectBox(Control parent,int x,int y,int w,params string[] values){
        var cb=new Picker{Bounds=new Rectangle(x,y,w,38)};
        cb.Items.AddRange(values);if(values.Length>0)cb.SelectedIndex=0;parent.Controls.Add(cb);return cb;
    }
    public MainWindow(){
        Text="随镜  ·  FH6 单人摄影";BackColor=Bg;ForeColor=TextColor;ClientSize=new Size(832,616);
        AutoScaleMode=AutoScaleMode.None;StartPosition=FormStartPosition.CenterScreen;FormBorderStyle=FormBorderStyle.FixedSingle;
        MaximizeBox=false;Font=Face(14);DoubleBuffered=true;KeyPreview=true;
        try{Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath);}catch{}
        Txt(this,"随镜",90,20,90,38,27,TextColor,true);
        Txt(this,"FH6  单人摄影    /    2.8",92,58,344,22,12,Mute,true);
        status=Txt(this,"●   未连接",438,28,360,42,15,Lime,true,ContentAlignment.MiddleRight);
        Panel setup=new Panel{BackColor=Card,Bounds=new Rectangle(32,103,363,454)};Controls.Add(setup);
        panel=new Panel{BackColor=Card,Bounds=new Rectangle(411,103,389,454)};Controls.Add(panel);
        Txt(setup,"初始模式",22,14,225,28,14,Mute,true);
        mode=SelectBox(setup,24,48,315,names);
        Txt(setup,"电脑地址",22,97,130,25,14,Mute,true);
        var refresh=Txt(setup,"刷新地址",206,97,135,25,13,Lime,false,ContentAlignment.MiddleRight);
        refresh.Cursor=Cursors.Hand;refresh.Click+=(s,e)=>{if(receiver==null)RefreshIp();};
        ip=SelectBox(setup,24,128,315);
        Txt(setup,"画面档位",22,177,240,26,14,Mute,true);
        quality=SelectBox(setup,24,208,315,"2K    2560 × 1440    /    60 帧","1080p    1920 × 1080    /    90 帧","1080p    1920 × 1080    /    60 帧","2K    2560 × 1440    /    90 帧","4K    3840 × 2160    /    60 帧","4K    3840 × 2160    /    30 帧","省流    1280 × 720    /    60 帧");
        tuningLabel=Txt(setup,"转向灵敏度",22,257,220,28,14,Mute,true);
        value=Txt(setup,"1.0 ×",177,255,164,29,15,Lime,true,ContentAlignment.MiddleRight);
        sensitivity=new TrackBar{Minimum=2,Maximum=35,Value=10,AutoSize=false,TickStyle=TickStyle.None,Bounds=new Rectangle(16,292,329,32),BackColor=Card};
        setup.Controls.Add(sensitivity);
        invert=new CheckBox{Text="反转上下视角",Font=Face(14),ForeColor=TextColor,Bounds=new Rectangle(25,327,310,31),FlatStyle=FlatStyle.Flat};setup.Controls.Add(invert);
        toggle=Btn(setup,"开始等待",24,380,315,52,Toggle);
        sensitivity.ValueChanged+=(s,e)=>ApplyTuning();
        invert.CheckedChanged+=(s,e)=>{if(receiver!=null)receiver.Invert=invert.Checked;};
        title=Txt(panel,"手机连接",23,15,343,40,20,TextColor,true);
        explain=Txt(panel,"",24,59,338,60,14,Mute);
        display=Txt(panel,"",16,129,357,60,30,Lime,true,ContentAlignment.MiddleCenter);
        prompt=Txt(panel,"",20,185,349,41,14,TextColor,false,ContentAlignment.MiddleCenter);
        sub=Txt(panel,"",24,233,341,58,14,Mute,false,ContentAlignment.MiddleCenter);
        accept=Btn(panel,"允许连接",24,241,213,46,(s,e)=>{if(receiver!=null)receiver.Respond(true);});
        deny=Btn(panel,"拒绝",247,241,118,46,(s,e)=>{if(receiver!=null)receiver.Respond(false);});deny.ForeColor=TextColor;deny.BackColor=Thin;
        preview=new PictureBox{Bounds=new Rectangle(132,70,125,235),SizeMode=PictureBoxSizeMode.Zoom,BackColor=Card,Visible=false};panel.Controls.Add(preview);
        detail=Txt(panel,"",22,315,344,32,15,Lime,true);
        helper=Txt(panel,"",23,349,342,82,14,TextColor);
        tip=Txt(this,"切出 FH6 后暂停游戏取景",31,568,585,31,13,Mute);
        hot=Txt(this,"Ctrl + F8    停止",607,567,195,33,13,TextColor,true,ContentAlignment.MiddleRight);
        mode.SelectedIndexChanged+=(s,e)=>{
            bool solo=mode.SelectedIndex==5,omni=mode.SelectedIndex==6,physical=mode.SelectedIndex==8||mode.SelectedIndex==9;
            sensitivity.Minimum=2;sensitivity.Maximum=omni?125:solo||physical?100:35;sensitivity.Minimum=omni?60:physical?50:solo?35:2;sensitivity.Value=omni?100:physical||solo?55:10;
            tuningLabel.Text=physical?"基准视野角":omni?"游戏水平转向校准":solo?"游戏垂直视野角":"转向灵敏度";
            invert.Visible=!solo&&!omni&&!physical;
            toggle.Text="开始等待";
            ApplyTuning();
            if(receiver==null)Render(0);
        };
        ip.SelectedIndexChanged+=(s,e)=>{if(receiver==null)Render(0);};
        mode.SelectedIndex=10;
        RefreshIp();Render(0);
        timer=new System.Windows.Forms.Timer{Interval=110};timer.Tick+=(s,e)=>UpdateUi();timer.Start();
        Shown+=(s,e)=>{registered=WindowApi.RegisterHotKey(Handle,77,2|0x4000,0x77);if(!registered)hot.Text="左下角停止连接";};
        FormClosing+=(s,e)=>{timer.Stop();CloseHub();if(registered)WindowApi.UnregisterHotKey(Handle,77);};
    }
    protected override void WndProc(ref Message m){if(m.Msg==0x0312&&m.WParam.ToInt32()==77){CloseHub();return;}base.WndProc(ref m);}
    protected override void OnPaint(PaintEventArgs e){base.OnPaint(e);LensMark.Paint(e.Graphics,29,25,54);}
    void ApplyTuning(){
        bool solo=mode.SelectedIndex==5||mode.SelectedIndex==8||mode.SelectedIndex==9;
        bool omni=mode.SelectedIndex==6;
        value.Text=omni?sensitivity.Value+"%":solo?sensitivity.Value+"°":(sensitivity.Value/10f).ToString("0.0")+" ×";
        if(receiver!=null){if(omni)receiver.Circle=sensitivity.Value;else if(solo)receiver.Fov=sensitivity.Value;else receiver.Gain=sensitivity.Value;}
    }
    void RefreshIp(){
        var old=ip.Text;ip.Items.Clear();
        try{ip.Items.AddRange(Wire.Addresses().ToArray());}catch{}
        ip.Items.Add(Usb);
        ip.SelectedIndex=ip.Items.Count>0?(ip.Items.Contains(old)?ip.Items.IndexOf(old):0):-1;
        Render(0);
    }
    void Toggle(object sender,EventArgs args){
        if(receiver!=null){CloseHub();return;}
        if(ip.SelectedIndex<0){RefreshIp();if(ip.SelectedIndex<0){status.Text="没有局域网地址，请连接网络";return;}}
        var r=new Receiver{Mode=mode.SelectedIndex,Height=new[]{1440,1080,1080,1440,2160,2160,720}[quality.SelectedIndex],Rate=new[]{60,90,60,90,60,30,60}[quality.SelectedIndex],Gain=sensitivity.Value,Invert=invert.Checked};
        sensitivity.Enabled=!r.Direct||r.Mode==10;
        if(r.Mode==5||r.Mode==6)r.Gain=10;
        receiver=r;ApplyTuning();mode.Enabled=ip.Enabled=quality.Enabled=false;
        toggle.Text="停止连接";toggle.BackColor=Color.FromArgb(255,173,143);
        r.Start(ip.Text==Usb?"127.0.0.1":ip.Text);Render(1);
    }
    public void LocalProfile(int index,bool usb,int level){
        if(index<0||index>=names.Length)return;
        mode.SelectedIndex=index;
        if(usb)ip.SelectedIndex=ip.Items.IndexOf(Usb);
        if(level>=0&&level<quality.Items.Count)quality.SelectedIndex=level;
        if(index!=8)Shown+=(s,e)=>Toggle(this,EventArgs.Empty);
    }
    void CloseHub(){
        var r=receiver;receiver=null;
        if(r!=null)r.Dispose();
        if(preview.Image!=null){preview.Image.Dispose();preview.Image=null;}
        mode.Enabled=ip.Enabled=quality.Enabled=sensitivity.Enabled=true;
        toggle.Text="开始等待";toggle.BackColor=Lime;
        status.Text="●   未连接";Render(0);
    }
    void Render(int p){
        phase=p;
        bool pair=p==2,live=p==3,demo=live&&(mode.SelectedIndex==2||mode.SelectedIndex==9);
        preview.Bounds=mode.SelectedIndex==9?new Rectangle(34,104,320,180):new Rectangle(132,70,125,235);
        accept.Visible=deny.Visible=pair;sub.Visible=!pair&&!demo;preview.Visible=demo;
        explain.Visible=display.Visible=prompt.Visible=!demo;
        detail.Text=names[mode.SelectedIndex];helper.Text=desc[mode.SelectedIndex];
        tip.Text=mode.SelectedIndex==3?"注意保护桌面隐私":mode.SelectedIndex==8?"HorizonLens 1.3   ·   存在封号和崩溃风险":
            mode.SelectedIndex==2||mode.SelectedIndex==9?"仅本机试拍":"切出 FH6 后暂停游戏取景";
        if(pair){
            title.Text="确认手机";
            accept.Text=MobileSession?"允许手机控镜":"允许连接";
            explain.Text=MobileSession?"核对数字后授权本次连接。手机可发键鼠操作、录制游戏声音和启停 HorizonLens。":"仅在两端数字一致时允许连接。";
            if(MobileSession){
                detail.Text="HorizonLens 默认关闭";
                helper.Text="手机可确认加载第三方镜头，有崩溃和封号风险。请仅在单人离线停车时使用。";
            }
            display.Text=receiver.Pair;prompt.Text=ip.Text==Usb?"USB 本机转发":"来自  "+receiver.Peer;return;
        }
        if(live){
            if(mode.SelectedIndex==9){title.Text="视野试拍";explain.Visible=true;return;}
            title.Text=demo?"试拍预览":"手机已连接";explain.Text="手机  "+receiver.Peer;display.Text="";
            prompt.Text="";sub.Text="";return;
        }
        bool usb=ip.Text==Usb;
        title.Text=p==0?"连接准备":"等待手机";
        explain.Text=p==0?"点「开始等待」连接手机。":
            usb?"手机点「USB 直连」。":"手机搜索电脑或输入下方地址。";
        display.Text=usb?"USB   /   49832":ip.SelectedIndex<0?"暂无网络":ip.Text;
        prompt.Text=usb?"adb reverse tcp:49832 tcp:49832":"局域网 IPv4";
        sub.Text=MobileSession?"配对后在手机上切换镜头和 HorizonLens":usb?"请先配置 ADB 端口转发":"手机和电脑需在同一局域网";
    }
    void UpdateUi(){
        var r=receiver;if(r==null)return;
        if(!r.Running){string note=r.Note;CloseHub();status.Text=note;return;}
        int p=r.Live?3:r.Pair.Length>0?2:1;
        if(p!=phase)Render(p);
        if(p==2)display.Text=r.Pair;
        status.Text="●   "+r.Note+(r.Live?"    /    "+r.FPS+" FPS":"");
        if(p!=3)return;
        if(r.Mode==2||r.Mode==9){
            if(r.Mode==9)explain.Text="本机渲染    "+r.RenderFov.ToString("0.0")+"°     /     基准 "+r.Fov+"°";
            lock(r.PreviewLock){
                if(r.Preview!=null){var old=preview.Image;preview.Image=r.Preview;r.Preview=null;if(old!=null)old.Dispose();}
            }
        }else{
            display.Text=r.FPS+" FPS";prompt.Text=r.Detail;
            int speed=r.Height>=2160?Math.Min(60,r.Rate):r.Rate;
            sub.Text=r.Codec+"   /   串流 "+r.Height+"p   ·   目标 "+speed+" FPS\n"+(r.SourceWidth>0?"窗口 "+r.SourceWidth+" × "+r.SourceHeight:"等待画面");
            explain.Text="手机  "+r.Peer+(r.Sound==2?"    ·    正在录制游戏原声":r.Sound==1?"    ·    正在连接原声":r.Sound==3?"    ·    原声不可用":"");
            if(r.Mobile){
                display.Text=r.CameraEcho>0?"目标 "+(r.CameraEcho*.01f).ToString("0.0")+"°":r.FPS+" FPS";
                prompt.Text=r.CameraNote;detail.Text=MobileRoutes.Name(r.Route);
                helper.Text=r.Route==11?"左摇杆移动，右侧升降，上下滑动调视野。":MobileRoutes.Engine(r.Route)?"上滑拉近，下滑拉远。手机点模式名可释放镜头。":
                    r.Route==10?"进游戏无人机后点手机「接管」。退出前先点「放开」。":
                    "点手机上的模式名切换镜头。";
                tip.Text=MobileRoutes.Engine(r.Route)?"HorizonLens  ·  第三方组件有封号和崩溃风险":"模式由手机选择  ·  切出 FH6 后暂停输入";
            }
            if((r.Mode==0||r.Mode==6)&&r.FPS>0&&r.Detail=="正在取景")prompt.Text=WindowApi.Held()?"视角控制 · 已按住右键":"正在取景 · 右键已释放";
        }
    }
}
class Program{
    [STAThread] public static void Main(string[] args){
        WindowApi.SetProcessDPIAware();Application.EnableVisualStyles();Application.SetCompatibleTextRenderingDefault(false);
        var win=new MainWindow();
        int index;
        int level=0;
        if(args.Length>2)Int32.TryParse(args[2],out level);
        if(args.Length>=2&&(args[0]=="--usb"||args[0]=="--lan")&&Int32.TryParse(args[1],out index))win.LocalProfile(index,args[0]=="--usb",level);
        Application.Run(win);
    }
}
}
