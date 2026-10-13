package party.common.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TcpFramesTest {
    @Test void framesRoundTrip() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        TcpFrames.write(out, MsgType.SET_READY, new byte[] {1, 99}, 1); // only len bytes are sent
        TcpFrames.write(out, MsgType.BYE, new byte[0], 0);
        byte[] big = new byte[TcpFrames.MAX_FRAME - 1];
        big[big.length - 1] = 7;
        TcpFrames.write(out, MsgType.TUNNEL, big, big.length);

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        TcpFrames.Frame a = TcpFrames.read(in);
        assertEquals(MsgType.SET_READY, a.type());
        assertArrayEquals(new byte[] {1}, a.payload());
        TcpFrames.Frame bye = TcpFrames.read(in);
        assertEquals(MsgType.BYE, bye.type());
        assertEquals(0, bye.payload().length);
        TcpFrames.Frame tunnel = TcpFrames.read(in);
        assertEquals(0x58, tunnel.type());
        assertArrayEquals(big, tunnel.payload());
    }

    @Test void rejectsOversizedWrite() {
        DataOutputStream out = new DataOutputStream(new ByteArrayOutputStream());
        assertThrows(IOException.class, () -> TcpFrames.write(out, 1, new byte[4096], 4096));
        assertThrows(IOException.class, () -> TcpFrames.write(out, 1, new byte[0], -1));
    }

    @Test void rejectsBadLengthOnRead() {
        assertThrows(IOException.class, () -> TcpFrames.read(stream(0x00, 0x00, 0x50)));
        assertThrows(IOException.class, () -> TcpFrames.read(stream(0x10, 0x01, 0x50)));  // 4097
        assertThrows(IOException.class, () -> TcpFrames.read(stream(0x00, 0x05, 0x50, 1))); // truncated
    }

    private static DataInputStream stream(int... values) {
        byte[] raw = new byte[values.length];
        for (int i = 0; i < values.length; i++) raw[i] = (byte) values[i];
        return new DataInputStream(new ByteArrayInputStream(raw));
    }
}
