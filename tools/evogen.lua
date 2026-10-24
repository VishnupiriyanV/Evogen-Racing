-- Evogen Racing Wireshark dissector (UDP 47000). Copy into Wireshark's Personal Lua Plugins folder
-- (Help > About Wireshark > Folders), restart, then filter with:  evogen   or   evogen.type == 0x31
local p = Proto("evogen", "Evogen Racing protocol")

local types = {
  [0x01]="JOIN_REQ", [0x02]="JOIN_ACK", [0x03]="DISCONNECT", [0x04]="PING", [0x05]="CHALLENGE",
  [0x10]="SESSION_START", [0x11]="STANDINGS", [0x13]="PART_START", [0x14]="PART_END",
  [0x15]="SESSION_END", [0x16]="PLAYER_STATUS",
  [0x25]="EVENT", [0x30]="INPUT_CMD", [0x31]="SNAPSHOT",
  [0x5A]="DISCOVER", [0x5B]="ANNOUNCE",
  [0x59]="RV_REGISTER", [0x5C]="RV_LOOKUP", [0x5D]="RV_PEER", [0x5E]="RV_RELAY", [0x5F]="RV_PUNCH"
}
local parts = { [1]="QUALIFYING", [2]="RACE" }
local chans = { [0]="CONTROL", [1]="SESSION", [2]="TURN", [3]="REALTIME" }

local f_proto   = ProtoField.uint8("evogen.proto", "Proto", base.HEX)
local f_flags   = ProtoField.uint8("evogen.flags", "Flags", base.HEX)
local f_rel     = ProtoField.bool("evogen.flags.reliable", "Reliable", 8, nil, 0x01)
local f_ord     = ProtoField.bool("evogen.flags.ordered", "Ordered", 8, nil, 0x02)
local f_frag    = ProtoField.bool("evogen.flags.frag", "Fragment", 8, nil, 0x04)
local f_last    = ProtoField.bool("evogen.flags.fraglast", "Last fragment", 8, nil, 0x08)
local f_delta   = ProtoField.bool("evogen.flags.delta", "Delta", 8, nil, 0x10)
local f_auth    = ProtoField.bool("evogen.flags.auth", "Auth tag", 8, nil, 0x20)
local f_tag     = ProtoField.bytes("evogen.tag", "HMAC-SHA256/64 tag")
local f_type    = ProtoField.uint8("evogen.type", "Type", base.HEX, types)
local f_chan    = ProtoField.uint8("evogen.chan", "Channel", base.DEC, chans)
local f_seq     = ProtoField.uint16("evogen.seq", "Seq", base.DEC)
local f_ack     = ProtoField.uint16("evogen.ack", "Ack", base.DEC)
local f_ackbits = ProtoField.uint32("evogen.ackbits", "Ack bits", base.HEX)
local f_msgid   = ProtoField.uint16("evogen.msgid", "Message id", base.DEC)
local f_part    = ProtoField.uint8("evogen.part", "Weekend part", base.DEC, parts)
local f_payload = ProtoField.bytes("evogen.payload", "Body")

p.fields = { f_proto, f_flags, f_rel, f_ord, f_frag, f_last, f_delta, f_auth, f_tag, f_type, f_chan,
             f_seq, f_ack, f_ackbits, f_msgid, f_part, f_payload }

function p.dissector(buf, pinfo, tree)
  if buf:len() < 12 or buf(0,1):uint() ~= 0xA7 then return 0 end
  pinfo.cols.protocol = "EVOGEN"
  local t = tree:add(p, buf(), "Evogen Racing")
  t:add(f_proto, buf(0,1))
  local fl = t:add(f_flags, buf(1,1))
  fl:add(f_rel, buf(1,1)); fl:add(f_ord, buf(1,1)); fl:add(f_frag, buf(1,1))
  fl:add(f_last, buf(1,1)); fl:add(f_delta, buf(1,1)); fl:add(f_auth, buf(1,1))
  t:add(f_type, buf(2,1)); t:add(f_chan, buf(3,1))
  t:add(f_seq, buf(4,2)); t:add(f_ack, buf(6,2)); t:add(f_ackbits, buf(8,4))
  local typ = buf(2,1):uint()
  local off = 12
  local len = buf:len()
  if bit.band(buf(1,1):uint(), 0x20) ~= 0 and len >= off + 8 then
    len = len - 8
    t:add(f_tag, buf(len, 8))
  end
  if bit.band(buf(1,1):uint(), 0x01) ~= 0 and len >= off + 2 then
    t:add(f_msgid, buf(off,2)); off = off + 2
  end
  if typ >= 0x25 and len > off then t:add(f_part, buf(off,1)) end
  if len > off then t:add(f_payload, buf(off, len - off)) end
  pinfo.cols.info = string.format("%s seq=%d ack=%d", types[typ] or string.format("0x%02x", typ),
                                  buf(4,2):uint(), buf(6,2):uint())
  return buf:len()
end

DissectorTable.get("udp.port"):add(47000, p)
