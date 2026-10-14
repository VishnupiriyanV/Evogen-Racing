package party.netclient;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JoinLinkTest {
    @Test void codeRoundTrips() {
        JoinLink l = new JoinLink("192.168.1.23", 47001);
        String code = l.code();
        assertEquals(11, code.length());
        assertEquals('-', code.charAt(5));
        assertEquals(l, JoinLink.parse(code, 1));
        assertEquals(l, JoinLink.parse(code.toLowerCase().replace("-", ""), 1), "case and dash don't matter");
        assertEquals(new JoinLink("10.0.0.255", 65535), JoinLink.parse(new JoinLink("10.0.0.255", 65535).code(), 1));
    }

    @Test void linksAddressesAndPorts() {
        assertEquals(new JoinLink("192.168.1.23", 47001), JoinLink.parse("miniparty://192.168.1.23:47001/", 1));
        assertEquals(new JoinLink("192.168.1.23", 47001), JoinLink.parse("  192.168.1.23  ", 47001));
        assertEquals(new JoinLink("myhost.lan", 5000), JoinLink.parse("myhost.lan:5000", 47001));
        assertEquals("miniparty://1.2.3.4:47001", new JoinLink("1.2.3.4", 47001).link());
    }

    @Test void badInputExplainsItself() {
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("", 1));
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("host:99999", 1));
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("UUUUU-UUUUU", 1), "U is not in Crockford base32");
        assertNull(new JoinLink("myhost.lan", 1).code(), "only IPv4 addresses have a code");
    }
}
