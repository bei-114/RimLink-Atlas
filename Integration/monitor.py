"""Offline-friendly, read-only Atlas viewer. Never sends commands or game inputs."""
import base64, math, time, tkinter as tk, sys, uuid
from pathlib import Path
BASE=Path(__file__).resolve().parent/'mailbox/channels/rimlink-atlas-10/atlas'
G={'g':('#648b54','草地'),'s':('#d5b577','沙地'),'b':('#817b77','沙砾'),'r':('#858992','石材'),
   'p':('#a2a7ad','铺装'),'w':('#bc8753','木地板'),'d':('#845739','泥土'),'f':('#976c47','耕地'),
   '~':('#387aaa','浅水'),'_':('#16263a','空洞'),'?':('#75547b','未知')}
O={'W':('#f5e2c5','墙'),'D':('#fc9346','门'),'X':('#ffbf45','容器等方块实体'),'T':('#113e2f','树'),
   'C':('#eae561','作物'),'L':('#fff7ad','火把'),'~':('#4ac8ed','水'),'?':('#ae7cbc','其他'),'-':('','空')}
def read_frame(path,kind,limit):
    with path.open('rb') as f:raw=f.read(limit+1)
    if len(raw)>limit:raise ValueError('oversized frame')
    lines=raw.decode('utf8').splitlines()
    header=lines[0].split('\t')
    if header[0]!=kind or len(header)!=(18 if kind=='MC1' else 8):raise ValueError('header')
    uuid.UUID(header[2])
    return header,lines[1:]
def decode(s):
    return base64.b64decode(s,validate=True).decode('utf8')[:42]
def snapshot(folder=BASE,now=None):
    mc,grid=read_frame(folder/'mc.frame','MC1',65536)
    rw,rows=read_frame(folder/'rw.frame','RW1',131072)
    if len(grid)<33 or any(len(s)!=99 for s in grid[:33]):raise ValueError('grid')
    age=(int(time.time()*1000) if now is None else now)
    live=mc[2]==rw[2] and max(abs(age-int(h[1])) for h in (mc,rw))<5000
    actors=[]
    profiles={}
    for row in rows:
        fields=row.split('\t')
        if len(fields)!=6 or fields[0]!='R' or fields[2]!='person':continue
        try:
            xeno,label=decode(fields[3]),decode(fields[4])
            profiles[int(fields[1])]=label if label!='-' else xeno
        except (ValueError,UnicodeError):continue
    for row in rows:
        col=row.split('\t')
        if len(col)!=16 or col[0]!='P':continue
        try:
            ident,x,z=int(col[1]),float(col[2]),float(col[3])
            if not (ident>0 and abs(x)<=1000 and abs(z)<=1000):continue
            race=decode(col[15])
            xeno=profiles.get(ident,'-')
            detail=race if xeno in ('-',race,'Baseliner') else race+' / '+xeno
            actors.append((ident,x,z,decode(col[11]),decode(col[12]),int(col[5]),int(col[6]),col[10],detail))
        except (ValueError,UnicodeError):continue
    return mc,rw,''.join(grid[:33]),actors[:96],live

class Monitor:
    def __init__(self,root):
        self.root=root
        self.root.title('Atlas   /   双端联动观察台')
        self.root.configure(bg='#0c1822')
        self.root.resizable(False,False)
        self.info=tk.StringVar(value='等待两端快照')
        self.legend=tk.StringVar(value='移动鼠标查看每格对应位置')
        self.detail=tk.StringVar()
        self.note=tk.StringVar(value='选中右侧角色即可复制 MC 指令')
        self.race=tk.StringVar(value='选择角色查看种族和异种')
        self.grid=''
        self.ids=[]
        self.cursor=None
        self.history=None
        self.label('ATLAS     /     中心区域     ·     33 × 33',0,0,14,'#73e1c8')
        self.label(self.info,0,1,10)
        self.cv=tk.Canvas(root,width=462,height=462,bg='#132432',highlightthickness=0)
        self.cv.grid(row=1,column=0,padx=(16,6))
        self.cv.bind('<Motion>',self.hover)
        self.panel=tk.Frame(root,bg='#132432')
        self.panel.grid(row=1,column=1,padx=(6,16),sticky='nsew')
        self.label(self.detail,0,0,10,'#eeddb9',self.panel)
        self.people=tk.Listbox(self.panel,width=36,height=9,exportselection=False,bg='#0e1c29',fg='#cde0e9',selectbackground='#15695f',
                               selectforeground='#ffffff',font=('Consolas',11),borderwidth=0,highlightthickness=0)
        self.people.grid(row=1,column=0,padx=12,sticky='ew')
        btns=tk.Frame(self.panel,bg='#132432')
        btns.grid(row=2,column=0,padx=10,pady=(14,3))
        for i,(label,action) in enumerate([('移动','move'),('跟随','follow'),('驻守','guard'),('解除征召','release'),('回平台','home'),('列出角色','list')]):
            tk.Button(btns,text=label,width=9,command=lambda a=action:self.copy(a),bg='#23535a',fg='#f0f9f2',activebackground='#377179',
                      relief='flat',font=('Microsoft YaHei UI',10)).grid(row=i//3,column=i%3,padx=2,pady=3)
        self.label(self.note,3,0,9,'#98d8ca',self.panel)
        self.label(self.race,4,0,9,'#eeddb9',self.panel)
        self.label(self.legend,2,0,9)
        self.label('青色 ◆ 玩家     白色 ● 殖民者     红色 ● 敌人或倒地',2,1,9,'#b3c4cf')
        self.update()
    def label(self,txt,r,c,size,color='#dce7ec',parent=None):
        opts={'text':txt} if isinstance(txt,str) else {'textvariable':txt}
        tk.Label(parent or self.root,font=('Microsoft YaHei UI',size),bg=(parent or self.root)['bg'],fg=color,justify='left',
                 anchor='w',**opts).grid(row=r,column=c,padx=14,pady=10,sticky='w')
    def copy(self,a):
        if a=='home':cmd='/tp @s 17.5 150 2.5 180 11'
        elif a=='list':cmd='/rimlink atlas list'
        else:
            selection=self.people.curselection()
            if not selection or not self.live:self.note.set('请先连线并选择列表中的一个角色');return
            cmd=f'/rimlink atlas {a} {self.ids[selection[0]]}'
        self.root.clipboard_clear()
        self.root.clipboard_append(cmd)
        self.note.set('已复制  '+cmd)
    def hover(self,e):
        if not self.grid or not (0<=e.x<462 and 0<=e.y<462):return
        x,z=e.x//14,e.y//14
        i=(z*33+x)*3
        a,b,roof=self.grid[i:i+3]
        self.legend.set(f'MC ({x+1}, {z-24})    RW 中心偏移 ({x-16:+}, {16-z:+})    '+G.get(a,G['?'])[1]+' · '+O.get(b,O['?'])[1]+(' · 遮挡' if roof=='1' else ''))
    def draw(self,mc,rw,grid,actors,live):
        self.live=live
        self.info.set(('●  在线' if live else '○  离线 · 上次快照')+'     MC  '+mc[9]+'   /   RW  '+decode(rw[6]))
        x,z=float(mc[4]),float(mc[5])
        if not math.isfinite(x+z):raise ValueError('invalid position')
        self.detail.set(f'玩家   X {x+17.5:.1f}    Y {mc[15]}    Z {z-7.5:.1f}    {mc[7]}%\n'
            f'殖民地   {rw[7]} 时     角色数  {len(actors)}\n'
            f'上次反馈   {decode(rw[5])[:26]}')
        if grid!=self.grid:
            self.grid=grid
            self.cv.delete('all')
            for i in range(1089):
                a,b,roof=grid[3*i:3*i+3]
                xx,yy=i%33*14,i//33*14
                self.cv.create_rectangle(xx,yy,xx+14,yy+14,fill=G.get(a,G['?'])[0],outline='#22313c' if roof=='1' else '')
                if b!='-':self.cv.create_rectangle(xx+2,yy+2,xx+12,yy+12,outline='#192738',fill=O.get(b,O['?'])[0])
        self.cv.delete('unit')
        selected=self.people.curselection()
        prev=self.ids[selected[0]] if selected else None
        top=self.people.yview()[0]
        self.people.delete(0,tk.END)
        self.ids=[]
        self.race.set('选择角色查看种族和异种')
        for i,(ident,dx,dz,name,job,hp,mood,kind,profile) in enumerate(actors):
            self.ids.append(ident)
            self.people.insert(tk.END,f'#{ident} {name[:10]:10} {hp:3}% {job[:11]}')
            if ident==prev:
                self.people.selection_set(i)
                self.race.set('种族   '+profile[:26])
            if max(abs(dx),abs(dz))<=16.5:
                px,py=231+dx*14,231+dz*14
                self.cv.create_oval(px-6,py-6,px+6,py+6,fill='#fa756a' if kind in ('enemy','down') else '#fffbe8',outline='#15232c',width=2,tags='unit')
        self.people.yview_moveto(top)
        if max(abs(x),abs(z))<=16.5:
            px,py=231+x*14,231+z*14
            self.cv.create_polygon(px-8,py,px,py-8,px+8,py,px,py+8,outline='#122934',width=2,fill='#52ffef',tags='unit')
    def update(self):
        try:self.draw(*snapshot())
        except (OSError,ValueError,IndexError,tk.TclError):
            self.info.set('等待两端快照 · 请打开配对存档并解除暂停')
            self.live=False
        self.root.after(500,self.update)

if __name__=='__main__':
    app=tk.Tk()
    if '--check' in sys.argv:app.withdraw()
    monitor=Monitor(app)
    if '--check' in sys.argv:
        monitor.draw(*snapshot())
        app.update_idletasks()
        print('Grid cells:',len(monitor.grid)//3,'actors:',len(monitor.ids),'live:',monitor.live,'size:',app.winfo_reqwidth(),app.winfo_reqheight())
        app.destroy()
    else:app.mainloop()
