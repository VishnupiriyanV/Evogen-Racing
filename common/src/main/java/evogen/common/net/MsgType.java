package evogen.common.net;

public final class MsgType {
    public static final int JOIN_REQ = 0x01;
    public static final int JOIN_ACK = 0x02;
    public static final int DISCONNECT = 0x03;
    public static final int PING = 0x04;
    public static final int CHALLENGE = 0x05;

    public static final int SESSION_START = 0x10;
    public static final int STANDINGS = 0x11;
    public static final int PART_START = 0x13;
    public static final int PART_END = 0x14;
    public static final int SESSION_END = 0x15;
    public static final int PLAYER_STATUS = 0x16;
    /** A custom circuit's data: sent before anything names its track id. */
    public static final int TRACK_DATA = 0x17;

    public static final int EVENT = 0x25;

    public static final int INPUT_CMD = 0x30;
    public static final int SNAPSHOT = 0x31;

    public static final int HELLO = 0x50;
    public static final int WELCOME = 0x51;
    public static final int LOBBY_STATE = 0x52;
    public static final int SET_READY = 0x53;
    public static final int SET_AVATAR = 0x54;
    public static final int REJECT = 0x55;
    public static final int BYE = 0x56;
    public static final int SET_TRANSPORT = 0x57;
    public static final int TUNNEL = 0x58;
    /** TCP lobby, C→S: pick a team. */
    public static final int SET_TEAM = 0x18;
    /** Lobby, host only: race length (0 track laps, 1 short, 2 medium, 3 long). */
    public static final int SET_LENGTH = 0x1A;
    /** Lobby, host only: the damage rule off (0) or on (1). */
    public static final int SET_DAMAGE = 0x1B;
    /** Channel 2, C→S: {@code part u8, vote u8} — vote (1) or take back (0) a vote to end qualifying now. */
    public static final int VOTE_SKIP = 0x19;

    /** LAN discovery, UDP 47002, outside the game Connection (DiscoveryCodec). */
    public static final int DISCOVER = 0x5A;
    public static final int ANNOUNCE = 0x5B;

    /** Rendezvous (RendezvousCodec): UDP 47010 datagrams, plus the first frame on its TCP relay. */
    public static final int RV_REGISTER = 0x59;
    public static final int RV_LOOKUP = 0x5C;
    public static final int RV_PEER = 0x5D;
    public static final int RV_RELAY = 0x5E;
    public static final int RV_PUNCH = 0x5F;

    private MsgType() {}

    public static String name(int code) {
        return switch (code) {
            case JOIN_REQ -> "JOIN_REQ";
            case JOIN_ACK -> "JOIN_ACK";
            case DISCONNECT -> "DISCONNECT";
            case PING -> "PING";
            case CHALLENGE -> "CHALLENGE";
            case SESSION_START -> "SESSION_START";
            case STANDINGS -> "STANDINGS";
            case PART_START -> "PART_START";
            case PART_END -> "PART_END";
            case SESSION_END -> "SESSION_END";
            case PLAYER_STATUS -> "PLAYER_STATUS";
            case TRACK_DATA -> "TRACK_DATA";
            case EVENT -> "EVENT";
            case INPUT_CMD -> "INPUT_CMD";
            case SNAPSHOT -> "SNAPSHOT";
            case HELLO -> "HELLO";
            case WELCOME -> "WELCOME";
            case LOBBY_STATE -> "LOBBY_STATE";
            case SET_READY -> "SET_READY";
            case SET_AVATAR -> "SET_AVATAR";
            case REJECT -> "REJECT";
            case BYE -> "BYE";
            case SET_TRANSPORT -> "SET_TRANSPORT";
            case TUNNEL -> "TUNNEL";
            case DISCOVER -> "DISCOVER";
            case ANNOUNCE -> "ANNOUNCE";
            case RV_REGISTER -> "RV_REGISTER";
            case RV_LOOKUP -> "RV_LOOKUP";
            case RV_PEER -> "RV_PEER";
            case RV_RELAY -> "RV_RELAY";
            case RV_PUNCH -> "RV_PUNCH";
            case SET_TEAM -> "SET_TEAM";
            case SET_LENGTH -> "SET_LENGTH";
            case SET_DAMAGE -> "SET_DAMAGE";
            case VOTE_SKIP -> "VOTE_SKIP";
            default -> String.format("0x%02x?", code);
        };
    }
}
