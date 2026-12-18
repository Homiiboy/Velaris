#!/usr/bin/env python3
"""Velaris HDMI prototype: local library, TV navigation, native mpv playback."""
import subprocess
import tempfile
import os
from remote import Remote, player_key
from keyboard import ask, choose
import json
from pathlib import Path
from functools import lru_cache
from collections import OrderedDict
import tkinter as tk
from tkinter import messagebox, simpledialog
from concurrent.futures import ThreadPoolExecutor
from PIL import Image, ImageTk, ImageOps, ImageDraw, ImageFont
from library import scan, CATEGORIES
from metadata import title_for, matches, clean_title
from devices import snapshot, owner
from player import command, episode_queue, natural_key
from profiles import Profiles, AVATARS, media_key

def load_brand():
    here = Path(__file__).resolve().parent
    for path in (here / "brand.json", here.parent.parent / "packages" / "velaris-design" / "brand.json"):
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
    return {}

def load_version():
    try:
        return (Path(__file__).resolve().parent / "VERSION").read_text(encoding="utf-8").strip() or "unknown"
    except OSError:
        return "unknown"

VERSION = load_version()
BRAND = load_brand()
THEME = BRAND.get("theme", {})
BG = THEME.get("background", "#08080d")
SURFACE = THEME.get("surface", "#15151b")
ACCENT = THEME.get("accent", "#7c5cfc")
MUTED = THEME.get("muted", "#b9b9c3")
KEYS = dict(zip(CATEGORIES.values(), ("movies","series","anime","animeMovies","cartoons","animation")))

@lru_cache(maxsize=24)
def artwork(path, modified, width, height, hero=False):
    with Image.open(path) as source:
        source.thumbnail((max(width * 2, 400), max(height * 2, 400)))
        image = ImageOps.fit(source.convert("RGB"), (width, height))
    if hero:
        # TV-style horizontal and bottom cinematic gradients.
        from PIL import ImageChops
        horizontal = Image.new("L", (width, 1))
        horizontal.putdata([255 - int(248 - 238 * (x / max(1, width - 1)) ** .65) for x in range(width)])
        vertical = Image.new("L", (1, height))
        vertical.putdata([255 - int(240 * (y / max(1, height - 1)) ** 4) for y in range(height)])
        mask = ImageChops.invert(ImageChops.multiply(horizontal.resize((width, height)), vertical.resize((width, height))))
        image = Image.composite(Image.new("RGB", image.size, BG), image, mask)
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
        self.window.title(f"Velaris HDMI {VERSION}")
        try:
            with Image.open(Path(__file__).resolve().parent / "VelarisIcon.png") as icon:
                icon.thumbnail((256, 256))
                self.app_icon = ImageTk.PhotoImage(icon)
            self.window.iconphoto(True, self.app_icon)
        except (OSError, tk.TclError):
            pass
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
        self.by_path = {}
        self.by_category = {}
        self.media_keys = {}
        self.photo_cache = OrderedDict()
        self.photo_bytes = 0
        self.photo_budget = 32 * 1024 * 1024
        self.profiles = Profiles()
        self.profile = None
        self.manage_profiles = False
        self.profile_slide = 0
        self.profile_timer = None
        self.journal = None
        self.session_keys = {}
        self.category = "Start"
        self.query = ""
        self.genre_filter = ""
        self.year_filter = ""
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
        self.auto_scan_timer = None
        self.scan_silent = False
        self.play_drive = None
        self.removed_during_play = False
        self.play_focus = None
        self.closing = False
        self.window.protocol("WM_DELETE_WINDOW", self.close)
        self.status = ""
        self.standby = False
        self.render_retry = None
        self.episode_page = 0
        self.episode_page_size = 12
        self.remote = Remote()
        self.ipc_dir = tempfile.TemporaryDirectory(prefix="velaris-")
        self.ipc_path = Path(self.ipc_dir.name)/"mpv.sock"
        self.window.after(80,self.poll_remote)
        self.window.bind("<F10>",lambda _:self.set_standby(not self.standby,True))
        self.render()
        self.poll_devices()
        self.auto_scan_timer = self.window.after(60000, self.auto_scan)

    def set_standby(self, sleeping, notify_tv=False):
        self.standby = sleeping
        if sleeping:
            if self.process is not None:
                player_key(self.ipc_path,"STOP")
            self.window.withdraw()
            if notify_tv: self.remote.send("standby 0")
        else:
            if notify_tv:
                self.remote.send("on 0")
                self.remote.send("as")
            if self.process is None:
                self.window.deiconify()
                self.window.attributes("-fullscreen",True)

    def poll_remote(self):
        if self.closing:
            return
        import queue
        # Schedule before dispatch: modal dialogs run a nested Tk event loop.
        self.window.after(80,self.poll_remote)
        for _ in range(8):
            try: key = self.remote.events.get_nowait()
            except queue.Empty: break
            if key == "CEC_READY": continue
            if key in ("POWER","STANDBY","WAKE","TV_STANDBY","TV_WAKE"):
                sleeping = not self.standby if key == "POWER" else key in ("STANDBY","TV_STANDBY")
                self.set_standby(sleeping,key in ("POWER","STANDBY","WAKE"))
                continue
            if self.standby:
                if key in ("ENTER","HOME"): self.set_standby(False)
                continue
            if self.process is not None:
                player_key(self.ipc_path,key)
            else:
                focus = self.window.focus_get()
                modal = self.window.grab_current()
                if modal is not None and modal != self.window:
                    target = focus if focus is not None else modal
                    sym = {"ENTER":"Return","ESC":"Escape","HOME":"Escape","UP":"Up","DOWN":"Down","LEFT":"Left","RIGHT":"Right"}.get(key)
                    if sym: target.event_generate("<KeyPress-"+sym+">")
                elif key in ("ESC","HOME"):
                    if key == "HOME" and self.profile is not None: self.select("Start")
                    else: self.home()
                elif key == "ENTER": self.activate(None)
                elif key in ("UP","DOWN","LEFT","RIGHT"):
                    self.move(*{"UP":(0,-1),"DOWN":(0,1),"LEFT":(-1,0),"RIGHT":(1,0)}[key])
    def auto_scan(self):
        if self.closing:
            return
        if self.drives and not self.standby and self.window.grab_current() is None and self.process is None and self.scan_task is None:
            self.refresh(silent=True)
        self.auto_scan_timer = self.window.after(60000, self.auto_scan)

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
            self.set_items([m for m in self.items if owner(m.path, previous) in current])
            self.clear_artwork()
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

    def refresh(self, silent=False):
        if self.scan_task is not None or self.process is not None:
            self.scan_pending = True
            return
        self.scan_pending = False
        self.scan_drives = self.drives
        self.scan_silent = silent
        if not silent:
            self.status = "Mediathek wird eingelesen …"
        self.scan_task = self.pool.submit(scan, [d.path for d in self.scan_drives], persistent=True)
        if not silent:
            self.render()
        self.window.after(100, self.check_scan)

    def check_scan(self):
        if self.closing:
            return
        if not self.scan_task.done():
            self.window.after(100, self.check_scan)
            return
        old_status = self.status
        changed = False
        try:
            items, warnings = self.scan_task.result()
            if self.scan_drives == self.drives:
                changed = items != self.items
                if changed:
                    self.set_items(items)
            self.status = "; ".join(warnings[:2])
        except Exception as error:
            self.status = str(error)
        self.scan_task = None
        if self.scan_pending or self.scan_drives != self.drives:
            self.refresh()
            return
        if not self.scan_silent:
            self.offsets.clear()
            self.hero_index = 0
        if self.process is None and (changed or not self.scan_silent or self.status != old_status):
            self.render()

    def set_items(self, items):
        self.items = items
        self.by_path = {m.path: m for m in items}
        self.by_category = {}
        for item in items:
            self.by_category.setdefault(item.category, []).append(item)
        self.media_keys.clear()

    def clear_artwork(self):
        artwork.cache_clear()
        self.photo_cache.clear()
        self.photo_bytes = 0

    def home(self):
        if self.profile is None:
            self.manage_profiles = False
            self.render()
            return
        if self.detail is not None:
            self.close_detail()
        else:
            self.select("Start")

    def select(self, category):
        self.detail = None
        if category != self.category:
            self.query = self.genre_filter = self.year_filter = ""
        self.category = category
        self.hero_index = 0
        self.offsets.clear()
        self.focus_id = "nav:" + category
        self.render()

    def search_dialog(self):
        query = ask(self.window,"Velaris Suche", "Titel, Schauspieler oder Genre:", initialvalue=self.query)
        if query is None:
            return
        self.query = query.strip()
        self.offsets.clear()
        self.hero_index = 0
        self.detail = None
        self.render()

    def filter_dialog(self):
        source = self.items if self.category == "Start" else self.by_category.get(self.category, self.items)
        metas = [m.show_metadata if m.show else m.metadata for m in source]
        genres = sorted({g for m in metas for g in m.genres}, key=str.casefold)
        years = sorted({m.year for m in metas if m.year}, reverse=True)
        genre = ask(self.window,"Genre", "Genre (leer = alle):\n"+", ".join(genres[:25]), initialvalue=self.genre_filter)
        if genre is None:
            return
        year = ask(self.window,"Erscheinungsjahr", "Jahr (leer = alle):\n"+", ".join(years[:25]), initialvalue=self.year_filter)
        if year is None:
            return
        self.genre_filter, self.year_filter = genre.strip(), year.strip()
        self.offsets.clear()
        self.hero_index = 0
        self.detail = None
        self.render()

    def clear_filters(self):
        self.query = self.genre_filter = self.year_filter = ""
        self.offsets.clear()
        self.hero_index = 0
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
        is_nav = key.startswith("nav:")
        is_poster = key.startswith("rail:")
        resting = self.accent() if selected else BG if is_poster else "#292934"
        button = tk.Button(parent, text=text, command=command, bg=resting,
                           fg=BG if selected and self.category!="Start" else "white",
                           activebackground=self.accent(), activeforeground=BG,
                           relief="flat", highlightthickness=3, highlightbackground=BG if is_poster else "#555563",
                           highlightcolor=self.accent(), font=("Sans", 13), takefocus=True, **kwargs)
        button.key = key
        button.in_content = content
        def focused(_):
            self.focus_id = key
            button.configure(highlightbackground="white" if is_poster else self.accent())
            self.reveal(button)
        button.bind("<FocusIn>", focused)
        button.bind("<FocusOut>", lambda _: button.configure(highlightbackground=BG if is_poster else "#555563"))
        self.buttons.append(button)
        return button

    def text(self,parent,text,size=16,muted=False,**kwargs):
        return tk.Label(parent,text=text,font=("Sans",size,"bold" if size>=20 else "normal"),
                        fg=MUTED if muted else THEME.get("text","#ffffff"),bg=BG,**kwargs)

    def photo(self,path,w,h,hero=False,fallback=""):
        try:
            stat = path.stat() if path else None
            stamp = (stat.st_mtime_ns, stat.st_size) if stat else None
        except OSError:
            path, stamp = None, None
        key = (path, stamp, w, h, hero, fallback if path is None else "")
        if key in self.photo_cache:
            image, cost = self.photo_cache.pop(key)
            self.photo_cache[key] = (image, cost)
        else:
            pixels = picture(path,w,h,hero)
            if path is None and fallback:
                pixels = pixels.copy()
                draw = ImageDraw.Draw(pixels)
                draw.rectangle((0,0,w,max(4,h//30)),fill=ACCENT)
                try:
                    font = ImageFont.truetype("DejaVuSans.ttf",max(10,min(20,w//10)))
                    draw.text((8,h//2),fallback[:18],fill="white",font=font)
                except (OSError, UnicodeError):
                    pass
            image = ImageTk.PhotoImage(pixels)
            cost = w * h * 4
            if cost <= self.photo_budget:
                while self.photo_cache and self.photo_bytes + cost > self.photo_budget:
                    _, (_, old_cost) = self.photo_cache.popitem(last=False)
                    self.photo_bytes -= old_cost
                self.photo_cache[key] = (image, cost)
                self.photo_bytes += cost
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
        card_width = max(100,min(196,(width-70)//6))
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
            image = self.photo(m.show_poster or m.poster,card_width,card_height,fallback=self.display_title(m))
            label=self.display_title(m)[:75]
            if name in ("Weiterschauen","Verlauf"):
                state=self.state(m)
                label=(m.metadata.title or m.path.stem)[:65]+("  ✓" if state.get("seen") else "  "+str(int(100*state.get("position",0)/max(1,state.get("duration",0))))+" %")
            card = self.button(row,label,lambda item=m:self.play(item) if name=="Weiterschauen" else self.open_detail(item),
                               "rail:"+name+":"+str(offset+index),True,
                               image=image,compound="top",wraplength=card_width,justify="left")
            card.rail,card.rail_index = name,index
            card.pack(side="left",padx=(0,12),anchor="n")

    def display_title(self, media):
        return title_for(media)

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
        self.episode_page = 0
        self.focus_id = "detail:play"
        self.render()

    def close_detail(self):
        self.detail = None
        self.focus_id = self.detail_origin
        self.render()

    def choose_season(self, season):
        self.season = season
        self.episode_page = 0
        self.focus_id = "season:"+str(season)
        self.render()

    def page_episodes(self, delta):
        self.episode_page = max(0,self.episode_page+delta)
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
        first = next((m for m in queue if self.state(m).get("position",0)>0 and not self.state(m).get("seen")),next((m for m in queue if not self.state(m).get("seen")),queue[0]))
        actions = tk.Frame(info,bg=BG)
        actions.pack(anchor="w",pady=8)
        self.button(actions,"▶  Weiterschauen" if self.state(first).get("position",0)>0 and not self.state(first).get("seen") else "▶  Abspielen",lambda:self.play(first),"detail:play",True,True).pack(side="left",padx=(0,8))
        favorite=self.key_for(media,True) in self.profiles.data[self.profile]["favorites"]
        self.button(actions,"✓ Meine Liste" if favorite else "+ Meine Liste",lambda:self.toggle_favorite(media),"detail:favorite",True).pack(side="left",padx=(0,8))
        if not media.show:
            self.button(actions,"Als ungesehen markieren" if self.state(media).get("seen") else "Als gesehen markieren",lambda:self.mark_seen(media),"detail:seen",True).pack(side="left")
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
            episodes = seasons[self.season]
            self.episode_page = min(self.episode_page, (len(episodes)-1)//self.episode_page_size)
            start = self.episode_page*self.episode_page_size
            end = min(start+self.episode_page_size,len(episodes))
            paging = tk.Frame(self.content,bg=BG)
            paging.pack(fill="x",pady=6)
            self.text(paging,f"Episoden {start+1}–{end} / {len(episodes)}",14,True).pack(side="left")
            if start: self.button(paging,"‹ Vorherige",lambda:self.page_episodes(-1),"episodes:prev",True).pack(side="right",padx=4)
            if end < len(episodes): self.button(paging,"Weitere ›",lambda:self.page_episodes(1),"episodes:next",True).pack(side="right",padx=4)
            for item in episodes[start:end]:
                ep = item.metadata
                title = (f"E{ep.episode}  ·  " if ep.episode is not None else "")+(ep.title or clean_title(item.path.stem))
                row = tk.Frame(self.content,bg=BG)
                row.pack(fill="x",pady=5)
                self.button(row,"▶  "+title,lambda m=item:self.play(m),"episode:"+str(item.path),True,
                            image=self.photo(item.episode_thumb or item.poster or item.backdrop,144,81,fallback=title),compound="left",wraplength=int(width*.55),justify="left").pack(side="left")
                self.button(row,"✓ Gesehen" if self.state(item).get("seen") else "Gesehen markieren",lambda m=item:self.mark_seen(m),"seen:"+str(item.path),True).pack(side="right")
                self.text(row,ep.overview[:350] or (ep.runtime+" Min." if ep.runtime else ""),12,True,
                          wraplength=int(width*.32),justify="left").pack(side="left",padx=15)
        self.text(self.content,"Lokale Metadaten · Offline",12,True).pack(anchor="w",pady=15)

    def key_for(self, item, group=False):
        path = item.show if group and item.show else item.path
        if path not in self.media_keys:
            self.media_keys[path] = media_key(path,owner(item.path,self.drives))
        return self.media_keys[path]

    def state(self, item):
        return self.profiles.data[self.profile]["history"].get(self.key_for(item),{})

    def toggle_favorite(self, item):
        self.profiles.toggle(self.profile,self.key_for(item,True))
        self.render()

    def mark_seen(self, item):
        current=self.state(item)
        self.profiles.record(self.profile,self.key_for(item),current.get("position",0),current.get("duration",0),not current.get("seen",False))
        self.render()

    def choose_profile(self,key):
        self.profile=key
        self.query = self.genre_filter = self.year_filter = ""
        self.manage_profiles=False
        self.select("Start")

    def picker(self):
        self.profile=None
        self.query = self.genre_filter = self.year_filter = ""
        self.detail=None
        self.focus_id=None
        self.manage_profiles=False
        self.render()

    def edit_profile(self,key=None):
        data=self.profiles.data.get(key,{})
        name=ask(self.window,"Profil","Profilname:",initialvalue=data.get("name",""))
        if name is None: return
        avatar=choose(self.window,"Avatar","Avatar auswählen",[("red","Rot"),("blue","Blau"),("sealWhite","Weiße Robbe"),("sealGray","Graue Robbe")],initial=data.get("avatar","red"),photo=self.avatar_photo)
        if avatar is None: return
        try:
            if key: self.profiles.edit(key,name,avatar)
            else: self.profiles.create(name,avatar)
        except ValueError as error:
            messagebox.showwarning("Profil",str(error))
        self.render()

    def delete_profile(self,key):
        if choose(self.window,"Profil löschen","Profil samt Merkliste und Verlauf löschen?",[(False,"Nein"),(True,"Ja, löschen")],initial=False) is not True: return
        try: self.profiles.delete(key)
        except ValueError as error: messagebox.showwarning("Profil",str(error))
        self.render()

    def avatar_photo(self, avatar, size):
        files={"red":"velaris_avatar_red.png","blue":"velaris_avatar_blue.png",
               "sealWhite":"avatar_seal_white.png","sealGray":"avatar_seal_gray.png"}
        here=Path(__file__).resolve().parent
        name=files.get(avatar,files["red"])
        paths=(here/"avatars"/name,here.parent/"tv"/"app"/"src"/"main"/"res"/"drawable"/name)
        source=next((p for p in paths if p.is_file()),None)
        image=picture(source,size,size).copy()
        mask=Image.new("L",(size,size),0)
        ImageDraw.Draw(mask).rounded_rectangle((0,0,size-1,size-1),radius=max(4,size//5),fill=255)
        rounded=Image.new("RGBA",(size,size))
        rounded.paste(image,(0,0),mask)
        photo=ImageTk.PhotoImage(rounded)
        self.images.append(photo)
        return photo

    def profile_view(self):
        old_focus=self.focus_id
        width=self.window.winfo_screenwidth()
        height=self.window.winfo_screenheight()
        scale=min(width/1280,height/720)
        px=lambda n:max(1,round(n*scale))
        rail_color="#0D0D14"
        scene=tk.Frame(self.window,bg=BG)
        scene.pack(fill="both",expand=True)
        rail=tk.Frame(scene,bg=rail_color,width=px(410))
        rail.pack(side="left",fill="y")
        rail.pack_propagate(False)
        hero=tk.Frame(scene,bg="#12121C")
        hero.pack(side="left",fill="both",expand=True)
        self.profile_hero=hero
        inner=tk.Frame(rail,bg=rail_color)
        inner.pack(fill="both",expand=True,padx=(px(42),px(22)),pady=(px(46),px(34)))
        def label(parent,value,size,color="white",bold=False):
            return tk.Label(parent,text=value,bg=rail_color,fg=color,font=("Sans",px(size),"bold" if bold else "normal"),anchor="w",justify="left")
        label(inner,"VELARIS",22,ACCENT,True).pack(fill="x",pady=(0,px(20)))
        heading=label(inner,"Wer schaut gerade?",33,"white",True)
        heading.configure(wraplength=px(346))
        heading.pack(fill="x",pady=(0,px(7)))
        hint="Profil wählen, um es zu bearbeiten" if self.manage_profiles else "Wähle dein Profil"
        label(inner,hint,15,MUTED).pack(fill="x",pady=(0,px(17)))
        # Scroll only the profile column; the cinematic hero never receives focus.
        self.canvas=tk.Canvas(inner,bg=rail_color,highlightthickness=0)
        self.canvas.pack(fill="both",expand=True)
        self.content=tk.Frame(self.canvas,bg=rail_color)
        handle=self.canvas.create_window((0,0),window=self.content,anchor="nw")
        self.content.bind("<Configure>",lambda _:self.canvas.configure(scrollregion=self.canvas.bbox("all")))
        self.canvas.bind("<Configure>",lambda e:self.canvas.itemconfigure(handle,width=e.width))
        for key,data in self.profiles.data.items():
            tile=self.button(self.content,data["name"]+("    ✎" if self.manage_profiles else ""),
                             lambda k=key:self.edit_profile(k) if self.manage_profiles else self.choose_profile(k),
                             "profile:"+key,True,image=self.avatar_photo(data["avatar"],px(68)),compound="left",anchor="w",padx=px(8),pady=px(8))
            tile.configure(bg="#201D2C",activebackground="#353047",font=("Sans",px(17),"bold"),highlightbackground=rail_color)
            def focused(_,widget=tile):
                self.focus_id=widget.key
                widget.configure(bg="#353047",highlightbackground="white",highlightcolor="white")
                self.reveal(widget)
            tile.bind("<FocusIn>",focused)
            tile.bind("<FocusOut>",lambda _,widget=tile:widget.configure(bg="#201D2C",highlightbackground=rail_color))
            tile.pack(fill="x",pady=(0,px(12)))
            if self.manage_profiles:
                self.button(self.content,"Löschen",lambda k=key:self.delete_profile(k),"delete:"+key,True).pack(anchor="e",pady=(0,px(8)))
        if len(self.profiles.data)<5:
            add=self.button(self.content,"＋   Profil hinzufügen",self.edit_profile,"profile:add",True,anchor="w",pady=px(12))
            add.configure(bg=rail_color,fg=MUTED)
            add.pack(fill="x")
        edit=self.button(inner,"✓  Fertig" if self.manage_profiles else "✎  Profile bearbeiten",self.toggle_manage,"profile:manage",pady=px(10))
        edit.pack(fill="x",pady=(px(14),0))
        self.window.update_idletasks()
        target=next((b for b in self.buttons if b.key==old_focus),self.buttons[0])
        target.focus_set()
        self.reveal(target)
        self.render_profile_hero()

    def render_profile_hero(self):
        self.profile_timer=None
        if self.closing or self.profile is not None or not self.profile_hero.winfo_exists():
            return
        hero=self.profile_hero
        for child in hero.winfo_children():
            child.destroy()
        candidates=[m for m in self.grouped(self.items) if m.backdrop][:7]
        if not candidates:
            return
        index=self.profile_slide%len(candidates)
        media=candidates[index]
        width=max(1,hero.winfo_width())
        height=max(1,hero.winfo_height())
        image=picture(media.backdrop,width,height,True).copy()
        mask=Image.new("L",(1,height))
        mask.putdata([int(8+224*(y/max(1,height-1))**3) for y in range(height)])
        image=Image.composite(Image.new("RGB",(width,height),BG),image,mask.resize((width,height)))
        self.hero_photo=ImageTk.PhotoImage(image)
        tk.Label(hero,image=self.hero_photo,bd=0).place(x=0,y=0,relwidth=1,relheight=1)
        meta=media.show_metadata if media.show else media.metadata
        info=tk.Frame(hero,bg=BG)
        info.place(relx=.06,rely=.91,relwidth=.86,anchor="sw")
        tk.Label(info,text="JETZT AUF VELARIS",fg=ACCENT,bg=BG,font=("Sans",13,"bold")).pack(anchor="w")
        self.text(info,self.display_title(media)[:120],39,wraplength=int(width*.83),justify="left").pack(anchor="w",pady=8)
        if meta.year: self.text(info,meta.year,15,True).pack(anchor="w")
        if meta.overview: self.text(info,meta.overview[:300],16,True,wraplength=int(width*.83),justify="left").pack(anchor="w",pady=8)
        self.text(info,"  ".join("●" if i==index else "○" for i in range(len(candidates))),18).pack(anchor="w",pady=12)
        if len(candidates)>1:
            self.profile_slide+=1
            self.profile_timer=self.window.after(8500,self.render_profile_hero)

    def toggle_manage(self):
        self.manage_profiles=not self.manage_profiles
        self.render()

    def collect_journal(self):
        if self.journal is None: return
        try:
            latest={}
            for line in self.journal.read_text(encoding="utf-8").splitlines():
                try:
                    entry=json.loads(line)
                    key=self.session_keys.get(entry["path"])
                    if key: latest[key]=entry
                except (ValueError,KeyError,TypeError): continue
            for key,entry in latest.items():
                self.profiles.record(self.profile,key,entry["position"],entry["duration"],entry.get("seen"))
        except OSError:
            pass
        finally:
            self.journal.unlink(missing_ok=True)
            self.journal=None
            self.session_keys={}

    def retry_render(self):
        self.render_retry = None
        self.render()

    def render(self):
        if self.closing:
            return
        if self.window.grab_current() is not None:
            if self.render_retry is None:
                self.render_retry = self.window.after(250,self.retry_render)
            return
        if self.render_retry is not None:
            self.window.after_cancel(self.render_retry)
            self.render_retry = None
        if self.profile_timer is not None:
            self.window.after_cancel(self.profile_timer)
            self.profile_timer=None
        old_focus = self.focus_id
        for widget in self.window.winfo_children():
            widget.destroy()
        self.buttons.clear()
        self.images.clear()
        self.rails.clear()
        if self.profile is None:
            self.profile_view()
            return
        width = max(320,self.window.winfo_screenwidth()-64)
        header = tk.Frame(self.window,bg=BG)
        header.pack(fill="x",padx=32,pady=(12,4))
        tk.Label(header,text="VELARIS",font=("Sans",25,"bold"),fg=self.accent(),bg=BG).pack(side="left")
        self.text(header,f"HDMI  ·  OFFLINE  ·  {len(self.drives)} USB",11,True).pack(side="left",padx=12)
        self.button(header,"↻  USB",self.refresh,"usb").pack(side="right")
        self.button(header,"Filter",self.filter_dialog,"filter").pack(side="right",padx=4)
        self.button(header,"Suche",self.search_dialog,"search").pack(side="right",padx=4)
        self.button(header,self.profiles.data[self.profile]["name"][:20],self.picker,"profiles").pack(side="right",padx=8)
        nav = tk.Frame(self.window,bg=BG)
        nav.pack(fill="x",padx=32,pady=(0,8))
        for cat in ["Start", *CATEGORIES.values(),"Meine Liste","Verlauf"]:
            self.button(nav,cat,lambda c=cat:self.select(c),"nav:"+cat,selected=cat==self.category).pack(side="left",padx=(0,3))
        self.canvas = tk.Canvas(self.window,bg=BG,highlightthickness=0)
        self.canvas.pack(fill="both",expand=True,padx=32)
        self.content = tk.Frame(self.canvas,bg=BG)
        handle = self.canvas.create_window((0,0),window=self.content,anchor="nw")
        self.content.bind("<Configure>",lambda _:self.canvas.configure(scrollregion=self.canvas.bbox("all")))
        self.canvas.bind("<Configure>",lambda e:self.canvas.itemconfigure(handle,width=e.width))
        self.canvas.bind("<MouseWheel>",lambda e:self.canvas.yview_scroll(-1 if e.delta>0 else 1,"units"))
        media = self.items if self.category == "Start" else self.by_category.get(self.category, [])
        if self.category=="Meine Liste":
            media=[m for m in self.items if self.key_for(m,True) in self.profiles.data[self.profile]["favorites"]]
        if self.category=="Verlauf":
            media=sorted([m for m in self.items if self.state(m)],key=lambda m:self.state(m).get("updated",0),reverse=True)
        filtering = bool(self.query or self.genre_filter or self.year_filter)
        if filtering:
            media = [m for m in media if matches(m,self.query,self.genre_filter,self.year_filter)]
            self.text(self.content," · ".join(v for v in (self.query,self.genre_filter,self.year_filter) if v),16,True).pack(anchor="w")
            self.button(self.content,"Filter zurücksetzen",self.clear_filters,"filter:clear",True).pack(anchor="w",pady=6)
        if self.status:
            self.text(self.content,self.status,14,True,wraplength=width).pack(anchor="w",pady=8)
        selected = self.by_path.get(self.detail)
        if self.detail is not None and selected is None:
            self.detail = None
        if selected is not None:
            self.detail_view(selected,width)
        elif media:
            if self.category!="Verlauf": media = self.grouped(media)
            if not filtering:
                self.hero(media,width,max(240,min(520,int(self.window.winfo_screenheight()*.46))))
            if filtering:
                self.add_rail("Suchergebnisse",media,width)
            elif self.category=="Start":
                resume=sorted([m for m in self.items if self.state(m).get("position",0)>0 and not self.state(m).get("seen")],key=lambda m:self.state(m).get("updated",0),reverse=True)
                self.add_rail("Weiterschauen",resume,width)
                self.add_rail("Meine Liste",[m for m in media if self.key_for(m,True) in self.profiles.data[self.profile]["favorites"]],width)
                for cat in CATEGORIES.values():
                    self.add_rail(cat,self.grouped(self.by_category.get(cat, [])),width)
            else:
                self.add_rail(self.category,media,width)
        elif filtering:
            self.text(self.content,"Keine passenden Medien",26).pack(pady=(70,12))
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
        if self.standby or self.process is not None or (self.scan_task is not None and not self.scan_silent):
            return
        if not media.path.is_file():
            messagebox.showwarning("Velaris", "Datenträger nicht verfügbar. Bitte aktualisieren.")
            return
        self.play_focus = self.window.focus_get()
        self.play_drive = owner(media.path, self.drives)
        self.removed_during_play = False
        try:
            folder=self.profiles.root/self.profile
            resume=folder/"resume"
            resume.mkdir(parents=True,exist_ok=True)
            self.journal=folder/"session.jsonl"
            self.journal.unlink(missing_ok=True)
            self.session_keys={str(m.path):self.key_for(m) for m in episode_queue(media,self.items,self.play_drive)}
            self.ipc_path.unlink(missing_ok=True)
            args = command(media, self.items, self.play_drive,resume_dir=resume,journal=self.journal)
            args.insert(1,"--input-ipc-server="+str(self.ipc_path))
            self.process = subprocess.Popen(args)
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
            self.collect_journal()
            if not self.standby:
                self.window.deiconify()
                self.window.attributes("-fullscreen",True)
            if self.play_focus is not None and self.play_focus.winfo_exists():
                self.play_focus.focus_set()
            self.play_drive = None
            if self.removed_during_play:
                self.removed_during_play = False
                if not self.standby:
                    messagebox.showwarning("Velaris", "USB-Datenträger wurde entfernt.")
            elif status != 0 and not self.standby:
                messagebox.showerror("Velaris", "Wiedergabe fehlgeschlagen. Prüfe Datei, Codec und USB-Verbindung.")
            if self.scan_pending:
                self.refresh()
            else:
                self.render()

    def close(self):
        self.closing = True
        self.remote.close()
        if self.render_retry is not None:
            self.window.after_cancel(self.render_retry)
        if self.auto_scan_timer is not None:
            self.window.after_cancel(self.auto_scan_timer)
        if self.process is not None and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        self.collect_journal()
        self.device_pool.shutdown(wait=False, cancel_futures=True)
        self.pool.shutdown(wait=False, cancel_futures=True)
        self.clear_artwork()
        self.ipc_dir.cleanup()
        self.window.destroy()

if __name__ == "__main__":
    App().window.mainloop()
