package party.common.game;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionCodecTest {
    private final ByteBuffer b = ByteBuffer.allocate(1200);

    @Test void joinReq() {
        var m = new SessionCodec.JoinReq(0xFFFFFFFFL, 255);
        SessionCodec.encodeJoinReq(b, m);
        assertEquals(5, b.position());
        assertEquals(m, SessionCodec.decodeJoinReq(flipped()));
        assertDone();
    }

    @Test void joinReqExactBytes() {
        // the server peeks the token at this offset before a Connection exists, so pin the layout
        SessionCodec.encodeJoinReq(b, new SessionCodec.JoinReq(0xCAFEBABEL, 2));
        assertArrayEquals(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 2}, written());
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

    @Test void boardState() {
        var m = new SessionCodec.BoardState(255, 255, 255, 65535, List.of(
                new SessionCodec.BoardEntry(0, 32767, 5),
                new SessionCodec.BoardEntry(1, -32768, -32768),
                new SessionCodec.BoardEntry(2, 0, 0),
                new SessionCodec.BoardEntry(255, -1, 32767)));
        SessionCodec.encodeBoardState(b, m);
        assertEquals(m, SessionCodec.decodeBoardState(flipped()));
        assertDone();
    }

    @Test void minigameIntro() {
        var m = new SessionCodec.MinigameIntro(255, 65535);
        SessionCodec.encodeMinigameIntro(b, m);
        assertEquals(m, SessionCodec.decodeMinigameIntro(flipped()));
        assertDone();
    }

    @Test void minigameStart() {
        var m = new SessionCodec.MinigameStart(MinigameId.NEON_RACE.code, 65535, List.of(3, 0, 255, 1));
        SessionCodec.encodeMinigameStart(b, m);
        assertEquals(m, SessionCodec.decodeMinigameStart(flipped()));
        assertDone();
    }

    @Test void minigameEnd() {
        var m = new SessionCodec.MinigameEnd(255, 65535, List.of(
                new SessionCodec.EndEntry(0, 1, 5, 32767),
                new SessionCodec.EndEntry(1, 255, -32768, -32768),
                new SessionCodec.EndEntry(255, 1, 32767, 0)));
        SessionCodec.encodeMinigameEnd(b, m);
        assertEquals(m, SessionCodec.decodeMinigameEnd(flipped()));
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
}
