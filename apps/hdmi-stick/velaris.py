#!/usr/bin/env python3
"""Velaris HDMI prototype: local library, TV navigation, native mpv playback."""
import subprocess
import tkinter as tk
from tkinter import messagebox
from concurrent.futures import ThreadPoolExecutor
from PIL import Image, ImageTk, ImageOps
from library import scan, CATEGORIES

BG, SURFACE, ACCENT = "#08080d", "#191923", "#7c5cfc"

class App:
    def __init__(self):
        self.window = tk.Tk()
        self.window.title("Velaris HDMI")
        self.window.configure(bg=BG)
        self.window.attributes("-fullscreen", True)
        self.window.bind("<Escape>", lambda _: self.home())
        self.window.bind("<F11>", lambda _: self.window.attributes("-fullscreen", not self.window.attributes("-fullscreen")))
        self.window.bind("<Control-q>", lambda _: self.close())
        self.window.bind("<Left>", lambda _: self.move(-1))
        self.window.bind("<Right>", lambda _: self.move(1))
        self.window.bind("<Up>", lambda _: self.move(-self.columns))
        self.window.bind("<Down>", lambda _: self.move(self.columns))
        self.window.bind("<Return>", self.activate)
        self.items = []
        self.category = "Start"
        self.page = 0
        self.columns = 5
        self.buttons = []
        self.images = []
        self.process = None
        self.pool = ThreadPoolExecutor(max_workers=1)
        self.scan_task = None
        self.play_focus = None
        self.closing = False
        self.window.protocol("WM_DELETE_WINDOW", self.close)
        self.refresh()

    def refresh(self):
        if self.scan_task is not None or self.process is not None:
            return
        self.status = "Mediathek wird eingelesen …"
        self.render()
        self.scan_task = self.pool.submit(scan)
        self.window.after(100, self.check_scan)

    def check_scan(self):
        if self.closing:
            return
        if not self.scan_task.done():
            self.window.after(100, self.check_scan)
            return
        try:
            self.items, warnings = self.scan_task.result()
            self.status = "; ".join(warnings[:2])
        except Exception as error:
            self.status = str(error)
        self.scan_task = None
        self.page = 0
        self.render()

    def home(self):
        self.category = "Start"
        self.page = 0
        self.render()

    def select(self, category):
        self.category = category
        self.page = 0
        self.render()

    def move(self, offset):
        if self.process is not None or not self.buttons:
            return
        focused = self.window.focus_get()
        index = self.buttons.index(focused) if focused in self.buttons else 0
        self.buttons[max(0,min(len(self.buttons)-1,index+offset))].focus_set()
        return "break"

    def activate(self, _):
        focus = self.window.focus_get()
        if isinstance(focus, tk.Button):
            focus.invoke()
        return "break"

    def button(self, parent, text, command, **kwargs):
        button = tk.Button(parent, text=text, command=command, bg=SURFACE, fg="white",
                           activebackground=ACCENT, activeforeground="white", relief="flat",
                           highlightthickness=3, highlightbackground=BG, highlightcolor=ACCENT,
                           font=("Sans", 14), takefocus=True, **kwargs)
        button.bind("<FocusIn>", lambda _: button.configure(bg=ACCENT))
        button.bind("<FocusOut>", lambda _: button.configure(bg=SURFACE))
        self.buttons.append(button)
        return button

    def render(self):
        for widget in self.window.winfo_children():
            widget.destroy()
        self.buttons.clear()
        self.images.clear()
        header = tk.Frame(self.window, bg=BG)
        header.pack(fill="x", padx=35, pady=20)
        tk.Label(header,text="VELARIS  /  HDMI",font=("Sans",24,"bold"),fg=ACCENT,bg=BG).pack(side="left")
        self.button(header,"USB aktualisieren",self.refresh).pack(side="right")
        nav = tk.Frame(self.window,bg=BG)
        nav.pack(fill="x",padx=35)
        for cat in ["Start", *CATEGORIES.values()]:
            self.button(nav,cat,lambda c=cat:self.select(c)).pack(side="left",padx=3)
        media = [m for m in self.items if self.category=="Start" or m.category==self.category]
        tk.Label(self.window,text=self.category+"  ·  "+str(len(media))+" lokale Videos",font=("Sans",22,"bold"),fg="white",bg=BG).pack(anchor="w",padx=40,pady=20)
        if self.status and media:
            tk.Label(self.window,text=self.status,fg="#cccccc",bg=BG,wraplength=800).pack()
        if not media:
            tk.Label(self.window,text=self.status or "USB-Stick anschließen und USB aktualisieren wählen.",fg="white",bg=BG,font=("Sans",18)).pack(pady=60)
        grid = tk.Frame(self.window,bg=BG)
        grid.pack(fill="both",expand=True,padx=35)
        width = self.window.winfo_screenwidth()
        height = self.window.winfo_screenheight()
        self.columns = max(3,min(7,width//190))
        card_height = max(90,min(220,(height-250)//2-65))
        card_width = max(60,int(card_height*2/3))
        size = self.columns * 2
        self.page = min(self.page,max(0,(len(media)-1)//size))
        for index,m in enumerate(media[self.page*size:(self.page+1)*size]):
            image = None
            if m.poster:
                try:
                    with Image.open(m.poster) as source:
                        image = ImageTk.PhotoImage(ImageOps.fit(source.convert("RGB"),(card_width,card_height)))
                    self.images.append(image)
                except (OSError,ValueError,Image.DecompressionBombError):
                    pass
            label = m.path.stem[:65]
            kwargs = {"image":image,"compound":"top"} if image else {"height":4,"width":12}
            self.button(grid,label,lambda item=m:self.play(item),wraplength=card_width+20,**kwargs).grid(row=index//self.columns,column=index%self.columns,padx=5,pady=5,sticky="nsew")
        for col in range(self.columns):
            grid.columnconfigure(col,weight=1)
        footer = tk.Frame(self.window,bg=BG)
        footer.pack(fill="x",padx=35,pady=10)
        if self.page:
            self.button(footer,"‹ Vorherige",lambda:self.change_page(-1)).pack(side="left")
        if (self.page+1)*size<len(media):
            self.button(footer,"Nächste ›",lambda:self.change_page(1)).pack(side="right")
        if self.buttons:
            self.buttons[0].focus_set()

    def change_page(self, delta):
        self.page += delta
        self.render()

    def play(self, media):
        if self.process is not None:
            return
        if not media.path.is_file():
            messagebox.showwarning("Velaris", "Datenträger nicht verfügbar. Bitte aktualisieren.")
            return
        self.play_focus = self.window.focus_get()
        try:
            self.process = subprocess.Popen(["mpv","--fullscreen","--no-terminal","--no-config","--save-position-on-quit","--resume-playback=yes","--hwdec=auto-safe","--",str(media.path)])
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
            if status != 0:
                messagebox.showerror("Velaris", "Wiedergabe fehlgeschlagen. Prüfe Datei, Codec und USB-Verbindung.")

    def close(self):
        self.closing = True
        if self.process is not None and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        self.pool.shutdown(wait=False, cancel_futures=True)
        self.window.destroy()

if __name__ == "__main__":
    App().window.mainloop()
