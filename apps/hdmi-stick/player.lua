local mp = require "mp"
local assdraw = require "mp.assdraw"
local utils = require "mp.utils"
local overlay = mp.create_osd_overlay("ass-events")
local visible, selected, menu, menu_index = true, 3, nil, 1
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
actions={
    {label="Zurück",glyph="‹",run=quit},
    {label="10 Sek. zurück",glyph="−10",run=function() seek(-10) end},
    {label="Play / Pause",glyph=function() return mp.get_property_bool("pause",false) and "▶" or "Ⅱ" end,run=function() mp.commandv("cycle","pause") end},
    {label="10 Sek. vor",glyph="+10",run=function() seek(10) end},
    {label="Audio",glyph="♪",run=function() open_menu("Audiospur",track_menu("audio")) end},
    {label="Untertitel",glyph="CC",run=function() open_menu("Untertitel",track_menu("sub")) end},
    {label="Tempo",glyph="1x",run=speed_menu},
    {label="Episoden",glyph="☰",run=function() open_menu("Episoden",episode_menu()) end},
    {label="Nächste",glyph="▶|",run=next_episode},
}
local function render()
    if not visible then overlay:remove(); return end
    local a=assdraw.ass_new()
    local w,h=1280,720
    local duration=mp.get_property_number("duration",0)
    local pos=mp.get_property_number("time-pos",0)
    -- Only a shared scrim; no individual button fills or borders.
    for i=0,15 do rect(a,0,h-180+i*12,w,12,"000000",string.format("%02X",math.max(15,220-i*13))) end
    text(a,50,45,24,"VELARIS  /  HDMI","FFFFFF")
    text(a,50,82,28,mp.get_property("filename/no-ext",""),"FFFFFF")
    rect(a,54,580,1172,5,"777777","20")
    if duration>0 then rect(a,54,580,1172*math.min(1,math.max(0,pos/duration)),5,"FC5C7C") end
    text(a,54,549,18,clock(pos))
    text(a,1226,549,18,clock(duration),"FFFFFF",9)
    for i,action in ipairs(actions) do
        local x=70+(i-1)*142.5
        local color=i==selected and "FC5C7C" or "FFFFFF"
        local glyph=type(action.glyph)=="function" and action.glyph() or action.glyph
        if i==7 then glyph=tostring(mp.get_property_number("speed",1)).."x" end
        text(a,x,620,i==selected and 37 or 31,glyph,color,5)
        if i==selected then text(a,x,663,15,action.label,color,5) end
    end
    if menu then
        rect(a,745,120,490,400,"141418","18")
        text(a,770,142,26,menu.title)
        local first=math.max(1,math.min(menu_index-4,#menu.entries-6))
        for i=first,math.min(first+6,#menu.entries) do
            local label=menu.entries[i].label
            if #label>62 then label=label:sub(1,59).."..." end
            text(a,770,194+(i-first)*42,20,label,i==menu_index and "FC5C7C" or "FFFFFF")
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
    else selected=(selected-1+delta)%#actions+1 end
    wake()
end
local function activate()
    if not visible then wake(); return end
    if menu then
        local entry=menu.entries[menu_index]
        menu=nil
        if entry then entry.run() end
    else actions[selected].run() end
    wake()
end
local function back()
    if menu then menu=nil; wake()
    elseif visible then visible=false; render()
    else quit() end
end
local function vertical(delta)
    if menu then move(delta) else wake() end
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
    if not visible or width<=0 or height<=0 then wake(); return end
    x=x*1280/width; y=y*720/height
    if menu and x>=745 and x<=1235 and y>=173 and y<488 then
        local first=math.max(1,math.min(menu_index-4,#menu.entries-6))
        local index=first+math.floor((y-173)/42)
        if index<=#menu.entries then menu_index=index; activate(); return end
    elseif not menu and y>=568 and y<=600 and x>=54 and x<=1226 then
        mp.commandv("seek",(x-54)/1172*100,"absolute-percent","exact")
    elseif not menu and y>=600 then
        local index=math.floor((x-70)/142.5+0.5)+1
        if index>=1 and index<=#actions then selected=index; activate(); return end
    end
    wake()
end)
mp.observe_property("pause","bool",function() wake() end)
mp.register_event("file-loaded",function() menu=nil; selected=3; wake() end)
mp.add_periodic_timer(0.5,function() if visible then render() end end)
wake()
