package evogen.common.game.race;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import evogen.common.net.Connection;
import static org.junit.jupiter.api.Assertions.*;

/** E-GAME-6: the .trk text format, the TRACK_DATA bytes and the deterministic build. */
class TrackFileTest {
    private static final String KIDNEY = "../tracks/kidney.trk";

    private static TrackFile.Data kidney() throws Exception {
        return TrackFile.parse(Files.readString(Path.of(KIDNEY)));
    }

    private static TrackFile.Data square(int n) {
        int[] xs = new int[n], ys = new int[n];
        for (int i = 0; i < n; i++) {
            // points round a 3000 x 3000 square, evenly spaced along its perimeter
            int d = (int) ((long) i * 12000 / n), side = d / 3000, at = d % 3000;
            int x = side == 0 ? at : side == 1 ? 3000 : side == 2 ? 3000 - at : 0;
            int y = side == 0 ? 0 : side == 1 ? at : side == 2 ? 3000 : 3000 - at;
            xs[i] = 400 + x;
            ys[i] = 400 + y;
        }
        return new TrackFile.Data("Square", 3800, 3800, 40, 2, xs[0], ys[0], xs, ys, new int[0], new int[0],
                new int[] {0}, new int[] {n / 8});
    }

    @Test void textRoundTrips() throws Exception {
        TrackFile.Data d = kidney();
        assertEquals("Kidney", d.name());
        assertEquals(13, d.xs().length);
        TrackFile.Data back = TrackFile.parse(TrackFile.write(d));
        assertTrue(back.sameAs(d));
        assertEquals(TrackFile.write(d), TrackFile.write(back), "writing is stable");
    }

    @Test void textAcceptsCommentsDefaultsAndExplicitCheckpoints() {
        TrackFile.Data d = TrackFile.parse("""
                # a comment
                name Mini   # trailing comment
                world 1000 800

                point 200 200
                point 800 200
                point 800 600
                point 200 600
                checkpoint 800 400
                checkpoint 500 600
                """);
        assertEquals(36, d.halfWidth(), "default half-width");
        assertEquals(3, d.laps(), "default laps");
        assertEquals(200, d.startX(), "the line defaults to point 0");
        Track t = TrackFile.build(d);
        assertEquals(3, t.checkpointCount(), "the line plus two checkpoints");
        for (int c = 0; c < t.checkpointCount(); c++) assertTrue(t.isOnRoad(t.cpX[c], t.cpY[c]), "checkpoint " + c + " snapped onto the road");
        assertTrue(t.cpX[1] > 700 && t.cpY[2] > 500, "in the given order");
        assertTrue(t.drsFrom.length > 0, "a DRS zone on the longest straight by default");
    }

    @Test void badFilesSayWhatIsWrong() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TrackFile.parse("name X\nworld 1000 1000\npoint 10 10\npoint 900 10\npoint 900 900\npoint 10 900\n"));
        assertTrue(e.getMessage().contains("outside"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> TrackFile.parse("name X\nworld 1000 1000\nwobble 3\n"));
        assertTrue(e.getMessage().contains("line 3"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TrackFile.parse("world 1000 1000\npoint 100 100\n"));
        assertThrows(IllegalArgumentException.class, () -> TrackFile.parse("name X\nworld 1000 1000\npoint 1 2 3\n"));
    }

    @Test void bytesRoundTripAndTheBiggestTrackFitsOneReliableMessage() throws Exception {
        TrackFile.Data d = kidney();
        ByteBuffer b = ByteBuffer.allocate(TrackFile.encodedSize(d));
        TrackFile.encode(b, 40, d);
        assertFalse(b.hasRemaining(), "encodedSize is exact");
        b.flip();
        Object[] r = TrackFile.decode(b);
        assertEquals(40, r[0]);
        assertTrue(((TrackFile.Data) r[1]).sameAs(d));

        TrackFile.Data big = square(TrackFile.MAX_POINTS);
        assertTrue(TrackFile.encodedSize(big) <= Connection.MAX_RELIABLE_BODY,
                TrackFile.encodedSize(big) + " bytes for " + TrackFile.MAX_POINTS + " points");
        ByteBuffer short_ = ByteBuffer.wrap(new byte[] {40, 3, 'a'});
        assertThrows(IllegalArgumentException.class, () -> TrackFile.decode(short_));
    }

    @Test void buildIsDeterministicAndMatchesOverTheWire() throws Exception {
        TrackFile.Data d = kidney();
        Track a = TrackFile.build(d);
        ByteBuffer b = ByteBuffer.allocate(TrackFile.encodedSize(d));
        TrackFile.encode(b, 41, d);
        b.flip();
        Track c = TrackFile.build((TrackFile.Data) TrackFile.decode(b)[1]);
        assertArrayEquals(a.xs, c.xs);
        assertArrayEquals(a.startX, c.startX);
        assertArrayEquals(a.cpY, c.cpY);
        assertEquals(a.startHeading, c.startHeading);
        int[] in = CarSimTest.inputs(3, 400);
        CarState s1 = new CarState(), s2 = new CarState();
        s1.reset(a, 0);
        s2.reset(c, 0);
        for (int x : in) {
            CarSim.step(s1, x, false, a);
            CarSim.step(s2, x, false, c);
        }
        assertEquals(s1.hash(), s2.hash());
        assertTrue(a.gripLimited, "custom circuits drive like the real ones");
        assertEquals(Tracks.GRID_SLOTS, a.startX.length);
    }

    @Test void headingSearchFindsTheDirection() {
        assertEquals(0, TrackFile.headingOf(100, 0));
        assertEquals(16384, TrackFile.headingOf(0, 100));
        assertEquals(32768, TrackFile.headingOf(-100, 0));
        int diag = TrackFile.headingOf(100, 100);
        assertTrue(Math.abs(diag - 8192) <= 16, "45 degrees: " + diag);
    }

    @Test void registryGivesCustomTracksStableIds() throws Exception {
        TrackFile.Data d = kidney();
        int id = Tracks.registerNew(d);
        assertTrue(id >= Tracks.FIRST_CUSTOM_ID);
        assertEquals(id, Tracks.registerNew(d), "the same name keeps its id");
        assertEquals(id, Tracks.idOf("kidney"));
        assertTrue(Tracks.isCustom(id) && Tracks.known(id));
        assertEquals("Kidney", Tracks.byId(id).name);
        assertNotNull(RaceCodec.trackOf(new int[] {id, 3, 0}));
        assertNull(RaceCodec.trackOf(new int[] {Tracks.MAX_ID, 3, 0}), "unknown custom id: wait for TRACK_DATA");
        TrackFile.Data monza = new TrackFile.Data("Monza", d.worldW(), d.worldH(), d.halfWidth(), d.laps(), d.startX(),
                d.startY(), d.xs(), d.ys(), d.cpX(), d.cpY(), d.drsFrom(), d.drsTo());
        assertThrows(IllegalArgumentException.class, () -> Tracks.registerNew(monza), "built-in names are taken");
        byte[] msg = TrackFile.message(id);
        assertEquals(id, TrackFile.receive(ByteBuffer.wrap(msg)));
    }

    @Test void customTrackWithTyresGetsAPitLane() throws Exception {
        Track t = TrackFile.build(kidney()).withTyres();
        assertTrue(t.pitXs.length > 0);
        assertTrue(t.inPitLane(t.pitBoxX, t.pitBoxY));
    }
}
