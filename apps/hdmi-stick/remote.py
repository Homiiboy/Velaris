"""Optional libCEC bridge. No root privileges or network listener."""
import os
import re
import json
import queue
import shutil
import socket
import subprocess
import threading
import time

KEYS = {0x00:"ENTER",0x01:"UP",0x02:"DOWN",0x03:"LEFT",0x04:"RIGHT",
        0x09:"HOME",0x0d:"ESC",0x44:"PLAY",0x45:"STOP",0x46:"PAUSE",
        0x48:"REWIND",0x49:"FORWARD",0x4b:"NEXT",0x4c:"PREVIOUS",0x6a:"PLAY_PAUSE",
        0x40:"POWER",0x6b:"POWER",0x6c:"STANDBY",0x6d:"WAKE",
        0x60:"PLAY",0x61:"PAUSE",0x64:"STOP"}
def parse_key(line):
    match = re.search(r"key pressed:.*?\(([0-9a-f]{1,2})\)",line,re.I)
    return KEYS.get(int(match[1],16)) if match else None

def parse_event(line):
    key = parse_key(line)
    if key:
        return key
    # Incoming CEC traffic: TV standby or TV routing/stream-path activity.
    frame = re.search(r">>\s+([0-9a-f]{2}):([0-9a-f]{2})(?::[0-9a-f:]+)?\s*$",line,re.I)
    if frame and frame[1][0] == "0":
        if frame[2].lower() == "36": return "TV_STANDBY"
        if frame[2].lower() == "04": return "TV_WAKE"
    return None

class Remote:
    def __init__(self):
        self.events = queue.Queue(maxsize=64)
        self.process = None
        self.closed = False
        self.stop = threading.Event()
        self.lock = threading.Lock()
        self.ready = False
        self.active_requested = os.environ.get("VELARIS_CEC_ACTIVE") == "1"
        self.worker = None
        if os.environ.get("VELARIS_CEC","1") != "0":
            self.worker = threading.Thread(target=self.run,daemon=True)
            self.worker.start()

    def emit(self,key):
        if not self.closed:
            try: self.events.put_nowait(key)
            except queue.Full: pass

    def run(self):
        delay = 2
        while not self.stop.is_set():
            process = None
            try:
                executable = shutil.which("cec-client")
                if not executable:
                    self.stop.wait(15)
                    continue
                args = [executable,"-t","p","-d","31"]
                if os.environ.get("VELARIS_CEC_ADAPTER"):
                    args.append(os.environ["VELARIS_CEC_ADAPTER"])
                with self.lock:
                    if self.closed: return
                    process = subprocess.Popen(args,stdin=subprocess.PIPE,stdout=subprocess.PIPE,
                        stderr=subprocess.STDOUT,text=True,bufsize=1)
                    self.process = process
                    self.ready = False
                started = time.monotonic()
                for line in process.stdout:
                    if self.stop.is_set(): break
                    if "waiting for input" in line.lower():
                        with self.lock:
                            self.ready = True
                        self.emit("CEC_READY")
                        if self.active_requested: self.send("as")
                    key = parse_event(line)
                    if key: self.emit(key)
                if time.monotonic()-started > 30: delay = 2
            except (OSError,ValueError):
                pass
            finally:
                with self.lock:
                    self.ready = False
                    if self.process is process: self.process = None
                    if process is not None:
                        if process.poll() is None: process.terminate()
                        try: process.wait(timeout=1)
                        except subprocess.TimeoutExpired:
                            process.kill()
                            process.wait()
                        process.stdin.close()
                        process.stdout.close()
            if self.stop.wait(delay): break
            delay = min(delay*2,30)

    def send(self, command):
        if command not in ("as","on 0","standby 0"): return False
        with self.lock:
            if self.ready and self.process and self.process.poll() is None:
                try:
                    self.process.stdin.write(command+"\n")
                    self.process.stdin.flush()
                    return True
                except (OSError,ValueError): pass
        return False

    def close(self):
        self.closed = True
        self.stop.set()
        with self.lock:
            if self.process and self.process.poll() is None:
                self.process.terminate()
        if self.worker: self.worker.join(timeout=2)


def player_key(path,key):
    commands = {"PLAY_PAUSE":["cycle","pause"],"PLAY":["set","pause",False],"PAUSE":["set","pause",True],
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
