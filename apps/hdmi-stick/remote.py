"""Optional libCEC bridge. No root privileges or network listener."""
import os
import re
import json
import queue
import shutil
import socket
import subprocess
import threading

KEYS = {0x00:"ENTER",0x01:"UP",0x02:"DOWN",0x03:"LEFT",0x04:"RIGHT",
        0x09:"HOME",0x0d:"ESC",0x44:"PLAY",0x45:"STOP",0x46:"PAUSE",
        0x48:"REWIND",0x49:"FORWARD",0x4b:"NEXT",0x4c:"PREVIOUS",
        0x60:"PLAY",0x61:"PAUSE",0x64:"STOP"}
def parse_key(line):
    match = re.search(r"key pressed:.*?\(([0-9a-f]{1,2})\)",line,re.I)
    return KEYS.get(int(match[1],16)) if match else None

class Remote:
    def __init__(self):
        self.events = queue.Queue(maxsize=64)
        self.process = None
        self.closed = False
        if os.environ.get("VELARIS_CEC","1") == "0" or not shutil.which("cec-client"):
            return
        try:
            self.process = subprocess.Popen(["cec-client","-t","p","-d","8"],
                stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
                text=True,bufsize=1)
        except OSError:
            return
        threading.Thread(target=self.read,daemon=True).start()

    def read(self):
        for line in self.process.stdout:
            key = parse_key(line)
            if key and not self.closed:
                try: self.events.put_nowait(key)
                except queue.Full: pass

    def send(self, command):
        if self.process and self.process.poll() is None:
            try:
                self.process.stdin.write(command+"\n")
                self.process.stdin.flush()
            except (OSError,ValueError): pass

    def close(self):
        self.closed = True
        if self.process and self.process.poll() is None:
            self.process.terminate()
            try: self.process.wait(timeout=1)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()

def player_key(path,key):
    commands = {"PLAY":["set","pause",False],"PAUSE":["set","pause",True],
                "STOP":["quit-watch-later"],"HOME":["quit-watch-later"],
                "REWIND":["seek",-10,"relative"],"FORWARD":["seek",10,"relative"],
                "NEXT":["playlist-next","weak"],"PREVIOUS":["playlist-prev","weak"]}
    command = commands.get(key,["keypress",key])
    try:
        with socket.socket(socket.AF_UNIX,socket.SOCK_STREAM) as conn:
            conn.settimeout(.05)
            conn.connect(str(path))
            conn.sendall((json.dumps({"command":command})+"\n").encode())
        return True
    except OSError:
        return False
