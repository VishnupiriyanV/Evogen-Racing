package evogen.netclient;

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
        assertEquals(new JoinLink("192.168.1.23", 47001), JoinLink.parse("evogen://192.168.1.23:47001/", 1));
        assertEquals(new JoinLink("192.168.1.23", 47001), JoinLink.parse("  192.168.1.23  ", 47001));
        assertEquals(new JoinLink("myhost.lan", 5000), JoinLink.parse("myhost.lan:5000", 47001));
        assertEquals("evogen://1.2.3.4:47001", new JoinLink("1.2.3.4", 47001).link());
    }

    @Test void inviteWithATailscaleAddress() {
        JoinLink l = new JoinLink("192.168.1.23", 47001, "100.101.102.103");
        String code = l.code();
        assertEquals(19, code.length());
        assertEquals(l, JoinLink.parse(code, 1));
        assertEquals(l, JoinLink.parse(code.toLowerCase().replace("-", ""), 1));
        assertEquals("evogen://192.168.1.23,100.101.102.103:47001", l.link());
        assertEquals(l, JoinLink.parse(l.link(), 1));
        assertEquals(java.util.List.of("192.168.1.23", "100.101.102.103"), l.hosts());
        assertEquals(new JoinLink("192.168.1.23", 47001), JoinLink.parse(new JoinLink("192.168.1.23", 47001).code(), 1));
    }

    @Test void ipv6LinksUseBrackets() {
        JoinLink l = new JoinLink("fd7a::1", 47001);
        assertEquals("evogen://[fd7a::1]:47001", l.link());
        assertEquals(l, JoinLink.parse(l.link(), 1));
        assertEquals(l, JoinLink.parse("[fd7a::1]:47001", 1));
        assertEquals(new JoinLink("fd7a::1", 5), JoinLink.parse("[fd7a::1]", 5), "no port: the default");
        assertEquals(new JoinLink("fe80::1%eth0", 5), JoinLink.parse("fe80::1%eth0", 5), "bare IPv6, link-local with zone");
        assertEquals(new JoinLink("::1", 47001), JoinLink.parse("evogen://[::1]:47001/", 1));
        assertNull(l.code(), "invite codes are IPv4 only; IPv6 uses the link");
        assertTrue(JoinLink.isIpv6("fd7a::1"));
        assertFalse(JoinLink.isIpv6("192.168.1.2"));
    }

    @Test void ipv4AndIpv6Together() {
        JoinLink l = new JoinLink("192.168.1.23", 47001, "fd7a:115c:a1e0::1");
        assertEquals("evogen://192.168.1.23,[fd7a:115c:a1e0::1]:47001", l.link());
        assertEquals(l, JoinLink.parse(l.link(), 1));
        JoinLink r = new JoinLink("fd7a::2", 47001, "100.101.102.103");
        assertEquals(r, JoinLink.parse(r.link(), 1));
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("[fd7a::1]:99999", 1));
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("[]:47001", 1));
    }

    @Test void onlineLinksAndCodes() {
        JoinLink l = JoinLink.online("203.0.113.7", 47010, 0xCAFEBABEL);
        assertTrue(l.isOnline());
        assertEquals(0xCAFEBABEL, JoinLink.roomOf(l.host()));
        assertEquals("203.0.113.7", JoinLink.rendezvousHostOf(l.host()));
        String link = l.link();
        assertTrue(link.startsWith("evogen://online/"), link);
        assertEquals(l, JoinLink.parse(link, 1));
        assertEquals(l, JoinLink.parse("online/" + link.substring(link.indexOf('/', 9) + 1, link.lastIndexOf(':')), 1), "default rendezvous port");
        String code = l.code();
        assertEquals(22, code.length(), code);
        assertTrue(code.startsWith("ON-"));
        assertEquals(l, JoinLink.parse(code, 1));
        assertEquals(l, JoinLink.parse(code.toLowerCase().replace("-", ""), 1));
        assertFalse(new JoinLink("192.168.1.2", 47001).isOnline());
        assertNull(JoinLink.online("rv.example.org", 47010, 5).code(), "codes need an IPv4 rendezvous");
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("online/ABC@1.2.3.4", 1));
    }

    @Test void recognisesTailscaleAddresses() {
        assertTrue(JoinLink.isTailscale("100.64.0.1"));
        assertTrue(JoinLink.isTailscale("100.127.255.254"));
        assertFalse(JoinLink.isTailscale("100.63.255.255"));
        assertFalse(JoinLink.isTailscale("100.128.0.1"));
        assertFalse(JoinLink.isTailscale("192.168.1.23"));
        assertFalse(JoinLink.isTailscale("myhost"));
    }

    @Test void badInputExplainsItself() {
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("", 1));
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("host:99999", 1));
        assertThrows(IllegalArgumentException.class, () -> JoinLink.parse("UUUUU-UUUUU", 1), "U is not in Crockford base32");
        assertNull(new JoinLink("myhost.lan", 1).code(), "only IPv4 addresses have a code");
    }
}
