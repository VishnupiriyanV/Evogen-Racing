package party.server;

import party.common.util.Log;

/** Server entry point. Only checks the build works for now. */
public final class ServerMain {
    private ServerMain() {}

    public static void main(String[] args) {
        Log.info("server ok");
    }
}
