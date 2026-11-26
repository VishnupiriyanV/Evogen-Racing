package evogen.common.game;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionCodecTest {
    private final ByteBuffer b = ByteBuffer.allocate(1200);

    @Test void joinReq() {
        var m = new SessionCodec.JoinReq(0xFFFFFFFFL, 255, 0x0123456789ABCDEFL, -1L);
        SessionCodec.encodeJoinReq(b, m);
        assertEquals(SessionCodec.JOIN_REQ_BYTES, b.position());
        assertEquals(m, SessionCodec.decodeJoinReq(flipped()));
        assertDone();
    }

    @Test void joinReqExactBytes() {
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(0xCAFEBABEL, 2));
        assertArrayEquals(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 2,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, written(), "first try: all-zero cookie");
    }

    @Test void challenge() {
        var m = new SessionCodec.Challenge(0x0102030405060708L, 0x1112131415161718L);
        SessionCodec.encodeChallenge(b, m);
        assertEquals(SessionCodec.CHALLENGE_BYTES, b.position());
        assertEquals(m, SessionCodec.decodeChallenge(flipped()));
        assertDone();
    }

    @Test void playerInfoExactBytes() {
        new PlayerInfo(3, "Ab", 7, 1, true, true).write(b);
        assertArrayEquals(new byte[] {3, 2, 'A', 'b', 7, 1, 3}, written());
    }

    @Test void joinAck() {
        var m = new SessionCodec.JoinAck(255, 0xFFFFFFFFL, 255);
        SessionCodec.encodeJoinAck(b, m);
        assertEquals(m, SessionCodec.decodeJoinAck(flipped()));
        assertDone();
    }

    @Test void disconnect() {
        SessionCodec.encodeDisconnect(b, SessionCodec.REASON_SHUTDOWN);
        SessionCodec.encodeDisconnect(b, 255);
        ByteBuffer r = flipped();
        assertEquals(3, SessionCodec.decodeDisconnect(r));
        assertEquals(255, SessionCodec.decodeDisconnect(r));
        assertDone();
    }

    @Test void sessionStart() {
        var m = new SessionCodec.SessionStart(255, List.of(1, 2, 3, 255), List.of(
                new PlayerInfo(0, "Sixteen-chars-ok", 255, 0, false, true),
                new PlayerInfo(1, "Bot 2", 0, 1, true, true),
                new PlayerInfo(2, "ñandú", 7, 2, false, false),
                new PlayerInfo(255, "x", 1, 3, true, false)));
        SessionCodec.encodeSessionStart(b, m);
        assertEquals(m, SessionCodec.decodeSessionStart(flipped()));
        assertDone();
    }

    @Test void standings() {
        var m = new SessionCodec.Standings(255, 255, 255, 65535, List.of(
                new SessionCodec.StandingsEntry(0, 32767, 25),
                new SessionCodec.StandingsEntry(1, -32768, -32768),
                new SessionCodec.StandingsEntry(2, 0, 0),
                new SessionCodec.StandingsEntry(255, -1, 32767)));
        SessionCodec.encodeStandings(b, m);
        assertEquals(m, SessionCodec.decodeStandings(flipped()));
        assertDone();
    }

    @Test void partStart() {
        var m = new SessionCodec.PartStart(WeekendPart.RACE.code, 255, 255, 65535, 65535, List.of(3, 0, 255, 1));
        SessionCodec.encodePartStart(b, m);
        assertEquals(m, SessionCodec.decodePartStart(flipped()));
        assertDone();
    }

    @Test void partStartExactBytes() {
        SessionCodec.encodePartStart(b, new SessionCodec.PartStart(1, 2, 3, 90, 1800, List.of(1, 0)));
        assertArrayEquals(new byte[] {1, 2, 3, 0, 90, 0x07, 0x08, 2, 1, 0}, written());
    }

    @Test void partStartCarriesTheWeather() {
        var wet = new SessionCodec.PartStart(2, 5, 3, 90, 0, List.of(1, 0), 1);
        SessionCodec.encodePartStart(b, wet);
        assertArrayEquals(new byte[] {2, 5, 3, 0, 90, 0, 0, 2, 1, 0, 1}, written(), "weather u8 appended");
        assertEquals(wet, SessionCodec.decodePartStart(flipped()));
        assertDone();
    }

    @Test void partStartFromAnOlderServerIsDry() {
        java.nio.ByteBuffer old = java.nio.ByteBuffer.wrap(new byte[] {1, 2, 3, 0, 90, 0x07, 0x08, 2, 1, 0});
        var m = SessionCodec.decodePartStart(old);
        assertEquals(0, m.weather());
        assertEquals(SessionCodec.NIGHT, m.timeOfDay());
    }

    @Test void partStartCarriesTheTimeOfDay() {
        var day = new SessionCodec.PartStart(2, 5, 3, 90, 0, List.of(1, 0), 0, SessionCodec.DAY);
        SessionCodec.encodePartStart(b, day);
        assertArrayEquals(new byte[] {2, 5, 3, 0, 90, 0, 0, 2, 1, 0, 0, 1}, written(), "dry weather written before the time");
        assertEquals(day, SessionCodec.decodePartStart(flipped()));
        assertDone();
    }

    @Test void wetDuskRoundTrips() {
        var m = new SessionCodec.PartStart(1, 0, 2, 90, 1800, List.of(0), 1, SessionCodec.DUSK);
        SessionCodec.encodePartStart(b, m);
        assertEquals(m, SessionCodec.decodePartStart(flipped()));
        assertDone();
    }

    @Test void dryNightAddsNoBytes() {
        SessionCodec.encodePartStart(b, new SessionCodec.PartStart(1, 2, 3, 90, 1800, List.of(1, 0), 0, SessionCodec.NIGHT));
        assertArrayEquals(new byte[] {1, 2, 3, 0, 90, 0x07, 0x08, 2, 1, 0}, written());
    }

    @Test void partEnd() {
        var m = new SessionCodec.PartEnd(255, 255, 65535, List.of(
                new SessionCodec.ResultEntry(0, 1, 25, 32767, 1234),
                new SessionCodec.ResultEntry(1, 255, -32768, -32768, SessionCodec.NO_LAP),
                new SessionCodec.ResultEntry(255, 1, 32767, 0, 0)));
        SessionCodec.encodePartEnd(b, m);
        assertEquals(m, SessionCodec.decodePartEnd(flipped()));
        assertDone();
    }

    @Test void sessionEnd() {
        var m = new SessionCodec.SessionEnd(65535, List.of(
                new SessionCodec.FinalEntry(0, 32767, 1),
                new SessionCodec.FinalEntry(1, -32768, 255),
                new SessionCodec.FinalEntry(255, 0, 2)));
        SessionCodec.encodeSessionEnd(b, m);
        assertEquals(m, SessionCodec.decodeSessionEnd(flipped()));
        assertDone();
    }

    @Test void playerStatus() {
        SessionCodec.encodePlayerStatus(b, new SessionCodec.PlayerStatus(255, true));
        SessionCodec.encodePlayerStatus(b, new SessionCodec.PlayerStatus(0, false));
        ByteBuffer r = flipped();
        assertEquals(new SessionCodec.PlayerStatus(255, true), SessionCodec.decodePlayerStatus(r));
        assertEquals(new SessionCodec.PlayerStatus(0, false), SessionCodec.decodePlayerStatus(r));
        assertDone();
    }

    @Test void emptyListsRoundTrip() {
        var m = new SessionCodec.SessionStart(0, List.of(), List.of());
        SessionCodec.encodeSessionStart(b, m);
        assertEquals(m, SessionCodec.decodeSessionStart(flipped()));
        assertDone();
    }

    private byte[] written() {
        byte[] out = new byte[b.position()];
        b.flip().get(out);
        return out;
    }

    private ByteBuffer flipped() {
        b.flip();
        return b;
    }

    private void assertDone() {
        assertFalse(b.hasRemaining(), "decoder left bytes unread");
    }

    @Test void playerInfoCarriesTheTeamInFlagBits2And3() {
        new PlayerInfo(3, "Ab", 7, 1, true, true, 2).write(b);
        assertArrayEquals(new byte[] {3, 2, 'A', 'b', 7, 1, 3 | (2 << 2)}, written());
        for (int team = 0; team < PlayerInfo.TEAMS; team++) {
            b.clear();
            var p = new PlayerInfo(15, "Zed", 0, 15, false, true, team);
            p.write(b);
            assertEquals(p, PlayerInfo.read(flipped()));
        }
    }
}
