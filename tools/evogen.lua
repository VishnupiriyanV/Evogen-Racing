-- Evogen Racing Wireshark dissector.
--   UDP 47000: the game protocol (12-byte header, reliable msgId, part byte, message bodies).
--   TCP 47001: lobby frames (length u16, type u8, payload); TUNNEL frames carry a whole UDP packet.
-- Install: copy into Wireshark's Personal Lua Plugins folder (Help > About Wireshark > Folders),
-- restart (or Analyze > Reload Lua Plugins). Example filters:
--   evogen                              everything
--   evogen.type == 0x31                 snapshots          evogen.snap.delta == 1   delta snapshots
--   evogen.retransmit                   reliable messages sent again under a new seq
--   evogen_lobby.type == 0x52          lobby state        evogen.event.code == 2   lap times
--   evogen.part == 2 && evogen.chan == 3   race realtime traffic
-- Non-default ports: Decode As... > UDP port > EVOGEN (or EVOGEN_LOBBY for TCP).
-- Written for protocol version 4. Works on Lua 5.1-5.4 (no bit library).

local UDP_PORT, TCP_PORT = 47000, 47001

local p  = Proto("evogen", "Evogen Racing protocol")
local pl = Proto("evogen_lobby", "Evogen Racing lobby (TCP)")

local types = {
  [0x01]="JOIN_REQ", [0x02]="JOIN_ACK", [0x03]="DISCONNECT", [0x04]="PING", [0x05]="CHALLENGE",
  [0x10]="SESSION_START", [0x11]="STANDINGS", [0x13]="PART_START", [0x14]="PART_END",
  [0x15]="SESSION_END", [0x16]="PLAYER_STATUS", [0x17]="TRACK_DATA", [0x18]="SET_TEAM (TCP)",
  [0x19]="VOTE_SKIP", [0x25]="EVENT", [0x30]="INPUT_CMD", [0x31]="SNAPSHOT",
  [0x5A]="DISCOVER (UDP 47002)", [0x5B]="ANNOUNCE (UDP 47002)",
  [0x59]="RV_REGISTER", [0x5C]="RV_LOOKUP", [0x5D]="RV_PEER", [0x5E]="RV_RELAY", [0x5F]="RV_PUNCH"
}
local lobby_types = {
  [0x50]="HELLO", [0x51]="WELCOME", [0x52]="LOBBY_STATE", [0x53]="SET_READY", [0x54]="SET_AVATAR",
  [0x55]="REJECT", [0x56]="BYE", [0x57]="SET_TRANSPORT", [0x58]="TUNNEL", [0x18]="SET_TEAM"
}
local parts   = { [1]="QUALIFYING", [2]="RACE", [3]="SPRINT" }
local weathers = { [0]="DRY", [1]="WET" }
local times    = { [0]="NIGHT", [1]="DAY", [2]="DUSK" }
local chans   = { [0]="CONTROL", [1]="SESSION", [2]="EVENTS", [3]="REALTIME" }
local events  = { [1]="TRACK", [2]="LAP", [5]="ELIMINATED", [6]="SKIP_VOTES" }
local phases  = { [0]="COUNTDOWN", [1]="RUNNING", [2]="FINISHING", [3]="DONE" }
local formats = { [0]="naive (float32)", [1]="quant (int16)" }
local reasons = { [0]="quit", [1]="timeout", [2]="kicked", [3]="shutdown" }
local lphases = { [0]="lobby", [1]="countdown", [2]="in session" }
local tracks  = { [0]="Neon Loop", [1]="Monza", [2]="Spa", [3]="Silverstone", [4]="Spielberg",
                  [5]="Hungaroring", [6]="Barcelona", [7]="Melbourne", [8]="Austin" }

local function F(abbr, name, ftype, base_, valstr) return ProtoField[ftype]("evogen." .. abbr, name, base_, valstr) end
local u8, u16, u32, i16, i32 = "uint8", "uint16", "uint32", "int16", "int32"

local f = {
  proto   = F("proto", "Proto", u8, base.HEX),
  flags   = F("flags", "Flags", u8, base.HEX),
  rel     = ProtoField.bool("evogen.flags.reliable", "Reliable", 8, nil, 0x01),
  ord     = ProtoField.bool("evogen.flags.ordered", "Ordered", 8, nil, 0x02),
  frag    = ProtoField.bool("evogen.flags.frag", "Fragment", 8, nil, 0x04),
  last    = ProtoField.bool("evogen.flags.fraglast", "Last fragment", 8, nil, 0x08),
  delta   = ProtoField.bool("evogen.flags.delta", "Delta", 8, nil, 0x10),
  auth    = ProtoField.bool("evogen.flags.auth", "Auth tag", 8, nil, 0x20),
  tag     = ProtoField.bytes("evogen.tag", "HMAC-SHA256/64 tag"),
  type    = F("type", "Type", u8, base.HEX, types),
  chan    = F("chan", "Channel", u8, base.DEC, chans),
  seq     = F("seq", "Seq", u16, base.DEC),
  ack     = F("ack", "Ack", u16, base.DEC),
  ackbits = F("ackbits", "Ack bits", u32, base.HEX),
  msgid   = F("msgid", "Message id", u16, base.DEC),
  retx    = ProtoField.framenum("evogen.retransmit", "Retransmission of frame"),
  part    = F("part", "Weekend part", u8, base.DEC, parts),
  payload = ProtoField.bytes("evogen.payload", "Body"),
  -- control
  token   = F("token", "Token", u32, base.HEX),
  pid     = F("player", "Player id", u8, base.DEC),
  stick   = F("server_tick", "Server tick", u32, base.DEC),
  hz      = F("tick_hz", "Tick rate (Hz)", u8, base.DEC),
  reason  = F("reason", "Reason", u8, base.DEC, reasons),
  -- session
  cookie  = ProtoField.bytes("evogen.cookie", "Challenge cookie"),
  rounds  = F("rounds", "Rounds", u8, base.DEC),
  round   = F("round", "Round", u8, base.DEC),
  track   = F("track", "Track", u8, base.DEC, tracks),
  laps    = F("laps", "Laps", u8, base.DEC),
  weather = F("weather", "Weather", u8, base.DEC, weathers),
  tod     = F("time_of_day", "Time of day", u8, base.DEC, times),
  count   = F("count", "Count", u8, base.DEC),
  dur     = F("duration_ticks", "Duration (ticks)", u16, base.DEC),
  cdown   = F("countdown_ticks", "Countdown (ticks)", u16, base.DEC),
  points  = F("points", "Points", i16, base.DEC),
  ldelta  = F("last_delta", "Last delta", i16, base.DEC),
  total   = F("total", "Total", i16, base.DEC),
  place   = F("placement", "Placement", u8, base.DEC),
  best    = F("best_lap_ticks", "Best lap (ticks, 0xFFFF none)", u16, base.DEC),
  conn    = F("connected", "Connected", u8, base.DEC),
  name    = ProtoField.string("evogen.name", "Name"),
  avatar  = F("avatar", "Avatar", u8, base.DEC),
  color   = F("color", "Colour index", u8, base.DEC),
  pflags  = F("player_flags", "Player flags (bit0 bot, bit1 connected)", u8, base.HEX),
  -- events
  evcode  = F("event.code", "Event", u8, base.DEC, events),
  lap     = F("event.lap", "Lap", u8, base.DEC),
  lapt    = F("event.lap_ticks", "Lap time (ticks)", u16, base.DEC),
  bestt   = F("event.best_ticks", "Best lap (ticks)", u16, base.DEC),
  -- input
  iseq    = F("input.seq", "Input seq", u16, base.DEC),
  btns    = F("input.buttons", "Buttons", u8, base.HEX),
  -- snapshot
  base    = F("snap.baseline", "Baseline tick (-1 full)", i32, base.DEC),
  sdelta  = F("snap.delta", "Delta snapshot", u8, base.DEC),
  phase   = F("snap.phase", "Phase", u8, base.DEC, phases),
  left    = F("snap.ticks_left", "Ticks left", u16, base.DEC),
  lproc   = F("snap.last_input", "Last processed input", u16, base.DEC),
  fmt     = F("snap.format", "Remote format", u8, base.DEC, formats),
  ox      = F("snap.own.x", "x (Q16.16)", i32, base.DEC),
  oy      = F("snap.own.y", "y (Q16.16)", i32, base.DEC),
  oh      = F("snap.own.heading", "Heading (65536 = 2pi)", u16, base.DEC),
  osp     = F("snap.own.speed", "Speed (Q16.16)", i32, base.DEC),
  olap    = F("snap.own.lap", "Lap", u8, base.DEC),
  ocp     = F("snap.own.next_cp", "Next checkpoint", u8, base.DEC),
  oflags  = F("snap.own.flags", "Flags (bit0 finished, bit1 DRS eligible, bit2 DRS open)", u8, base.HEX),
  rcount  = F("snap.remotes", "Remote cars", u8, base.DEC),
  rid     = F("snap.car", "Car id", u8, base.DEC),
  rmask   = F("snap.mask", "Changed fields (x,y,h,s,lap,cp,flags)", u8, base.HEX),
  rx      = F("snap.x", "x (1/4 px)", u16, base.DEC),
  ry      = F("snap.y", "y (1/4 px)", u16, base.DEC),
  rh      = F("snap.heading", "Heading (256 = 2pi)", u8, base.DEC),
  rs      = F("snap.speed", "Speed", i16, base.DEC),
  rfx     = ProtoField.float("evogen.snap.fx", "x"),
  rfy     = ProtoField.float("evogen.snap.fy", "y"),
  rfh     = ProtoField.float("evogen.snap.fheading", "Heading (rad)"),
  rfs     = ProtoField.float("evogen.snap.fspeed", "Speed"),
  rlap    = F("snap.lap", "Lap", u8, base.DEC),
  rcp     = F("snap.next_cp", "Next checkpoint", u8, base.DEC),
  rflags  = F("snap.flags", "Flags (bit0 finished, bit1 DRS open, bit2 damaged)", u8, base.HEX),
}
local fl = {
  len     = ProtoField.uint16("evogen_lobby.len", "Frame length", base.DEC),
  type    = ProtoField.uint8("evogen_lobby.type", "Type", base.HEX, lobby_types),
  ver     = ProtoField.uint8("evogen_lobby.version", "Protocol version", base.DEC),
  ptoken  = ProtoField.uint32("evogen_lobby.prev_token", "Previous token", base.HEX),
  token   = ProtoField.uint32("evogen_lobby.token", "Token", base.HEX),
  bot     = ProtoField.uint8("evogen_lobby.bot", "Bot", base.DEC),
  udp     = ProtoField.uint16("evogen_lobby.udp_port", "UDP port", base.DEC),
  insess  = ProtoField.uint8("evogen_lobby.in_session", "In session", base.DEC),
  hflags  = ProtoField.uint8("evogen_lobby.hello_flags", "Flags (bit0 bot, bit1 spectator)", base.HEX),
  key     = ProtoField.bytes("evogen_lobby.session_key", "Session key"),
  specs   = ProtoField.uint8("evogen_lobby.spectators", "Spectators", base.DEC),
  team    = ProtoField.uint8("evogen_lobby.team", "Team", base.DEC),
  phase   = ProtoField.uint8("evogen_lobby.phase", "Phase", base.DEC, lphases),
  ready   = ProtoField.uint8("evogen_lobby.ready", "Ready", base.DEC),
  mode    = ProtoField.uint8("evogen_lobby.transport", "Transport", base.DEC, { [0]="UDP", [1]="TCP" }),
  reason  = ProtoField.string("evogen_lobby.reason", "Reason"),
  body    = ProtoField.bytes("evogen_lobby.body", "Body"),
}

local pf = {}
for _, v in pairs(f) do pf[#pf + 1] = v end
p.fields = pf
local plf = {}
for _, v in pairs(fl) do plf[#plf + 1] = v end
pl.fields = plf

local e_retx  = ProtoExpert.new("evogen.retx", "Retransmission (same msgId, new seq)", expert.group.SEQUENCE, expert.severity.NOTE)
local e_short = ProtoExpert.new("evogen.short", "Message shorter than its layout", expert.group.MALFORMED, expert.severity.ERROR)
local e_retired = ProtoExpert.new("evogen.retired", "Retired Mini Party message code", expert.group.PROTOCOL, expert.severity.WARN)
p.experts = { e_retx, e_short, e_retired }

local function band(v, m) return math.floor(v / m) % 2 == 1 end   -- m is a power of two

-- A reader over a tvb range that never throws: once short, it flags the tree and stops adding.
local function reader(buf, off, tree)
  local r = { off = off, ok = true }
  function r:has(n) return self.ok and self.off + n <= buf:len() end
  function r:add(field, n, t)
    t = t or tree
    if not self:has(n) then
      if self.ok then tree:add_proto_expert_info(e_short) end
      self.ok = false
      return nil
    end
    local range = buf(self.off, n)
    t:add(field, range)
    self.off = self.off + n
    return range
  end
  function r:u(field, n, t) local g = self:add(field, n, t); return g and g:uint() or 0 end
  function r:i(field, n, t) local g = self:add(field, n, t); return g and g:int() or 0 end
  return r
end

local function name_of(tbl, v) return tbl[v] or string.format("%d", v) end

-- PlayerInfo = id u8, name str8, avatarIdx u8, colorIdx u8, flags u8
local function add_player(buf, r, tree, label)
  local start = r.off
  if not r:has(2) then r:u(f.pid, 1, tree); return end
  local id = buf(start, 1):uint()
  local nlen = buf(start + 1, 1):uint()
  local t = tree:add(p, buf(start, math.min(buf:len() - start, 5 + nlen)), string.format("%s %d", label, id))
  r:u(f.pid, 1, t)
  r.off = r.off + 1
  if r:has(nlen) then
    local s = buf(r.off, nlen)
    t:add(f.name, s)
    t:append_text(": " .. s:string())
    r.off = r.off + nlen
  else r:add(f.name, nlen, t) end
  r:u(f.avatar, 1, t); r:u(f.color, 1, t); r:u(f.pflags, 1, t)
  return t
end

local function u8_list(r, tree, label, field)
  local n = r:u(f.count, 1, tree)
  local t = tree:add(p, label .. string.format(" (%d)", n))
  local ids = {}
  for i = 1, n do ids[#ids + 1] = tostring(r:u(field, 1, t)) end
  t:append_text(": " .. table.concat(ids, ", "))
end

local body = {}

body[0x01] = function(buf, r, t) r:u(f.token, 4, t); r:u(f.pid, 1, t); if r:has(16) then r:add(f.cookie, 16, t) end end
body[0x05] = function(buf, r, t) r:add(f.cookie, 16, t); return "cookie" end
body[0x02] = function(buf, r, t) r:u(f.pid, 1, t); r:u(f.stick, 4, t); r:u(f.hz, 1, t) end
body[0x03] = function(buf, r, t) local v = r:u(f.reason, 1, t); return name_of(reasons, v) end

body[0x10] = function(buf, r, t)
  local rounds = r:u(f.rounds, 1, t)
  u8_list(r, t, "Calendar", f.track)
  local n = r:u(f.count, 1, t)
  for i = 1, n do if not r.ok then break end add_player(buf, r, t, "Driver") end
  return string.format("%d rounds, %d drivers", rounds, n)
end

body[0x11] = function(buf, r, t)
  local round = r:u(f.round, 1, t); local rounds = r:u(f.rounds, 1, t)
  local nxt = r:u(f.track, 1, t); r:u(f.dur, 2, t)
  local n = r:u(f.count, 1, t)
  for i = 1, n do
    if not r:has(5) then r:add(f.pid, 5, t); break end
    local e = t:add(p, buf(r.off, 5), string.format("Driver %d", buf(r.off, 1):uint()))
    r:u(f.pid, 1, e); local pts = r:i(f.points, 2, e); r:i(f.ldelta, 2, e)
    e:append_text(string.format(": %d pts", pts))
  end
  return string.format("round %d/%d next %s", round, rounds, name_of(tracks, nxt))
end

body[0x13] = function(buf, r, t)
  local part = r:u(f.part, 1, t); local track = r:u(f.track, 1, t); local laps = r:u(f.laps, 1, t)
  r:u(f.cdown, 2, t); r:u(f.dur, 2, t)
  u8_list(r, t, "Grid (pole first)", f.pid)
  -- optional trailing bytes: weather, then time of day (absent = dry, night)
  local weather, tod = 0, 0
  if r:has(1) then weather = r:u(f.weather, 1, t) end
  if r:has(1) then tod = r:u(f.tod, 1, t) end
  return string.format("%s at %s, %d laps, %s, %s", name_of(parts, part), name_of(tracks, track), laps,
    name_of(weathers, weather), name_of(times, tod))
end

body[0x14] = function(buf, r, t)
  local part = r:u(f.part, 1, t); local track = r:u(f.track, 1, t); r:u(f.dur, 2, t)
  local n = r:u(f.count, 1, t)
  local order = {}
  for i = 1, n do
    if not r:has(8) then r:add(f.pid, 8, t); break end
    local id, placement = buf(r.off, 1):uint(), buf(r.off + 1, 1):uint()
    local e = t:add(p, buf(r.off, 8), string.format("P%d: driver %d", placement, id))
    r:u(f.pid, 1, e); r:u(f.place, 1, e); local pts = r:i(f.points, 2, e); local tot = r:i(f.total, 2, e)
    local best = r:u(f.best, 2, e)
    e:append_text(string.format(", +%d = %d pts, best %s", pts, tot,
      best == 0xFFFF and "none" or string.format("%.3f s", best / 30)))
    order[#order + 1] = tostring(id)
  end
  return string.format("%s at %s: %s", name_of(parts, part), name_of(tracks, track), table.concat(order, " "))
end

body[0x15] = function(buf, r, t)
  r:u(f.dur, 2, t)
  local n = r:u(f.count, 1, t)
  for i = 1, n do
    if not r:has(4) then r:add(f.pid, 4, t); break end
    local e = t:add(p, buf(r.off, 4), string.format("Driver %d", buf(r.off, 1):uint()))
    r:u(f.pid, 1, e); local tot = r:i(f.total, 2, e); local pl_ = r:u(f.place, 1, e)
    e:append_text(string.format(": P%d, %d pts", pl_, tot))
  end
end

body[0x16] = function(buf, r, t)
  local id = r:u(f.pid, 1, t); local c = r:u(f.conn, 1, t)
  return string.format("driver %d %s", id, c ~= 0 and "connected" or "disconnected")
end

-- Channel 2 and 3 bodies start after the part byte.
body[0x25] = function(buf, r, t)
  local code = r:u(f.evcode, 1, t)
  if code == 1 then
    local track = r:u(f.track, 1, t); local laps = r:u(f.laps, 1, t)
    return string.format("TRACK %s %d laps", name_of(tracks, track), laps)
  elseif code == 2 then
    local id = r:u(f.pid, 1, t); local lap = r:u(f.lap, 1, t)
    local lt = r:u(f.lapt, 2, t); local bt = r:u(f.bestt, 2, t)
    return string.format("LAP driver %d lap %d %.3f s (best %.3f s)", id, lap, lt / 30, bt / 30)
  elseif code == 5 then
    local id = r:u(f.pid, 1, t); local lap = r:u(f.lap, 1, t); local pos = r:u(f.place, 1, t)
    return string.format("ELIMINATED driver %d after lap %d, P%d", id, lap, pos)
  elseif code == 6 then
    local votes = r:u(f.lap, 1, t); local needed = r:u(f.place, 1, t)
    return string.format("SKIP_VOTES %d of %d drivers want qualifying over", votes, needed)
  end
  return "code " .. code
end

-- VOTE_SKIP (C->S, channel 2): after the part byte, vote u8.
body[0x19] = function(buf, r, t)
  local v = r:u(f.lap, 1, t)
  return v ~= 0 and "vote to end qualifying" or "vote taken back"
end

local BUTTONS = { {1, "THR"}, {2, "BRK"}, {4, "L"}, {8, "R"}, {16, "ACT"} }
local function buttons_text(b)
  local s = {}
  for _, bn in ipairs(BUTTONS) do if band(b, bn[1]) then s[#s + 1] = bn[2] end end
  return #s > 0 and table.concat(s, "+") or "-"
end

body[0x30] = function(buf, r, t)
  local n = r:u(f.count, 1, t)
  local first
  for i = 1, n do
    if not r:has(3) then r:add(f.iseq, 3, t); break end
    local s, b = buf(r.off, 2):uint(), buf(r.off + 2, 1):uint()
    local e = t:add(p, buf(r.off, 3), string.format("Input %d: %s", s, buttons_text(b)))
    r:u(f.iseq, 2, e); r:u(f.btns, 1, e)
    if b % 128 >= 64 then   -- bit6 ANALOG: levels u8 (throttle << 4 | brake), steer s8
      if not r:has(2) then break end
      local lv, st = buf(r.off, 1):uint(), buf(r.off + 1, 1):int()
      e:add(p, buf(r.off, 2), string.format("Analog: throttle %d/15, brake %d/15, steer %d", math.floor(lv / 16), lv % 16, st))
      r.off = r.off + 2
    end
    first = first or string.format("seq %d %s", s, buttons_text(b))
  end
  return string.format("%d inputs, newest %s", n, first or "?")
end

body[0x31] = function(buf, r, t)
  local tick = r:u(f.stick, 4, t)
  local baseline = r:i(f.base, 4, t)
  t:add(f.sdelta, baseline >= 0 and 1 or 0):set_generated()
  local phase = r:u(f.phase, 1, t); local left = r:u(f.left, 2, t); r:u(f.lproc, 2, t)
  local fmt = r:u(f.fmt, 1, t)
  if r:has(17) then
    local o = t:add(p, buf(r.off, 17), "Own car (full precision)")
    local x = r:i(f.ox, 4, o); local y = r:i(f.oy, 4, o); r:u(f.oh, 2, o); local sp = r:i(f.osp, 4, o)
    local lap = r:u(f.olap, 1, o); r:u(f.ocp, 1, o); r:u(f.oflags, 1, o)
    o:append_text(string.format(": (%.1f, %.1f) speed %.2f lap %d", x / 65536, y / 65536, sp / 65536, lap))
  else r:add(f.ox, 17, t) end
  local n = r:u(f.rcount, 1, t)
  for i = 1, n do
    if not r:has(1) then r:add(f.rid, 1, t); break end
    local start = r.off
    local e = t:add(p, buf(start, 1), string.format("Car %d", buf(start, 1):uint()))
    r:u(f.rid, 1, e)
    local mask = 0x7F
    if baseline >= 0 then mask = r:u(f.rmask, 1, e) end
    if fmt == 0 then
      if band(mask, 1) then r:add(f.rfx, 4, e) end
      if band(mask, 2) then r:add(f.rfy, 4, e) end
      if band(mask, 4) then r:add(f.rfh, 4, e) end
      if band(mask, 8) then r:add(f.rfs, 4, e) end
    else
      if band(mask, 1) then r:i(f.rx, 2, e) end
      if band(mask, 2) then r:i(f.ry, 2, e) end
      if band(mask, 4) then r:u(f.rh, 1, e) end
      if band(mask, 8) then r:i(f.rs, 2, e) end
    end
    if band(mask, 16) then r:u(f.rlap, 1, e) end
    if band(mask, 32) then r:u(f.rcp, 1, e) end
    if band(mask, 64) then r:u(f.rflags, 1, e) end
    if r.ok then e:set_len(r.off - start) end
    if baseline >= 0 and mask == 0 then e:append_text(" (unchanged)") end
  end
  return string.format("tick %d %s %s, %d cars%s", tick, baseline >= 0 and ("delta vs " .. baseline) or "full",
    name_of(phases, phase), n, left > 0 and string.format(", %d ticks left", left) or "")
end

-- Retransmission tracking: key (direction, channel, msgId) -> first frame that carried it.
-- Results are cached per frame because Wireshark dissects a frame more than once.
local first_frame, retx_of = {}, {}
function p.init() first_frame, retx_of = {}, {} end

local RETIRED = { [0x12]=true, [0x20]=true, [0x21]=true, [0x22]=true, [0x23]=true, [0x24]=true, [0x26]=true }

local function dissect_packet(buf, pinfo, tree, tunneled)
  if buf:len() < 12 or buf(0, 1):uint() ~= 0xA7 then return 0 end
  local t = tree:add(p, buf(), tunneled and "Evogen Racing (tunnelled over TCP)" or "Evogen Racing")
  t:add(f.proto, buf(0, 1))
  local flags = buf(1, 1):uint()
  local ft = t:add(f.flags, buf(1, 1))
  ft:add(f.rel, buf(1, 1)); ft:add(f.ord, buf(1, 1)); ft:add(f.frag, buf(1, 1))
  ft:add(f.last, buf(1, 1)); ft:add(f.delta, buf(1, 1)); ft:add(f.auth, buf(1, 1))
  local whole = buf:len()
  --: an AUTH packet ends with an 8-byte tag; parse the body without it.
  if band(flags, 32) and whole >= 20 then
    t:add(f.tag, buf(whole - 8, 8))
    buf = buf(0, whole - 8):tvb()
  end
  local typ, ch = buf(2, 1):uint(), buf(3, 1):uint()
  t:add(f.type, buf(2, 1)); t:add(f.chan, buf(3, 1))
  local seq = buf(4, 2):uint()
  t:add(f.seq, buf(4, 2)); t:add(f.ack, buf(6, 2)); t:add(f.ackbits, buf(8, 4))
  if RETIRED[typ] then t:add_proto_expert_info(e_retired) end

  local info = string.format("%s seq=%d ack=%d", types[typ] or string.format("0x%02x", typ), seq, buf(6, 2):uint())
  local r = reader(buf, 12, t)
  if band(flags, 1) then
    local msgid = r:u(f.msgid, 2)
    if r.ok then
      info = info .. " id=" .. msgid
      local fn = pinfo.number
      if not pinfo.visited then
        local key = tostring(pinfo.src) .. ":" .. pinfo.src_port .. ">" .. tostring(pinfo.dst) .. ":" ..
                    pinfo.dst_port .. "/" .. ch .. "/" .. msgid
        local prev = first_frame[key]
        if prev == nil then first_frame[key] = { frame = fn, seq = seq }
        elseif prev.seq ~= seq then retx_of[fn] = prev.frame end
      end
      if retx_of[fn] then
        local it = t:add(f.retx, retx_of[fn])
        it:set_generated()
        it:add_proto_expert_info(e_retx)
        info = info .. " [RETRANSMISSION]"
      end
    end
  end
  if (ch == 2 or ch == 3) and typ ~= 0x04 then
    local part = r:u(f.part, 1)
    if r.ok then info = info .. " " .. name_of(parts, part) end
  end
  local fn_body = body[typ]
  if fn_body and r.off < buf:len() then
    local bt = t:add(p, buf(r.off), types[typ])
    local summary = fn_body(buf, r, bt)
    if summary then info = info .. " " .. summary; bt:append_text(": " .. summary) end
    if r.ok and r.off < buf:len() then bt:add(f.payload, buf(r.off)) end
  elseif r.off < buf:len() then
    t:add(f.payload, buf(r.off))
  end
  pinfo.cols.protocol = "EVOGEN"
  pinfo.cols.info = (tunneled and "[TUNNEL] " or "") .. info
  return whole
end

function p.dissector(buf, pinfo, tree)
  return dissect_packet(buf, pinfo, tree, false)
end

-- TCP lobby frames: length u16 (= 1 + payload), type u8, payload. Reassembled across segments.
local function dissect_lobby_body(buf, typ, r, t, pinfo, tree)
  if typ == 0x50 then
    r:u(fl.ver, 1, t); r:u(fl.ptoken, 4, t)
    local start = r.off
    if r:has(1) then
      local n = buf(start, 1):uint(); r.off = r.off + 1
      local s = r:add(f.name, n, t)
      r:u(f.avatar, 1, t); r:u(fl.hflags, 1, t)
      return s and ("'" .. s:string() .. "'") or nil
    end
  elseif typ == 0x51 then
    local id = r:u(f.pid, 1, t); r:u(fl.token, 4, t); r:u(fl.udp, 2, t); r:u(f.hz, 1, t); r:u(fl.insess, 1, t)
    if r:has(16) then r:add(fl.key, 16, t) end
    return "player " .. id
  elseif typ == 0x52 then
    local ph = r:u(fl.phase, 1, t); r:u(f.cdown, 2, t)
    local n = r:u(f.count, 1, t)
    for i = 1, n do
      if not r.ok then break end
      local e = add_player(buf, r, t, "Seat")
      if e then local rd = r:u(fl.ready, 1, e); if rd ~= 0 then e:append_text(" (ready)") end end
    end
    if r:has(1) then r:u(fl.specs, 1, t) end
    return string.format("%s, %d seats", name_of(lphases, ph), n)
  elseif typ == 0x53 then return r:u(fl.ready, 1, t) ~= 0 and "ready" or "not ready"
  elseif typ == 0x54 then r:u(f.avatar, 1, t)
  elseif typ == 0x18 then return "team " .. r:u(fl.team, 1, t)
  elseif typ == 0x55 then
    if r:has(1) then
      local n = buf(r.off, 1):uint(); r.off = r.off + 1
      local s = r:add(fl.reason, n, t)
      return s and s:string() or nil
    end
  elseif typ == 0x57 then return r:u(fl.mode, 1, t) == 1 and "TCP" or "UDP"
  elseif typ == 0x58 then
    if r.off < buf:len() then
      dissect_packet(buf(r.off):tvb(), pinfo, tree, true)
      r.off = buf:len()
      return nil, true
    end
  end
end

local function dissect_lobby_frame(buf, pinfo, tree)
  local len = buf(0, 2):uint()
  local typ = buf(2, 1):uint()
  local t = tree:add(pl, buf(0, 2 + len), "Evogen lobby: " .. (lobby_types[typ] or string.format("0x%02x", typ)))
  t:add(fl.len, buf(0, 2)); t:add(fl.type, buf(2, 1))
  local r = reader(buf(0, 2 + len):tvb(), 3, t)
  local summary, tunneled = dissect_lobby_body(buf(0, 2 + len):tvb(), typ, r, t, pinfo, tree)
  if not tunneled then
    pinfo.cols.protocol = "EVOGEN-LOBBY"
    pinfo.cols.info = (lobby_types[typ] or string.format("0x%02x", typ)) .. (summary and (" " .. summary) or "")
  end
end

function pl.dissector(buf, pinfo, tree)
  local off, total = 0, buf:len()
  while off < total do
    if total - off < 2 then pinfo.desegment_offset = off; pinfo.desegment_len = DESEGMENT_ONE_MORE_SEGMENT; return total end
    local len = buf(off, 2):uint()
    if len < 1 or len > 4096 then return 0 end
    if total - off < 2 + len then
      pinfo.desegment_offset = off
      pinfo.desegment_len = 2 + len - (total - off)
      return total
    end
    dissect_lobby_frame(buf(off, 2 + len):tvb(), pinfo, tree)
    off = off + 2 + len
  end
  return total
end

DissectorTable.get("udp.port"):add(UDP_PORT, p)
DissectorTable.get("tcp.port"):add(TCP_PORT, pl)
