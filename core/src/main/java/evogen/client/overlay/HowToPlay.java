package evogen.client.overlay;

import evogen.common.game.WeekendPart;

public record HowToPlay(String title, String teaser, String[] rules, String[][] extras, String extrasTitle,
                        String[][] controls) {

    private static final String[][] DRIVING = {{"W / Up", "throttle"}, {"SPACE / S", "brake"}, {"A D", "steer"},
            {"E / Shift", "open DRS"}, {"C (D-pad up)", "chase / close / cockpit / TV camera"},
            {"P (D-pad down)", "box this lap (races with --length)"},
            {"B (hold)", "look behind"}};
    private static final String LOOK_BACK_RULE = "Hold B (L1 on a pad, / for driver 2) to look behind.";

    public static final HowToPlay CHAMPIONSHIP = new HowToPlay("EVOGEN RACING",
            "2-16 drivers, one championship, every track a race weekend.",
            new String[] {
                    "Host a championship, or paste a friend's invite and JOIN.",
                    "In the lobby, add bots if you are short of drivers.",
                    "Each round: qualifying sets the grid, then the race.",
                    "Race points: 25, 18, 15, 12 for the top four.",
                    "Most points after the last round is champion.",
                    "Press this button (or F1) on track for the rules."},
            new String[][] {
                    {"Neon Loop", "short and twisty"},
                    {"Monza", "the real Temple of Speed"},
                    {"Spa", "Eau Rouge and the Kemmel straight"},
                    {"Silverstone", "fast real-world sweepers"},
                    {"Spielberg", "short, hilly, three big stops"},
                    {"Hungaroring", "tight and twisty, hard to pass"},
                    {"Barcelona", "a bit of every kind of corner"},
                    {"Melbourne", "quick park-land street circuit"},
                    {"Austin", "the esses, then a long back straight"}},
            "THE CALENDAR",
            new String[][] {{"Mouse", "menus and buttons"}, {"F8", "add a bot (lobby)"}, {"Esc", "menu / back"}});

    public static HowToPlay of(WeekendPart part) {
        if (part == WeekendPart.QUALIFYING) {
            return new HowToPlay("QUALIFYING", "One lap. Make it count.",
                    new String[] {
                            "Set your fastest lap before the clock runs out.",
                            "You start in your garage: leave when PIT EXIT counts down.",
                            "V votes to end the session (Back on a pad, Enter",
                            "for driver 2). All drivers voting ends it.",
                            LOOK_BACK_RULE,
                            "Every lap is timed; only your best one counts.",
                            "Fastest lap starts on pole, slowest at the back.",
                            "No lap time? You start behind everyone who set one."},
                    new String[][] {{"Timing tower", "best laps, fastest first"}, {"Clock", "time left in the session"}},
                    "ON SCREEN", DRIVING);
        }
        return new HowToPlay("RACE", "Lights out and away we go.",
                new String[] {
                        "Race the others round the circuit; first home wins.",
                        "Pass every checkpoint, or the lap does not count.",
                        "Brake before corners: too fast and you slide wide.",
                        "Off the track you crawl, so stay on the tarmac.",
                        "Within a second of a car in a DRS zone? Open the",
                        "flap for extra top speed down the straight.",
                        LOOK_BACK_RULE},
                new String[][] {{"Green DRS", "flap available"}, {"Kerbs", "the track edge"},
                        {"Timing tower", "gaps to the leader"}},
                "ON SCREEN", DRIVING);
    }
}
