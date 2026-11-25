package evogen.client.games.race;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import evogen.common.game.WeekendPart;
import evogen.common.net.Connection;
import evogen.common.net.MsgType;
import evogen.netclient.NetEvent;
import static org.junit.jupiter.api.Assertions.*;

class EarlyTrackMessagesTest {
    private static final int RACE = WeekendPart.RACE.code, QUALI = WeekendPart.QUALIFYING.code;
    private static final int EV_TRACK = 0x25;

    private static NetEvent.Message turn(int part, int type) {
        return new NetEvent.Message(Connection.CH_TURN, type, new byte[] {(byte) part, 1, 2});
    }

    private static List<NetEvent.Message> drain(EarlyTrackMessages e, int part) {
        List<NetEvent.Message> got = new ArrayList<>();
        e.drainFor(part, got::add);
        return got;
    }

    @Test void trackEventThatBeatsPartStartIsDelivered() {
        EarlyTrackMessages e = new EarlyTrackMessages();
        e.offer(turn(RACE, EV_TRACK));
        e.onSessionMessage(MsgType.PART_START); // PART_START must not clear it
        List<NetEvent.Message> got = drain(e, RACE);
        assertEquals(1, got.size());
        assertEquals(EV_TRACK, got.get(0).type());
        assertEquals(0, e.size());
    }

    @Test void messagesOfAnotherPartAreDiscarded() {
        EarlyTrackMessages e = new EarlyTrackMessages();
        e.offer(turn(QUALI, EV_TRACK));
        e.offer(turn(RACE, EV_TRACK));
        assertEquals(1, drain(e, RACE).size());
        assertEquals(0, e.size());
    }

    @Test void partEndAndSessionEndClearTheQueue() {
        EarlyTrackMessages e = new EarlyTrackMessages();
        e.offer(turn(RACE, EV_TRACK));
        e.onSessionMessage(MsgType.PART_END);
        assertTrue(drain(e, RACE).isEmpty());
        e.offer(turn(RACE, EV_TRACK));
        e.onSessionMessage(MsgType.SESSION_END);
        assertTrue(drain(e, RACE).isEmpty());
    }

    @Test void realtimeMessagesAreNotKept() {
        EarlyTrackMessages e = new EarlyTrackMessages();
        e.offer(new NetEvent.Message(Connection.CH_REALTIME, 0x31, new byte[] {(byte) RACE, 0}));
        assertEquals(0, e.size());
    }

    @Test void theQueueIsBoundedAndDropsTheOldest() {
        EarlyTrackMessages e = new EarlyTrackMessages();
        for (int i = 0; i < EarlyTrackMessages.MAX_PENDING + 10; i++) e.offer(turn(RACE, i & 0xFF));
        assertEquals(EarlyTrackMessages.MAX_PENDING, e.size());
        assertEquals(10 & 0xFF, drain(e, RACE).get(0).type(), "the first ten were dropped");
    }
}
