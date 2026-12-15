"""Modal keyboard usable by arrows, Enter, Escape or physical typing."""
import tkinter as tk

def ask(parent,title,prompt,initialvalue=""):
    dialog=tk.Toplevel(parent)
    dialog.title(title)
    dialog.configure(bg="#08080d")
    dialog.transient(parent)
    dialog.resizable(False,False)
    value=tk.StringVar(dialog,value=initialvalue)
    result=[None]
    tk.Label(dialog,text=prompt,bg="#08080d",fg="white",wraplength=620,font=("Sans",15)).pack(padx=16,pady=12)
    tk.Label(dialog,textvariable=value,bg="#15151b",fg="white",font=("Sans",20),width=36).pack(padx=16,pady=8)
    panel=tk.Frame(dialog,bg="#08080d")
    panel.pack(padx=16,pady=16)
    rows=["ABCDEFGHIJ","KLMNOPQRST","UVWXYZÄÖÜß","0123456789",["Leer","⌫","Fertig","Abbruch"]]
    widgets=[]
    def finish(ok):
        if ok: result[0]=value.get()
        dialog.destroy()
    def apply(key):
        if key=="Fertig": finish(True)
        elif key=="Abbruch": finish(False)
        elif key=="⌫": value.set(value.get()[:-1])
        elif len(value.get())<200: value.set(value.get()+(" " if key=="Leer" else key))
    for y,row in enumerate(rows):
        line=[]
        for x,key in enumerate(row):
            b=tk.Button(panel,text=key,command=lambda k=key:apply(k),font=("Sans",15),fg="white",bg="#202026",highlightthickness=3,highlightcolor="#7c5cfc",width=4 if y<4 else 7)
            b.grid(row=y,column=x,columnspan=1 if y<4 else 2,padx=2,pady=2,sticky="ew")
            line.append(b)
        widgets.append(line)
    def move(dx,dy):
        focus=dialog.focus_get()
        y,x=next(((y,x) for y,row in enumerate(widgets) for x,b in enumerate(row) if b==focus),(0,0))
        yy=max(0,min(len(widgets)-1,y+dy))
        xx=max(0,min(len(widgets[yy])-1,x+dx))
        widgets[yy][xx].focus_set()
        return "break"
    def enter(event):
        focus=dialog.focus_get()
        if isinstance(focus,tk.Button): focus.invoke()
        return "break"
    def typed(event):
        if event.keysym=="BackSpace": apply("⌫")
        elif event.char and event.char.isprintable() and len(value.get())<200: value.set(value.get()+event.char)
    for key,dx,dy in [("Left",-1,0),("Right",1,0),("Up",0,-1),("Down",0,1)]:
        dialog.bind("<"+key+">",lambda e,x=dx,y=dy:move(x,y))
    dialog.bind("<Return>",enter)
    dialog.bind("<Escape>",lambda e:finish(False))
    dialog.bind("<KeyPress>",typed)
    dialog.protocol("WM_DELETE_WINDOW",lambda:finish(False))
    dialog.grab_set()
    widgets[0][0].focus_set()
    parent.wait_window(dialog)
    return result[0]
