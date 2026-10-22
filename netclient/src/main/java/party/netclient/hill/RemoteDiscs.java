package party.netclient.hill;

import party.common.game.hill.HillCodec;
import party.common.game.race.RemoteCar;

public final class RemoteDiscs {
    private static final double TWO_PI = Math.PI * 2;
    private static final int HEADING_STEPS = 256;

    private RemoteDiscs() {}

    public static RemoteCar[] toCars(HillCodec.RemoteDisc[] discs) {
        RemoteCar[] out = new RemoteCar[discs.length];
        for (int id = 0; id < discs.length; id++) {
            HillCodec.RemoteDisc d = discs[id];
            if (d == null) continue;
            RemoteCar c = new RemoteCar();
            c.qx = d.qx();
            c.qy = d.qy();
            double h = Math.atan2(d.qvy(), d.qvx());
            c.qh = (int) Math.round(h / TWO_PI * HEADING_STEPS) & (HEADING_STEPS - 1);
            c.qs = d.respawning() ? 0 : (int) Math.round(Math.hypot(d.qvx(), d.qvy()));
            c.flags = d.flags();
            c.present = true;
            out[id] = c;
        }
        return out;
    }

    public static int flagsAt(party.netclient.race.SnapshotBuffer buf, int playerId, double renderTick) {
        int t = (int) Math.floor(renderTick);
        for (int back = 0; back < party.netclient.race.SnapshotBuffer.SIZE; back++) {
            RemoteCar[] row = buf.remotesAt(t - back);
            if (row != null && playerId < row.length && row[playerId] != null) return row[playerId].flags;
        }
        RemoteCar latest = buf.latest(playerId);
        return latest != null ? latest.flags : 0;
    }
}
