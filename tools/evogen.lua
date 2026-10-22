-- Mini Party Wireshark dissector (UDP 47000). Copy into Wireshark's Personal Lua Plugins folder
-- (Help > About Wireshark > Folders), restart, then filter with:  miniparty   or   miniparty.type == 0x26
local p = Proto("miniparty", "Mini Party protocol")

local types = {
  [0x01]="JOIN_REQ", [0x02]="JOIN_ACK", [0x03]="DISCONNECT", [0x04]="PING",
  [0x10]="SESSION_START", [0x11]="BOARD_STATE", [0x12]="MINIGAME_INTRO", [0x13]="MINIGAME_START",
  [0x14]="MINIGAME_END", [0x15]="SESSION_END", [0x16]="PLAYER_STATUS",
  [0x20]="TURN_PROMPT", [0x21]="TURN_ACTION", [0x22]="COMMIT", [0x23]="NONCE", [0x24]="REVEAL",
  [0x25]="EVENT", [0x26]="PRIVATE_EVENT", [0x30]="INPUT_CMD", [0x31]="SNAPSHOT"
}
local chans = { [0]="CONTROL", [1]="SESSION", [2]="TURN", [3]="REALTIME" }

local f_proto   = ProtoField.uint8("miniparty.proto", "Proto", base.HEX)
local f_flags   = ProtoField.uint8("miniparty.flags", "Flags", base.HEX)
local f_rel     = ProtoField.bool("miniparty.flags.reliable", "Reliable", 8, nil, 0x01)
local f_ord     = ProtoField.bool("miniparty.flags.ordered", "Ordered", 8, nil, 0x02)
local f_frag    = ProtoField.bool("miniparty.flags.frag", "Fragment", 8, nil, 0x04)
local f_last    = ProtoField.bool("miniparty.flags.fraglast", "Last fragment", 8, nil, 0x08)
local f_delta   = ProtoField.bool("miniparty.flags.delta", "Delta", 8, nil, 0x10)
local f_type    = ProtoField.uint8("miniparty.type", "Type", base.HEX, types)
local f_chan    = ProtoField.uint8("miniparty.chan", "Channel", base.DEC, chans)
local f_seq     = ProtoField.uint16("miniparty.seq", "Seq", base.DEC)
local f_ack     = ProtoField.uint16("miniparty.ack", "Ack", base.DEC)
local f_ackbits = ProtoField.uint32("miniparty.ackbits", "Ack bits", base.HEX)
local f_msgid   = ProtoField.uint16("miniparty.msgid", "Message id", base.DEC)
local f_game    = ProtoField.uint8("miniparty.game", "Game id", base.DEC)
local f_payload = ProtoField.bytes("miniparty.payload", "Body")

p.fields = { f_proto, f_flags, f_rel, f_ord, f_frag, f_last, f_delta, f_type, f_chan,
             f_seq, f_ack, f_ackbits, f_msgid, f_game, f_payload }

function p.dissector(buf, pinfo, tree)
  if buf:len() < 12 or buf(0,1):uint() ~= 0xA7 then return 0 end
  pinfo.cols.protocol = "MINIPARTY"
  local t = tree:add(p, buf(), "Mini Party")
  t:add(f_proto, buf(0,1))
  local fl = t:add(f_flags, buf(1,1))
  fl:add(f_rel, buf(1,1)); fl:add(f_ord, buf(1,1)); fl:add(f_frag, buf(1,1))
  fl:add(f_last, buf(1,1)); fl:add(f_delta, buf(1,1))
  t:add(f_type, buf(2,1)); t:add(f_chan, buf(3,1))
  t:add(f_seq, buf(4,2)); t:add(f_ack, buf(6,2)); t:add(f_ackbits, buf(8,4))
  local typ = buf(2,1):uint()
  local off = 12
  if bit.band(buf(1,1):uint(), 0x01) ~= 0 and buf:len() >= off + 2 then
    t:add(f_msgid, buf(off,2)); off = off + 2
  end
  if typ >= 0x20 and buf:len() > off then t:add(f_game, buf(off,1)) end
  if buf:len() > off then t:add(f_payload, buf(off)) end
  pinfo.cols.info = string.format("%s seq=%d ack=%d", types[typ] or string.format("0x%02x", typ),
                                  buf(4,2):uint(), buf(6,2):uint())
  return buf:len()
end

DissectorTable.get("udp.port"):add(47000, p)
