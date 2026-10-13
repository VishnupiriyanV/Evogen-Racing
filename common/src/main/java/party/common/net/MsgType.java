package party.common.net;

/** Message type codes from docs/03 §5. Explicit numbers, never ordinal(). */
public final class MsgType {
    // UDP, control channel
    public static final int JOIN_REQ = 0x01;
    public static final int JOIN_ACK = 0x02;
    public static final int DISCONNECT = 0x03;
    public static final int PING = 0x04;

    // UDP, session channel
    public static final int SESSION_START = 0x10;
    public static final int BOARD_STATE = 0x11;
    public static final int MINIGAME_INTRO = 0x12;
    public static final int MINIGAME_START = 0x13;
    public static final int MINIGAME_END = 0x14;
    public static final int SESSION_END = 0x15;
    public static final int PLAYER_STATUS = 0x16;

    // UDP, turn channel
    public static final int TURN_PROMPT = 0x20;
    public static final int TURN_ACTION = 0x21;
    public static final int COMMIT = 0x22;
    public static final int NONCE = 0x23;
    public static final int REVEAL = 0x24;
    public static final int EVENT = 0x25;
    public static final int PRIVATE_EVENT = 0x26;

    // UDP, realtime channel (0x32 is reserved, acks replace SNAPSHOT_ACK)
    public static final int INPUT_CMD = 0x30;
    public static final int SNAPSHOT = 0x31;

    // TCP lobby frames
    public static final int HELLO = 0x50;
    public static final int WELCOME = 0x51;
    public static final int LOBBY_STATE = 0x52;
    public static final int SET_READY = 0x53;
    public static final int SET_AVATAR = 0x54;
    public static final int REJECT = 0x55;
    public static final int BYE = 0x56;
    public static final int SET_TRANSPORT = 0x57;
    public static final int TUNNEL = 0x58;

    private MsgType() {}

    /** Readable name for logs, e.g. "SNAPSHOT" or "0x7f?" for unknown codes. */
    public static String name(int code) {
        return switch (code) {
            case JOIN_REQ -> "JOIN_REQ";
            case JOIN_ACK -> "JOIN_ACK";
            case DISCONNECT -> "DISCONNECT";
            case PING -> "PING";
            case SESSION_START -> "SESSION_START";
            case BOARD_STATE -> "BOARD_STATE";
            case MINIGAME_INTRO -> "MINIGAME_INTRO";
            case MINIGAME_START -> "MINIGAME_START";
            case MINIGAME_END -> "MINIGAME_END";
            case SESSION_END -> "SESSION_END";
            case PLAYER_STATUS -> "PLAYER_STATUS";
            case TURN_PROMPT -> "TURN_PROMPT";
            case TURN_ACTION -> "TURN_ACTION";
            case COMMIT -> "COMMIT";
            case NONCE -> "NONCE";
            case REVEAL -> "REVEAL";
            case EVENT -> "EVENT";
            case PRIVATE_EVENT -> "PRIVATE_EVENT";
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
            default -> String.format("0x%02x?", code);
        };
    }
}
