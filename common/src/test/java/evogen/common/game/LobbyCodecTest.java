package evogen.common.game;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LobbyCodecTest {
    private final ByteBuffer b = ByteBuffer.allocate(1024);

    @Test void hello() {
        var m = new LobbyCodec.Hello(255, 0xFFFFFFFFL, "Sixteen-chars-ok", 255, true);
        LobbyCodec.encodeHello(b, m);
        assertEquals(m, LobbyCodec.decodeHello(flipped()));
        assertDone();
    }

    @Test void newPlayerHelloHasZeroToken() {
        var m = new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Ana", 0, false);
        LobbyCodec.encodeHello(b, m);
        assertEquals(m, LobbyCodec.decodeHello(flipped()));
    }

    @Test void helloCutsLongNames() {
        LobbyCodec.encodeHello(b, new LobbyCodec.Hello(1, 5, "abcdefghijklmnopqrstuvwxyz", 2, false));
        assertEquals("abcdefghijklmnop", LobbyCodec.decodeHello(flipped()).name());
    }

    @Test void welcome() {
        var m = new LobbyCodec.Welcome(255, 0xFFFFFFFFL, 65535, 255, true, 0x0123456789ABCDEFL, -2L);
        LobbyCodec.encodeWelcome(b, m);
        assertEquals(m, LobbyCodec.decodeWelcome(flipped()));
        assertDone();
    }

    @Test void lobbyStateWithFourSeats() {
        var m = new LobbyCodec.LobbyState(LobbyCodec.PHASE_COUNTDOWN, 65535, List.of(
                new LobbyCodec.LobbySeat(new PlayerInfo(0, "Ana", 3, 0, false, true), true),
                new LobbyCodec.LobbySeat(new PlayerInfo(1, "Bot 1", 1, 1, true, true), true),
                new LobbyCodec.LobbySeat(new PlayerInfo(2, "Zoë", 255, 2, false, false), false),
                new LobbyCodec.LobbySeat(new PlayerInfo(255, "", 0, 3, true, false), false)));
        LobbyCodec.encodeLobbyState(b, m);
        assertEquals(m, LobbyCodec.decodeLobbyState(flipped()));
        assertDone();
    }

    @Test void emptyLobby() {
        var m = new LobbyCodec.LobbyState(LobbyCodec.PHASE_LOBBY, 0, List.of());
        LobbyCodec.encodeLobbyState(b, m);
        assertEquals(m, LobbyCodec.decodeLobbyState(flipped()));
    }

    @Test void smallMessages() {
        LobbyCodec.encodeSetReady(b, true);
        LobbyCodec.encodeSetReady(b, false);
        LobbyCodec.encodeSetAvatar(b, 255);
        LobbyCodec.encodeReject(b, LobbyCodec.REJECT_IN_PROGRESS);
        LobbyCodec.encodeSetTransport(b, LobbyCodec.TRANSPORT_TCP);
        ByteBuffer r = flipped();
        assertTrue(LobbyCodec.decodeSetReady(r));
        assertFalse(LobbyCodec.decodeSetReady(r));
        assertEquals(255, LobbyCodec.decodeSetAvatar(r));
        assertEquals("Game in progress", LobbyCodec.decodeReject(r));
        assertEquals(LobbyCodec.TRANSPORT_TCP, LobbyCodec.decodeSetTransport(r));
        assertDone();
    }

    private ByteBuffer flipped() {
        b.flip();
        return b;
    }

    private void assertDone() {
        assertFalse(b.hasRemaining(), "decoder left bytes unread");
    }

    @Test void setTeam() {
        LobbyCodec.encodeSetTeam(b, 3);
        assertEquals(3, LobbyCodec.decodeSetTeam(flipped()));
        assertDone();
    }

    @Test void lobbyStateKeepsTeams() {
        var m = new LobbyCodec.LobbyState(LobbyCodec.PHASE_LOBBY, 0, List.of(
                new LobbyCodec.LobbySeat(new PlayerInfo(0, "Ana", 3, 0, false, true, 1), true),
                new LobbyCodec.LobbySeat(new PlayerInfo(1, "Ben", 1, 1, true, true, 3), false)));
        LobbyCodec.encodeLobbyState(b, m);
        assertEquals(m, LobbyCodec.decodeLobbyState(flipped()));
    }

    @Test void spectatorHelloAndSpectatorCount() {
        var m = new LobbyCodec.Hello(LobbyCodec.PROTO_VERSION, 0, "Eve", 2, false, true);
        LobbyCodec.encodeHello(b, m);
        assertEquals(LobbyCodec.HELLO_SPECTATOR, b.get(b.position() - 1), "flags byte: bit1 spectator");
        assertEquals(m, LobbyCodec.decodeHello(flipped()));
        assertDone();
        b.clear();
        var ls = new LobbyCodec.LobbyState(LobbyCodec.PHASE_IN_SESSION, 0, List.of(), 8);
        LobbyCodec.encodeLobbyState(b, ls);
        assertEquals(ls, LobbyCodec.decodeLobbyState(flipped()));
        assertDone();
    }

    @org.junit.jupiter.api.Test void lobbyStateCarriesTheRaceLength() {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(64);
        LobbyCodec.encodeLobbyState(b, new LobbyCodec.LobbyState(LobbyCodec.PHASE_LOBBY, 0, java.util.List.of(), 2, LobbyCodec.LENGTH_LONG, true));
        b.flip();
        LobbyCodec.LobbyState s = LobbyCodec.decodeLobbyState(b);
        org.junit.jupiter.api.Assertions.assertTrue(s.damage());
        org.junit.jupiter.api.Assertions.assertEquals(LobbyCodec.LENGTH_LONG, s.length());
        org.junit.jupiter.api.Assertions.assertEquals(2, s.spectators());
        // the old layout (no length byte) reads as the tracks' own laps
        java.nio.ByteBuffer old = java.nio.ByteBuffer.allocate(64);
        old.put((byte) 0).putShort((short) 0).put((byte) 0).put((byte) 1).flip();
        org.junit.jupiter.api.Assertions.assertEquals(LobbyCodec.LENGTH_TRACK, LobbyCodec.decodeLobbyState(old).length());
        old.rewind();
        org.junit.jupiter.api.Assertions.assertFalse(LobbyCodec.decodeLobbyState(old).damage(), "old layout: damage off");
        java.nio.ByteBuffer sd = java.nio.ByteBuffer.allocate(4);
        LobbyCodec.encodeSetDamage(sd, true);
        sd.flip();
        org.junit.jupiter.api.Assertions.assertTrue(LobbyCodec.decodeSetDamage(sd));
        java.nio.ByteBuffer set = java.nio.ByteBuffer.allocate(4);
        LobbyCodec.encodeSetLength(set, LobbyCodec.LENGTH_SHORT);
        set.flip();
        org.junit.jupiter.api.Assertions.assertEquals(LobbyCodec.LENGTH_SHORT, LobbyCodec.decodeSetLength(set));
    }
}
