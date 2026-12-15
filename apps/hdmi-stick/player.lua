local mp = require "mp"
local assdraw = require "mp.assdraw"
local utils = require "mp.utils"
local overlay = mp.create_osd_overlay("ass-events")
local visible, selected, menu, menu_index = true, 8, nil, 1
local timer
local actions = {}
local function safe(value)
    return tostring(value or ""):gsub("\\", "/"):gsub("{", "("):gsub("}", ")"):gsub("[\r\n]", " ")
end
local function clock(seconds)
    local s = math.max(0, math.floor(tonumber(seconds) or 0))
    return string.format("%02d:%02d:%02d", math.floor(s/3600), math.floor(s/60)%60, s%60)
end
local function text(a,x,y,size,value,color,alignment)
    a:new_event()
    a:append(string.format("{\\an%d\\pos(%.0f,%.0f)\\fs%d\\bord1.5\\shad1\\1c&H%s&}",alignment or 7,x,y,size,color or "FFFFFF"))
    a:append(safe(value))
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
    {label="↶ 10s",x=560,y=102,run=function() seek(-10) end},
    {label="10s ↷",x=650,y=102,run=function() seek(10) end},
    {label="Audio / Untertitel",x=794,y=102,run=combined_tracks},
    {label="Episoden",x=960,y=102,run=function() open_menu("Episoden auswählen",episode_menu()) end},
    {label="⚙ Qualität",x=1115,y=102,run=quality_menu},
    {label="|‹",x=490,y=596,run=function() mp.commandv("playlist-prev","weak") end},
    {label="↶ 10",x=565,y=596,run=function() seek(-10) end},
    {label=function() return mp.get_property_bool("pause",false) and "▶" or "Ⅱ" end,x=640,y=596,run=function() mp.commandv("cycle","pause") end},
    {label="10 ↷",x=715,y=596,run=function() seek(10) end},
    {label="›|",x=790,y=596,run=next_episode},
    {label="▶  Nächste Folge",x=1080,y=487,run=next_episode},
}
local function upcoming()
    local remaining=mp.get_property_number("duration",0)-mp.get_property_number("time-pos",0)
    return remaining>0 and remaining<=90 and mp.get_property_number("playlist-pos",0)+1<mp.get_property_number("playlist-count",1)
end
local function available(i)
    return i~=11 or upcoming()
end
local function render()
    local a=assdraw.ass_new()
    local w,h=1280,720
    local duration=mp.get_property_number("duration",0)
    local pos=mp.get_property_number("time-pos",0)
    -- Persistent subtle TV watermark, even while the controller is hidden.
    text(a,28,18,20,"VELARIS","AAAAAA")
    if visible then
        for i=0,15 do rect(a,0,h-180+i*12,w,12,"000000",string.format("%02X",math.max(15,220-i*13))) end
        rect(a,48,650,1184,4,"777777","20")
        if duration>0 then
            local progress=1184*math.min(1,math.max(0,pos/duration))
            rect(a,48,650,progress,4,"FFFFFF")
            rect(a,44+progress,646,8,12,"FFFFFF")
        end
        text(a,48,676,23,mp.get_property("filename/no-ext",""),"FFFFFF")
        text(a,1232,676,20,clock(pos).." / "..clock(duration),"FFFFFF",9)
        for i,action in ipairs(actions) do
            if i~=11 then
                local label=type(action.label)=="function" and action.label() or action.label
                text(a,action.x,action.y,i==selected and (i<=5 and 23 or 39) or (i<=5 and 21 or 35),
                    label,i==selected and "FFFFFF" or "D9D9D9",5)
            end
        end
    end
    if upcoming() then
        local remaining=math.ceil(duration-pos)
        text(a,1080,487,selected==11 and 27 or 24,"▶  Nächste Folge","FFFFFF",5)
        text(a,1080,518,17,"Jetzt weiterschauen · "..remaining.."s","FFFFFF",5)
    end
    if menu then
        rect(a,345,145,590,430,"202027","00")
        text(a,375,170,26,menu.title)
        local first=math.max(1,math.min(menu_index-4,#menu.entries-6))
        for i=first,math.min(first+6,#menu.entries) do
            local label=menu.entries[i].label
            if #label>62 then label=label:sub(1,59).."..." end
            if i==menu_index then rect(a,365,218+(i-first)*42,550,40,"454545") end
            text(a,375,223+(i-first)*42,20,label,"FFFFFF")
        end
    end
    overlay.res_x=w; overlay.res_y=h; overlay.data=a.text; overlay:update()
end
local function wake()
    visible=true
    if timer then timer:kill() end
    timer=mp.add_timeout(4,function()
        if not menu and not mp.get_property_bool("pause",false) then visible=false; render() end
    end)
    render()
end
local function move(delta)
    if not visible then wake(); return end
    if menu then menu_index=math.max(1,math.min(#menu.entries,menu_index+delta))
    else
        local lo,hi=selected<=5 and 1 or 6,selected<=5 and 5 or 10
        if selected==11 then selected=10 else selected=lo+(selected-lo+delta)%(hi-lo+1) end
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
            if selected==11 then selected=5 elseif selected>5 then selected=math.min(5,selected-5) end
        else
            if selected<=5 then selected=selected+5 elseif upcoming() then selected=11 end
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
    if not visible then wake(); return end
    x=x*1280/width; y=y*720/height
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
            if available(i) and dx<(i<=5 and 75 or 40) and dy<32 and dx+dy<distance then
                best,distance=i,dx+dy
            end
        end
        if best then selected=best; activate(); return end
    end
    wake()
end)
mp.observe_property("pause","bool",function() wake() end)
mp.register_event("file-loaded",function() menu=nil; selected=8; wake() end)
mp.add_periodic_timer(0.5,function() render() end)
wake()
