package evogen.rendezvous;

import evogen.common.net.Ports;
import evogen.common.util.Log;

/** {@code java -jar rendezvous-all.jar [--port=47010]}: a public helper for NAT hole punching (E-NET-12). */
public final class RendezvousMain {
    private static final String PORT_OPTION = "--port=";

    private RendezvousMain() {}

    public static void main(String[] args) throws Exception {
        int port = Ports.RENDEZVOUS;
        for (String a : args) {
            if (a.startsWith(PORT_OPTION)) port = Integer.parseInt(a.substring(PORT_OPTION.length()));
            else Log.warn("ignoring unknown option %s", a);
        }
        RendezvousServer server = new RendezvousServer(port);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (Exception ignored) {
            }
        }, "shutdown"));
        server.start();
        Thread.currentThread().join();
    }
}
