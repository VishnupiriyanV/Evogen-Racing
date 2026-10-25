package evogen.common.game.race;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** E-GAME-7: item boxes, the draw, using items and oil. */
class KartItemsTest {
    private static final Track KART = Tracks.MONZA.withKart();

    static final class Log implements KartItems.Listener {
        final List<String> events = new ArrayList<>();
        @Override public void got(int id, int item) { events.add("got " + id + " " + item); }
        @Override public void used(int id, int item, int x, int y) { events.add("used " + id + " " + item); }
        @Override public void oilHit(int id, int x, int y) { events.add("oil " + id); }
        @Override public void boxTaken(int box, int respawnTicks) { events.add("box " + box); }
    }

    private static CarState at(int x, int y) {
        CarState s = new CarState();
        s.reset(KART, 0);
        s.x = x << 16;
        s.y = y << 16;
        return s;
    }

    @Test void everyTrackGetsNineBoxesOnTheRoad() {
        for (Track t : Tracks.ALL) {
            int[][] b = KartItems.boxPositions(t);
            assertEquals(9, b[0].length);
            for (int i = 0; i < b[0].length; i++) assertTrue(t.isOnRoad(b[0][i], b[1][i]), t.name + " box " + i);
        }
    }

    @Test void drivingThroughABoxGivesAnItemAndItRespawnsAfterThreeSeconds() {
        KartItems k = new KartItems(KART, 1);
        Log log = new Log();
        CarState c = at(k.boxX[4], k.boxY[4]);
        k.tick(100, new CarState[] {c}, log);
        assertNotEquals(KartItems.NONE, c.item);
        assertEquals(List.of("got 0 " + c.item, "box 4"), log.events);
        assertFalse(k.boxLive(4, 100 + KartItems.RESPAWN_TICKS - 1));
        assertTrue(k.boxLive(4, 100 + KartItems.RESPAWN_TICKS));
        log.events.clear();
        k.tick(101, new CarState[] {c}, log);
        assertTrue(log.events.isEmpty(), "one item at a time");
    }

    @Test void sameSeedSameItemsAndBackmarkersGetMoreBoosts() {
        int leaderBoost = 0, lastBoost = 0;
        for (long seed = 0; seed < 400; seed++) {
            KartItems a = new KartItems(KART, seed), b = new KartItems(KART, seed);
            assertEquals(a.draw(0, 4), b.draw(0, 4));
            if (new KartItems(KART, seed).draw(0, 4) == KartItems.BOOST) leaderBoost++;
            if (new KartItems(KART, seed).draw(3, 4) == KartItems.BOOST) lastBoost++;
        }
        assertTrue(lastBoost > 2 * leaderBoost, "last " + lastBoost + " vs leader " + leaderBoost + " boosts in 400");
    }

    @Test void boostRaisesTopSpeedForOneAndAHalfSeconds() {
        CarState s = new CarState();
        s.reset(KART, 0);
        for (int i = 0; i < 60; i++) CarSim.step(s, Buttons.THROTTLE, false, KART);
        assertEquals(CarSim.MAX_SPEED, s.speed);
        s.item = KartItems.BOOST;
        CarSim.step(s, Buttons.THROTTLE | Buttons.ACTION, false, KART);
        assertEquals(KartItems.NONE, s.item);
        assertEquals(KartItems.BOOST, s.usedItem);
        assertFalse(s.drsOpen, "ACTION is not DRS in kart mode");
        for (int i = 0; i < 20; i++) CarSim.step(s, Buttons.THROTTLE, false, KART);
        assertTrue(s.speed > CarSim.MAX_SPEED * 12 / 10, "boosted: " + s.speed);
        for (int i = 0; i < 90; i++) CarSim.step(s, Buttons.THROTTLE, false, KART);
        assertEquals(0, s.boostTicks);
        assertEquals(CarSim.MAX_SPEED, s.speed, "back to normal");
    }

    @Test void oilSlowsTheCarBehindAndTheShieldSoaksItUp() {
        KartItems k = new KartItems(KART, 2);
        Log log = new Log();
        CarState dropper = at(1000, 1000);
        dropper.heading = 0;
        dropper.usedItem = KartItems.OIL;
        k.tick(10, new CarState[] {dropper, null}, log);
        assertEquals(1, k.slickCount());
        assertEquals(1000 - KartItems.OIL_BEHIND_PX, k.slickX(0), "dropped behind the car");
        CarState victim = at(k.slickX(0), k.slickY(0));
        victim.speed = 6 << 16;
        k.tick(11, new CarState[] {dropper, victim}, log);
        assertEquals((6 << 16) / 3, victim.speed);
        assertNotEquals(0, victim.lat, "spun sideways");
        assertEquals(0, k.slickCount(), "the slick is used up");
        assertTrue(log.events.contains("oil 1"));

        dropper.usedItem = KartItems.OIL;
        k.tick(12, new CarState[] {dropper, null}, log);
        CarState shielded = at(k.slickX(0), k.slickY(0));
        shielded.speed = 6 << 16;
        shielded.shieldTicks = 50;
        k.tick(13, new CarState[] {dropper, shielded}, log);
        assertEquals(6 << 16, shielded.speed, "no slowdown with a shield");
        assertEquals(0, shielded.shieldTicks, "but the shield is gone");
    }

    @Test void theDropperIsSafeFromItsOwnOilForASecond() {
        KartItems k = new KartItems(KART, 3);
        Log log = new Log();
        CarState c = at(1000, 1000);
        c.usedItem = KartItems.OIL;
        k.tick(0, new CarState[] {c}, log);
        c.x = k.slickX(0) << 16;
        c.y = k.slickY(0) << 16;
        c.speed = 4 << 16;
        k.tick(5, new CarState[] {c}, log);
        assertEquals(4 << 16, c.speed);
        k.tick(KartItems.OIL_OWNER_GRACE_TICKS, new CarState[] {c}, log);
        assertEquals((4 << 16) / 3, c.speed, "after the grace time it is just oil");
    }

    @Test void kartStateReplaysAndTravelsInTheOwnCarBlock() {
        CarState own = new CarState();
        own.reset(KART, 0);
        own.item = KartItems.SHIELD;
        own.boostTicks = 7;
        own.shieldTicks = 140;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(256);
        b.putInt(1);
        RaceCodec.writeSnapshot(b, -1, 1, 0, 0, RaceCodec.FORMAT_QUANT, own, 0, new RemoteCar[RaceCodec.MAX_PLAYERS], null);
        b.flip();
        CarState back = RaceCodec.read(b, t -> null).own();
        assertTrue(back.sameAs(own));
        assertEquals(KartItems.SHIELD, back.item);
        java.nio.ByteBuffer ev = java.nio.ByteBuffer.allocate(16);
        RaceCodec.writeTrack(ev, 1, 3, RaceCodec.trackFlags(KART));
        ev.flip();
        ev.get();
        assertTrue(RaceCodec.trackOf(RaceCodec.readTrack(ev)).kart);
    }

    @Test void eventsRoundTrip() {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(32);
        RaceCodec.writeItemGot(b, 15, KartItems.OIL);
        RaceCodec.writeItemUsed(b, 3, KartItems.BOOST, 3999, -5);
        RaceCodec.writeOilHit(b, 2, 100, 200);
        RaceCodec.writeBoxTaken(b, 8, 90);
        b.flip();
        assertEquals(RaceCodec.EV_ITEM_GOT, b.get());
        assertArrayEquals(new int[] {15, KartItems.OIL}, RaceCodec.readItemGot(b));
        assertEquals(RaceCodec.EV_ITEM_USED, b.get());
        assertArrayEquals(new int[] {3, KartItems.BOOST, 3999, -5}, RaceCodec.readItemUsed(b));
        assertEquals(RaceCodec.EV_OIL_HIT, b.get());
        assertArrayEquals(new int[] {2, 100, 200}, RaceCodec.readOilHit(b));
        assertEquals(RaceCodec.EV_BOX_TAKEN, b.get());
        assertArrayEquals(new int[] {8, 90}, RaceCodec.readBoxTaken(b));
        assertFalse(b.hasRemaining());
    }
}
