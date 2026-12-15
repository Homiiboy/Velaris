local mp = require "mp"
local assdraw = require "mp.assdraw"
local utils = require "mp.utils"
local overlay = mp.create_osd_overlay("ass-events")
local visible, selected, menu, menu_index = true, 8, nil, 1
local timer
local focus_changed=0
local previous_selected=8
local actions = {}
local function safe(value)
    return tostring(value or ""):gsub("\\", "/"):gsub("{", "("):gsub("}", ")"):gsub("[\r\n]", " ")
end
local function clock(seconds)
    local s = math.max(0, math.floor(tonumber(seconds) or 0))
    if s>=3600 then return string.format("%d:%02d:%02d",math.floor(s/3600),math.floor(s/60)%60,s%60) end
    return string.format("%02d:%02d",math.floor(s/60),s%60)
end
local function text(a,x,y,size,value,color,alignment,alpha,bold,glow)
    a:new_event()
    a:append(string.format("{\\an%d\\pos(%.0f,%.0f)\\fnRoboto\\fs%.2f\\b%d\\bord0\\shad0\\blur%.1f\\1c&H%s&\\1a&H%s&}",alignment or 7,x,y,size,bold and 1 or 0,0,color or "FFFFFF",alpha or "00"))
    if glow then
        a:append("{\\bord1.5\\3c&H000000&\\3a&H55&\\blur1.2}")
    end
    a:append(safe(value))
end
local function shape(a,x,y,scale,path,alpha)
    a:new_event()
    a:append(string.format("{\\an7\\pos(%.2f,%.2f)\\fscx%.2f\\fscy%.2f\\bord0\\shad0\\1c&HFFFFFF&\\1a&H%s&\\p1}",x-12*scale,y-12*scale,scale*100,scale*100,alpha))
    a:append(path)
    a:append("{\\p0}")
end
-- Material/Media3-style 24-unit silhouettes, not font-dependent playback glyphs.
local icons={
    previous="m 6 6 l 8 6 8 18 6 18 m 9 12 l 19 5 19 19",
    next="m 16 6 l 18 6 18 18 16 18 m 5 5 l 15 12 5 19",
    play="m 8 5 l 19 12 8 19",
    pause="m 6 5 l 10 5 10 19 6 19 m 14 5 l 18 5 18 19 14 19",
    rewind="m 12 3 l 12 1 6 6 12 11 12 7 b 17 7 20 10 20 15 b 20 19 17 22 12 22 b 7 22 4 19 4 15 l 2 15 b 2 21 6 24 12 24 b 19 24 22 20 22 15 b 22 8 18 3 12 3",
    forward="m 12 3 l 12 1 18 6 12 11 12 7 b 7 7 4 10 4 15 b 4 19 7 22 12 22 b 17 22 20 19 20 15 l 22 15 b 22 21 18 24 12 24 b 5 24 2 20 2 15 b 2 8 6 3 12 3",
}
local function focus_scale(i)
    local elapsed=math.min(1,math.max(0,(mp.get_time()-focus_changed)/0.13))
    if i==selected then return 1+0.10*elapsed end
    if i==previous_selected then return 1.10-0.10*elapsed end
    return 1
end
local function choose(i)
    if i~=selected then previous_selected=selected; selected=i; focus_changed=mp.get_time() end
end
local function rect(a,x,y,w,h,color,alpha)
    a:new_event()
    a:append("{\\an7\\pos(0,0)\\bord0\\shad0\\1c&H"..color.."&\\1a&H"..(alpha or "00").."&}")
    a:draw_start()
    a:rect_cw(x,y,x+w,y+h)
    a:draw_stop()
end
local function quit() mp.commandv("quit-watch-later") end
local function seek(delta) mp.commandv("seek",delta,"relative","exact") end
local function track_menu(kind)
    local entries = {}
    if kind == "sub" then
        entries[#entries+1] = {label="Aus", run=function() mp.set_property("sid","no") end}
    end
    for _,track in ipairs(mp.get_property_native("track-list",{}) or {}) do
        if track.type == kind then
            local id = track.id
            local label = (track.selected and "✓  " or "")..(track.title or track.lang or ("Spur "..id))
            if track.lang and track.title then label = label.." · "..track.lang end
            entries[#entries+1] = {label=label,run=function() mp.set_property(kind=="audio" and "aid" or "sid",tostring(id)) end}
        end
    end
    return entries
end
local function episode_menu()
    local entries = {}
    local current = mp.get_property_number("playlist-pos",0)
    for i,item in ipairs(mp.get_property_native("playlist",{}) or {}) do
        local index = i-1
        local _,filename = utils.split_path(item.filename or "")
        entries[#entries+1] = {label=(index==current and "✓  " or "")..(filename or "Episode"),run=function()
            mp.commandv("write-watch-later-config")
            mp.set_property_number("playlist-pos",index)
        end}
    end
    return entries
end
local function open_menu(title,entries)
    if #entries==0 then entries={{label="Keine verfügbaren Spuren",run=function() end}} end
    entries[#entries+1]={label="Schließen",run=function() end}
    menu={title=title,entries=entries}
    menu_index=1
end
local function speed_menu()
    local entries={}
    for _,rate in ipairs({0.5,0.75,1,1.25,1.5,2}) do
        local value=rate
        entries[#entries+1]={label=tostring(value).."x",run=function() mp.set_property_number("speed",value) end}
    end
    open_menu("Geschwindigkeit",entries)
end
local function next_episode()
    if mp.get_property_number("playlist-pos",0)+1 < mp.get_property_number("playlist-count",1) then
        mp.commandv("write-watch-later-config")
        mp.commandv("playlist-next","weak")
    end
end
local function combined_tracks()
    local entries=track_menu("sub")
    entries[1].label="Untertitel aus"
    local result={entries[1]}
    for _,entry in ipairs(track_menu("audio")) do
        entry.label="Audio: "..entry.label; result[#result+1]=entry
    end
    for i=2,#entries do
        entries[i].label="Untertitel: "..entries[i].label; result[#result+1]=entries[i]
    end
    open_menu("Audio & Untertitel",result)
end
local function quality_menu()
    local params=mp.get_property_native("video-params",{}) or {}
    local resolution=tostring(params.w or "?").." × "..tostring(params.h or "?")
    open_menu("Wiedergabequalität",{
        {label="Original · "..resolution,run=function() end},
        {label="Geschwindigkeit",run=speed_menu},
    })
end
actions={
    {label="↶ 10s",x=740,y=102,run=function() seek(-10) end},
    {label="10s ↷",x=815,y=102,run=function() seek(10) end},
    {label="Audio / Untertitel",x=932,y=102,run=combined_tracks},
    {label="Episoden",x=1060,y=102,run=function() open_menu("Episoden auswählen",episode_menu()) end},
    {label="⚙ Qualität",x=1180,y=102,run=quality_menu},
    {label="|‹",x=490,y=596,run=function() mp.commandv("playlist-prev","weak") end},
    {label="↶ 10",x=565,y=596,run=function() seek(-10) end},
    {label=function() return mp.get_property_bool("pause",false) and "▶" or "Ⅱ" end,x=640,y=596,run=function() mp.commandv("cycle","pause") end},
    {label="10 ↷",x=715,y=596,run=function() seek(10) end},
    {label="›|",x=790,y=596,run=next_episode},
    {label="▶  Nächste Folge",x=1028,y=493,run=next_episode},
}
local function upcoming()
    local remaining=mp.get_property_number("duration",0)-mp.get_property_number("time-pos",0)
    return remaining>0 and remaining<=90 and mp.get_property_number("playlist-pos",0)+1<mp.get_property_number("playlist-count",1)
end
local function available(i)
    local index=mp.get_property_number("playlist-pos",0)
    local count=mp.get_property_number("playlist-count",1)
    if i==4 then return count>1 end
    if i==6 then return index>0 end
    if i==10 then return index+1<count end
    return i~=11 or upcoming()
end
local function render()
    local a=assdraw.ass_new()
    local w,h=1280,720
    local duration=mp.get_property_number("duration",0)
    local pos=mp.get_property_number("time-pos",0)
    -- TV APK reference: white, 53% watermark; 85% resting/40% disabled
    -- controls, 100% focused; 1.10 scale over 130 ms; no individual fill.
    text(a,28,18,15,"VELARIS","FFFFFF",7,"77",true)
    if visible then
        for i=0,15 do rect(a,0,h-180+i*12,w,12,"000000",string.format("%02X",math.max(15,220-i*13))) end
        rect(a,48,650,1184,4,"FFFFFF","99")
        if duration>0 then
            local progress=1184*math.min(1,math.max(0,pos/duration))
            rect(a,48,650,progress,4,"FFFFFF")
            local x=48+progress
            shape(a,x,652,0.65,"m 12 4 b 16.4 4 20 7.6 20 12 b 20 16.4 16.4 20 12 20 b 7.6 20 4 16.4 4 12 b 4 7.6 7.6 4 12 4","00")
        end
        text(a,48,662,19,mp.get_property("filename/no-ext",""),"FFFFFF",7,"00",true,true)
        text(a,1232,662,16,duration>0 and clock(pos).." / "..clock(duration) or clock(pos),"FFFFFF",9,"00",true,true)
        for i,action in ipairs(actions) do
            if i~=11 then
                local scale=focus_scale(i)
                local alpha=not available(i) and "99" or (i==selected and "00" or "26")
                if i<=5 then
                    text(a,action.x,action.y,14*scale,action.label,"FFFFFF",5,alpha,true,true)
                else
                    local icon=i==6 and "previous" or i==7 and "rewind" or i==8 and (mp.get_property_bool("pause",false) and "play" or "pause") or i==9 and "forward" or "next"
                    shape(a,action.x,action.y,1.5*scale,icons[icon],alpha)
                    if i==7 or i==9 then text(a,action.x,action.y+3,10*scale,"10","FFFFFF",5,alpha,true) end
                end
            end
        end
    end
    if selected==11 and not upcoming() then choose(8) end
    if upcoming() then
        local remaining=math.ceil(duration-pos)
        local playlist=mp.get_property_native("playlist",{}) or {}
        local item=playlist[mp.get_property_number("playlist-pos",0)+2]
        local _,filename=utils.split_path(item and item.filename or "")
        local label=(filename or ""):gsub("%.[^%.]+$","")
        if label=="" then label="Jetzt weiterschauen" end
        text(a,1028,482,17*focus_scale(11),"▶  Nächste Folge","FFFFFF",5,selected==11 and "00" or "26",false,true)
        text(a,1028,505,17*focus_scale(11),label.." · "..remaining.."s","FFFFFF",5,selected==11 and "00" or "26",false,true)
    end
    if menu then
        rect(a,345,145,590,430,"202027","00")
        text(a,375,170,26,menu.title)
        local first=math.max(1,math.min(menu_index-4,#menu.entries-6))
        for i=first,math.min(first+6,#menu.entries) do
            local label=menu.entries[i].label
            -- Let libass wrap long labels rather than cutting UTF-8 bytes.
            if #label>130 then label=label:gsub("([%w%p ]+)$",function(t) return #t>100 and t:sub(1,97).."..." or t end) end
            if i==menu_index then rect(a,365,218+(i-first)*42,550,40,"454545") end
            text(a,375,223+(i-first)*42,20,label,"FFFFFF")
        end
    end
    overlay.res_x=w; overlay.res_y=h; overlay.data=a.text; overlay:update()
end
local function wake()
    visible=true
    if timer then timer:kill() end
    timer=mp.add_timeout(10,function()
        if not menu and not mp.get_property_bool("pause",false) then visible=false; render() end
    end)
    render()
end
local function move(delta)
    if not visible then wake(); return end
    if menu then menu_index=math.max(1,math.min(#menu.entries,menu_index+delta))
    else
        local lo,hi=selected<=5 and 1 or 6,selected<=5 and 5 or 10
        if selected==11 then choose(10) else
            local next=selected
            for _=lo,hi do
                next=lo+(next-lo+delta)%(hi-lo+1)
                if available(next) then choose(next); break end
            end
        end
    end
    wake()
end
local function activate()
    if not visible and not (selected==11 and upcoming()) then wake(); return end
    if menu then
        local entry=menu.entries[menu_index]
        menu=nil
        if entry then entry.run() end
    elseif available(selected) then actions[selected].run() end
    wake()
end
local function back()
    if menu then menu=nil; wake()
    elseif visible then visible=false; render()
    else quit() end
end
local function vertical(delta)
    if menu then move(delta)
    elseif not visible then wake()
    else
        if delta<0 then
            if selected==11 then choose(5) elseif selected>5 then choose(3) end
        else
            if selected<=5 then choose(8) elseif upcoming() then choose(11) end
        end
        wake()
    end
end
mp.add_forced_key_binding("LEFT","velaris-left",function() move(-1) end,{repeatable=true})
mp.add_forced_key_binding("RIGHT","velaris-right",function() move(1) end,{repeatable=true})
mp.add_forced_key_binding("UP","velaris-up",function() vertical(-1) end,{repeatable=true})
mp.add_forced_key_binding("DOWN","velaris-down",function() vertical(1) end,{repeatable=true})
mp.add_forced_key_binding("ENTER","velaris-enter",activate)
mp.add_forced_key_binding("ESC","velaris-back",back)
mp.add_forced_key_binding("SPACE","velaris-pause",function() mp.commandv("cycle","pause"); wake() end)
mp.add_forced_key_binding("q","velaris-quit",quit)
mp.add_forced_key_binding("MBTN_LEFT","velaris-click",function()
    local x,y=mp.get_mouse_pos()
    local width,height=mp.get_osd_size()
    if width<=0 or height<=0 then return end
    x=x*1280/width; y=y*720/height
    if not visible then
        if upcoming() and x>=818 and x<=1238 and y>=445 and y<=535 then choose(11); next_episode() end
        wake(); return
    end
    if menu and x>=345 and x<=935 and y>=218 and y<512 then
        local first=math.max(1,math.min(menu_index-4,#menu.entries-6))
        local index=first+math.floor((y-218)/42)
        if index<=#menu.entries then menu_index=index; activate(); return end
    elseif not menu and y>=638 and y<=664 and x>=48 and x<=1232 then
        mp.commandv("seek",(x-48)/1184*100,"absolute-percent","exact")
    elseif not menu then
        local best, distance=nil, math.huge
        for i,action in ipairs(actions) do
            local dx,dy=math.abs(x-action.x),math.abs(y-action.y)
            if available(i) and dx<(i==11 and 210 or i<=5 and 55 or 40) and dy<32 and dx+dy<distance then
                best,distance=i,dx+dy
            end
        end
        if best then choose(best); activate(); return end
    end
    wake()
end)
mp.observe_property("pause","bool",function() wake() end)
mp.register_event("file-loaded",function() menu=nil; choose(8); wake() end)
mp.add_periodic_timer(0.033,function()
    if visible and mp.get_time()-focus_changed<0.17 then render() end
end)
mp.add_periodic_timer(0.5,function() render() end)
wake()

-- Session-only journal, consumed by the parent app. Never write onto USB.
local history_options={history=""}
require("mp.options").read_options(history_options,"velaris")
local last_sample=nil
local function sample()
    local path=mp.get_property("path")
    local position=mp.get_property_number("time-pos")
    local duration=mp.get_property_number("duration")
    if path and position and duration and duration>0 then
        last_sample={path=path,position=position,duration=duration}
    end
end
local function journal(completed)
    if history_options.history=="" or not last_sample then return end
    local entry=last_sample
    if completed then entry.seen=true; entry.position=entry.duration end
    local file=io.open(history_options.history,"a")
    if file then
        file:write(utils.format_json(entry),"\n")
        file:close()
    end
end
mp.register_event("file-loaded",function() last_sample=nil; sample() end)
mp.add_periodic_timer(2,function() sample(); journal(false) end)
mp.register_event("end-file",function(event)
    journal(event.reason=="eof")
    last_sample=nil
end)
mp.register_event("shutdown",function() journal(false) end)
