#!/usr/bin/env python3
"""Velaris HDMI prototype: local library, TV navigation, native mpv playback."""
import subprocess
import json
from pathlib import Path
from functools import lru_cache
import tkinter as tk
from tkinter import messagebox
from concurrent.futures import ThreadPoolExecutor
from PIL import Image, ImageTk, ImageOps
from library import scan, CATEGORIES
from devices import snapshot, owner
from player import command, episode_queue, natural_key

def load_brand():
    here = Path(__file__).resolve().parent
    for path in (here / "brand.json", here.parent.parent / "packages" / "velaris-design" / "brand.json"):
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
    return {}

BRAND = load_brand()
THEME = BRAND.get("theme", {})
BG = THEME.get("background", "#08080d")
SURFACE = THEME.get("surface", "#15151b")
ACCENT = THEME.get("accent", "#7c5cfc")
MUTED = THEME.get("muted", "#b9b9c3")
KEYS = dict(zip(CATEGORIES.values(), ("movies","series","anime","animeMovies","cartoons","animation")))

@lru_cache(maxsize=40)
def artwork(path, modified, width, height, hero=False):
    with Image.open(path) as source:
        source.thumbnail((max(width * 2, 400), max(height * 2, 400)))
        image = ImageOps.fit(source.convert("RGB"), (width, height))
    if hero:
        # Keep the left-aligned text legible regardless of artwork.
        mask = Image.new("L", (width, 1))
        mask.putdata([int(245 - 205 * x / max(1, width - 1)) for x in range(width)])
        image = Image.composite(Image.new("RGB", image.size, BG), image, mask.resize(image.size))
    return image

def picture(path, width, height, hero=False):
    try:
        if path:
            return artwork(path, path.stat().st_mtime_ns, width, height, hero)
    except (OSError, ValueError, Image.DecompressionBombError):
        pass
    return Image.new("RGB", (width,height), SURFACE)

def nearest(origin, candidates, direction):
    """Choose a focus target from actual widget geometry."""
    x,y = origin
    dx,dy = direction
    eligible = []
    for key,(a,b) in candidates:
        forward = (a-x)*dx + (b-y)*dy
        sideways = abs((a-x)*dy - (b-y)*dx)
        if forward > 2:
            eligible.append((sideways*2 + forward, forward, key))
    return min(eligible, key=lambda v:v[:2])[2] if eligible else None


class App:
    def __init__(self):
        self.window = tk.Tk()
        self.window.title("Velaris HDMI")
        self.window.configure(bg=BG)
        self.window.attributes("-fullscreen", True)
        self.window.bind("<Escape>", lambda _: self.home())
        self.window.bind("<F11>", lambda _: self.window.attributes("-fullscreen", not self.window.attributes("-fullscreen")))
        self.window.bind("<Control-q>", lambda _: self.close())
        self.window.bind("<Left>", lambda _: self.move(-1,0))
        self.window.bind("<Right>", lambda _: self.move(1,0))
        self.window.bind("<Up>", lambda _: self.move(0,-1))
        self.window.bind("<Down>", lambda _: self.move(0,1))
        self.window.bind("<Return>", self.activate)
        self.items = []
        self.category = "Start"
        self.detail = None
        self.detail_origin = None
        self.season = None
        self.page = 0
        self.offsets = {}
        self.hero_index = 0
        self.focus_id = None
        self.rails = {}
        self.buttons = []
        self.images = []
        self.process = None
        self.pool = ThreadPoolExecutor(max_workers=1)
        self.scan_task = None
        self.device_pool = ThreadPoolExecutor(max_workers=1)
        self.device_task = None
        self.drives = ()
        self.scan_drives = ()
        self.scan_pending = False
        self.play_drive = None
        self.removed_during_play = False
        self.play_focus = None
        self.closing = False
        self.window.protocol("WM_DELETE_WINDOW", self.close)
        self.status = ""
        self.render()
        self.poll_devices()

    def poll_devices(self):
        if self.closing:
            return
        self.device_task = self.device_pool.submit(snapshot)
        self.window.after(100, self.check_devices)

    def check_devices(self):
        if self.closing:
            return
        if not self.device_task.done():
            self.window.after(100, self.check_devices)
            return
        try:
            current = self.device_task.result()
        except Exception:
            self.window.after(1500, self.poll_devices)
            return
        if current != self.drives:
            previous = self.drives
            self.drives = current
            self.items = [m for m in self.items if owner(m.path, previous) in current]
            self.scan_pending = True
            if self.process is not None:
                if self.play_drive is not None and self.play_drive not in current:
                    self.removed_during_play = True
                    process = self.process
                    if process.poll() is None:
                        try:
                            process.terminate()
                        except ProcessLookupError:
                            pass
                        def force_stop():
                            if process.poll() is None:
                                try:
                                    process.kill()
                                except ProcessLookupError:
                                    pass
                        self.window.after(2000, force_stop)
            elif self.scan_task is None:
                self.refresh()
            else:
                self.render()
        self.window.after(1500, self.poll_devices)

    def refresh(self):
        if self.scan_task is not None or self.process is not None:
            self.scan_pending = True
            return
        self.scan_pending = False
        self.scan_drives = self.drives
        artwork.cache_clear()
        self.status = "Mediathek wird eingelesen …"
        self.render()
        self.scan_task = self.pool.submit(scan, [d.path for d in self.scan_drives])
        self.window.after(100, self.check_scan)

    def check_scan(self):
        if self.closing:
            return
        if not self.scan_task.done():
            self.window.after(100, self.check_scan)
            return
        try:
            items, warnings = self.scan_task.result()
            if self.scan_drives == self.drives:
                self.items = items
            self.status = "; ".join(warnings[:2])
        except Exception as error:
            self.status = str(error)
        self.scan_task = None
        if self.scan_pending or self.scan_drives != self.drives:
            self.refresh()
            return
        self.offsets.clear()
        self.hero_index = 0
        self.render()

    def home(self):
        if self.detail is not None:
            self.close_detail()
        else:
            self.select("Start")

    def select(self, category):
        self.detail = None
        self.category = category
        self.hero_index = 0
        self.offsets.clear()
        self.focus_id = "nav:" + category
        self.render()

    def accent(self):
        return BRAND.get("categoryAccents", {}).get(KEYS.get(self.category,"home"), ACCENT)

    def center(self, button):
        return (button.winfo_rootx() + button.winfo_width()/2, button.winfo_rooty() + button.winfo_height()/2)

    def reveal(self, widget):
        if not hasattr(self, "canvas"):
            return
        if not getattr(widget, "in_content", False):
            return
        top = widget.winfo_rooty() - self.content.winfo_rooty()
        bottom = top + widget.winfo_height()
        view_top = self.canvas.canvasy(0)
        height = self.canvas.winfo_height()
        total = max(1, self.content.winfo_height())
        if top < view_top:
            self.canvas.yview_moveto(max(0,(top-12)/total))
        elif bottom > view_top + height:
            self.canvas.yview_moveto(max(0,(bottom-height+12)/total))

    def move(self, dx, dy):
        if self.process is not None or not self.buttons:
            return "break"
        current = self.window.focus_get()
        if current not in self.buttons:
            self.buttons[0].focus_set()
            return "break"
        rail = getattr(current,"rail",None)
        if dx and rail:
            index = getattr(current,"rail_index",0)
            offset, limit, count = self.rails[rail]
            if dx == 1 and index == limit-1 and offset+limit < count:
                self.shift(rail,1,"rail:"+rail+":"+str(offset+limit))
                return "break"
            if dx == -1 and index == 0 and offset > 0:
                self.shift(rail,-1,"rail:"+rail+":"+str(offset-1))
                return "break"
        candidates = [(b,self.center(b)) for b in self.buttons if b != current]
        target = nearest(self.center(current), candidates, (dx,dy))
        if target:
            target.focus_set()
        return "break"

    def activate(self, _):
        focus = self.window.focus_get()
        if isinstance(focus, tk.Button):
            focus.invoke()
        return "break"

    def button(self, parent, text, command, key, content=False, selected=False, **kwargs):
        resting = self.accent() if selected else SURFACE
        button = tk.Button(parent, text=text, command=command, bg=resting,
                           fg=BG if selected and self.category!="Start" else "white",
                           activebackground=self.accent(), activeforeground=BG,
                           relief="flat", highlightthickness=3, highlightbackground=BG,
                           highlightcolor=self.accent(), font=("Sans", 13), takefocus=True, **kwargs)
        button.key = key
        button.in_content = content
        def focused(_):
            self.focus_id = key
            button.configure(highlightbackground=self.accent())
            self.reveal(button)
        button.bind("<FocusIn>", focused)
        button.bind("<FocusOut>", lambda _: button.configure(highlightbackground=BG))
        self.buttons.append(button)
        return button

    def text(self,parent,text,size=16,muted=False,**kwargs):
        return tk.Label(parent,text=text,font=("Sans",size,"bold" if size>=20 else "normal"),
                        fg=MUTED if muted else THEME.get("text","#ffffff"),bg=BG,**kwargs)

    def photo(self,path,w,h,hero=False):
        image = ImageTk.PhotoImage(picture(path,w,h,hero))
        self.images.append(image)
        return image

    def shift(self, name, delta, focus=None):
        offset, limit, count = self.rails[name]
        self.offsets[name] = max(0,min(max(0,count-limit),offset+delta*limit))
        self.focus_id = focus or "rail:"+name+":"+str(self.offsets[name])
        self.render()

    def cycle(self, delta):
        self.hero_index += delta
        self.focus_id = "hero:next" if delta>0 else "hero:prev"
        self.render()

    def hero(self, media, width, height):
        candidates = [m for m in media if m.backdrop] or [m for m in media if m.poster] or media
        featured = candidates[self.hero_index % len(candidates)]
        panel = tk.Frame(self.content,bg=BG,width=width,height=height)
        panel.pack(fill="x",pady=(0,12))
        panel.pack_propagate(False)
        art = tk.Label(panel,image=self.photo(featured.backdrop or featured.poster,width,height,True),bd=0)
        art.place(x=0,y=0,relwidth=1,relheight=1)
        copy = tk.Frame(panel,bg=BG)
        copy.place(relx=.025,rely=.5,anchor="w")
        self.text(copy,THEME.get("heroLabel","IM RAMPENLICHT"),12,True).pack(anchor="w")
        self.text(copy,self.display_title(featured)[:100],28,wraplength=int(width*.47),justify="left").pack(anchor="w",pady=8)
        self.text(copy,featured.category+"  ·  Offline",14,True).pack(anchor="w")
        controls = tk.Frame(copy,bg=BG)
        controls.pack(anchor="w",pady=12)
        self.button(controls,"▶  Abspielen",lambda:self.play(featured),"hero:play",True,True).pack(side="left")
        self.button(controls,"Weitere Infos",lambda:self.open_detail(featured),"hero:details",True).pack(side="left",padx=5)
        if len(candidates)>1:
            self.button(controls,"‹",lambda:self.cycle(-1),"hero:prev",True).pack(side="left",padx=5)
            self.button(controls,"›",lambda:self.cycle(1),"hero:next",True).pack(side="left")
            self.text(controls,str(self.hero_index%len(candidates)+1)+" / "+str(len(candidates)),12,True).pack(side="left",padx=8)

    def add_rail(self,name,media,width):
        if not media:
            return
        card_width = max(100,min(160,(width-70)//6))
        card_height = int(card_width*1.5)
        limit = max(1,(width-28)//(card_width+16))
        offset = min(self.offsets.get(name,0),max(0,len(media)-limit))
        self.rails[name] = (offset,limit,len(media))
        heading = tk.Frame(self.content,bg=BG)
        heading.pack(fill="x",pady=(14,4))
        self.text(heading,name,22).pack(side="left")
        self.text(heading,f"{offset+1}–{min(offset+limit,len(media))} / {len(media)}",12,True).pack(side="right")
        if offset+limit<len(media):
            self.button(heading,"›",lambda:self.shift(name,1),"next:"+name,True).pack(side="right")
        if offset:
            self.button(heading,"‹",lambda:self.shift(name,-1),"prev:"+name,True).pack(side="right")
        row = tk.Frame(self.content,bg=BG)
        row.pack(fill="x",pady=(0,8))
        for index,m in enumerate(media[offset:offset+limit]):
            image = self.photo(m.show_poster or m.poster,card_width,card_height)
            card = self.button(row,self.display_title(m)[:75],lambda item=m:self.open_detail(item),
                               "rail:"+name+":"+str(offset+index),True,
                               image=image,compound="top",wraplength=card_width,justify="left")
            card.rail,card.rail_index = name,index
            card.pack(side="left",padx=(0,8),anchor="n")

    def display_title(self, media):
        if media.show:
            return media.show_metadata.title or media.show.name
        return media.metadata.title or media.path.stem

    def grouped(self, media):
        result = {}
        for item in media:
            key = (item.category, item.show or item.path)
            result.setdefault(key,item)
        return list(result.values())

    def open_detail(self, media):
        self.detail_origin = self.focus_id
        self.detail = media.path
        self.season = None
        self.focus_id = "detail:play"
        self.render()

    def close_detail(self):
        self.detail = None
        self.focus_id = self.detail_origin
        self.render()

    def choose_season(self, season):
        self.season = season
        self.focus_id = "season:"+str(season)
        self.render()

    def detail_view(self, media, width):
        self.button(self.content,"‹  Zurück",self.close_detail,"detail:back",True).pack(anchor="w",pady=8)
        meta = media.show_metadata if media.show else media.metadata
        banner = tk.Frame(self.content,bg=BG,width=width,height=280)
        banner.pack(fill="x")
        banner.pack_propagate(False)
        tk.Label(banner,image=self.photo(media.backdrop or media.show_poster or media.poster,width,280,True),bd=0).place(x=0,y=0,relwidth=1,relheight=1)
        self.text(banner,self.display_title(media)[:150],30,wraplength=int(width*.6),justify="left").place(relx=.025,rely=.7,anchor="w")
        info = tk.Frame(self.content,bg=BG)
        info.pack(fill="x",pady=12)
        details = [meta.year,meta.certification,meta.runtime+" Min." if meta.runtime else "", "★ "+meta.rating if meta.rating else ""]
        self.text(info,"  ·  ".join(v for v in details if v) or media.category,16,True).pack(anchor="w")
        if meta.genres:
            self.text(info,"  ·  ".join(meta.genres),14,True,wraplength=width,justify="left").pack(anchor="w",pady=6)
        self.text(info,meta.overview or "Keine lokale Beschreibung vorhanden.",16,wraplength=width-24,justify="left").pack(anchor="w",pady=10)
        queue = episode_queue(media,self.items,owner(media.path,self.drives))
        first = queue[0]
        self.button(info,"▶  Abspielen",lambda:self.play(first),"detail:play",True,True).pack(anchor="w",pady=8)
        if meta.cast:
            self.text(info,"Besetzung: "+", ".join(meta.cast[:15]),14,True,wraplength=width-24,justify="left").pack(anchor="w",pady=8)
        if media.show:
            seasons = {}
            for item in queue:
                number = item.metadata.season
                if number is None:
                    match = __import__("re").search(r"(?i)(?:season|staffel)\\s*(\\d+)",item.path.parent.name)
                    number = int(match[1]) if match else -1
                seasons.setdefault(number,[]).append(item)
            if self.season not in seasons:
                self.season = min(seasons)
            bar = tk.Frame(self.content,bg=BG)
            bar.pack(fill="x",pady=12)
            for number in sorted(seasons):
                self.button(bar,"Staffel "+str(number) if number>=0 else "Weitere Episoden",
                            lambda n=number:self.choose_season(n),"season:"+str(number),True,number==self.season).pack(side="left",padx=3)
            for item in seasons[self.season]:
                ep = item.metadata
                title = (f"E{ep.episode}  ·  " if ep.episode is not None else "")+(ep.title or item.path.stem)
                row = tk.Frame(self.content,bg=BG)
                row.pack(fill="x",pady=5)
                self.button(row,"▶  "+title,lambda m=item:self.play(m),"episode:"+str(item.path),True,
                            image=self.photo(item.poster or item.backdrop,144,81),compound="left",wraplength=int(width*.55),justify="left").pack(side="left")
                self.text(row,ep.overview[:350] or (ep.runtime+" Min." if ep.runtime else ""),12,True,
                          wraplength=int(width*.32),justify="left").pack(side="left",padx=15)
        self.text(self.content,"Lokale Metadaten · Offline",12,True).pack(anchor="w",pady=15)

    def render(self):
        old_focus = self.focus_id
        for widget in self.window.winfo_children():
            widget.destroy()
        self.buttons.clear()
        self.images.clear()
        self.rails.clear()
        width = max(640,self.window.winfo_screenwidth()-64)
        header = tk.Frame(self.window,bg=BG)
        header.pack(fill="x",padx=32,pady=(12,4))
        tk.Label(header,text="VELARIS",font=("Sans",25,"bold"),fg=self.accent(),bg=BG).pack(side="left")
        self.text(header,f"HDMI  ·  OFFLINE  ·  {len(self.drives)} USB",11,True).pack(side="left",padx=12)
        self.button(header,"↻  USB",self.refresh,"usb").pack(side="right")
        nav = tk.Frame(self.window,bg=BG)
        nav.pack(fill="x",padx=32,pady=(0,8))
        for cat in ["Start", *CATEGORIES.values()]:
            self.button(nav,cat,lambda c=cat:self.select(c),"nav:"+cat,selected=cat==self.category).pack(side="left",padx=(0,3))
        self.canvas = tk.Canvas(self.window,bg=BG,highlightthickness=0)
        self.canvas.pack(fill="both",expand=True,padx=32)
        self.content = tk.Frame(self.canvas,bg=BG)
        handle = self.canvas.create_window((0,0),window=self.content,anchor="nw")
        self.content.bind("<Configure>",lambda _:self.canvas.configure(scrollregion=self.canvas.bbox("all")))
        self.canvas.bind("<Configure>",lambda e:self.canvas.itemconfigure(handle,width=e.width))
        self.canvas.bind("<MouseWheel>",lambda e:self.canvas.yview_scroll(-1 if e.delta>0 else 1,"units"))
        media = [m for m in self.items if self.category=="Start" or m.category==self.category]
        if self.status:
            self.text(self.content,self.status,14,True,wraplength=width).pack(anchor="w",pady=8)
        selected = next((m for m in self.items if m.path==self.detail),None)
        if self.detail is not None and selected is None:
            self.detail = None
        if selected is not None:
            self.detail_view(selected,width)
        elif media:
            media = self.grouped(media)
            self.hero(media,width,max(220,min(350,self.window.winfo_screenheight()//3)))
            if self.category=="Start":
                for cat in CATEGORIES.values():
                    self.add_rail(cat,[m for m in media if m.category==cat],width)
            else:
                self.add_rail(self.category,media,width)
        else:
            self.text(self.content,"Keine lokalen Medien",26).pack(pady=(70,12))
            self.text(self.content,"USB-Stick anschließen. Die Mediathek wird automatisch aktualisiert.",16,True).pack()
            self.button(self.content,"USB aktualisieren",self.refresh,"empty:usb",True).pack(pady=18)
        self.text(self.content,str(len(media))+" lokale Titel  ·  Keine Serververbindung erforderlich",12,True).pack(anchor="w",pady=20)
        self.window.update_idletasks()
        target = next((b for b in self.buttons if b.key==old_focus),None)
        if target is None:
            target = next((b for b in self.buttons if b.key=="nav:"+self.category),self.buttons[0])
        target.focus_set()
        self.reveal(target)

    def play(self, media):
        if self.process is not None or self.scan_task is not None:
            return
        if not media.path.is_file():
            messagebox.showwarning("Velaris", "Datenträger nicht verfügbar. Bitte aktualisieren.")
            return
        self.play_focus = self.window.focus_get()
        self.play_drive = owner(media.path, self.drives)
        self.removed_during_play = False
        try:
            self.process = subprocess.Popen(command(media, self.items, self.play_drive))
        except OSError as error:
            self.status = str(error)
            messagebox.showerror("Velaris",self.status)
            return
        self.window.withdraw()
        self.window.after(250,self.check_player)

    def check_player(self):
        if self.process.poll() is None:
            self.window.after(250,self.check_player)
        else:
            status = self.process.returncode
            self.process = None
            self.window.deiconify()
            self.window.attributes("-fullscreen",True)
            if self.play_focus is not None and self.play_focus.winfo_exists():
                self.play_focus.focus_set()
            self.play_drive = None
            if self.removed_during_play:
                self.removed_during_play = False
                messagebox.showwarning("Velaris", "USB-Datenträger wurde entfernt.")
            elif status != 0:
                messagebox.showerror("Velaris", "Wiedergabe fehlgeschlagen. Prüfe Datei, Codec und USB-Verbindung.")
            if self.scan_pending:
                self.refresh()

    def close(self):
        self.closing = True
        if self.process is not None and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        self.device_pool.shutdown(wait=False, cancel_futures=True)
        self.pool.shutdown(wait=False, cancel_futures=True)
        self.window.destroy()

if __name__ == "__main__":
    App().window.mainloop()
