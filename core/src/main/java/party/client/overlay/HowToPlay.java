package party.client.overlay;

import party.common.game.MinigameId;

/**
 * The longer "how to play" text behind the help button: one page for the party as a whole, one per
 * game. Lines are kept short by hand because the overlay does not wrap text.
 */
public record HowToPlay(String title, String teaser, String[] rules, String[][] extras, String extrasTitle,
                        String[][] controls) {

    public static final HowToPlay PARTY = new HowToPlay("MINI PARTY",
            "2-4 players, five quick games, one winner.",
            new String[] {
                    "Host a game, or paste a friend's invite and JOIN.",
                    "In the lobby, add bots if you are short of players.",
                    "When everyone is ready, the five games play in order.",
                    "Every game ends with a placing: 1st +5, 2nd +3, 3rd +1.",
                    "Most points after the last game takes the podium.",
                    "Press this button (or F1) in any game for its rules."},
            new String[][] {
                    {"Buckshot Roulette", "shoot or be shot"},
                    {"Gold Rush", "secret digging"},
                    {"Neon Race", "F1-style racing"},
                    {"King of the Hill", "shove and hold the zone"},
                    {"Shadow Hunt", "hide from the light"}},
            "THE GAMES",
            new String[][] {{"Mouse", "menus and buttons"}, {"F8", "add a bot (lobby)"}, {"Esc", "pause / back"}});

    public static HowToPlay of(MinigameId id) {
        return switch (id) {
            case ROULETTE -> new HowToPlay("BUCKSHOT ROULETTE", "Live or blank? Only the gun knows.",
                    new String[] {
                            "Everyone starts with 3 charges (lives).",
                            "The gun holds red LIVE and blue BLANK shells. You are",
                            "told how many of each, never the order.",
                            "On your turn use any items, then shoot someone.",
                            "Live: the target loses a charge. 0 charges: out.",
                            "A blank at yourself: you shoot again.",
                            "Last player with charges left wins."},
                    new String[][] {
                            {"Glass", "peek at the next shell (only you see it)"},
                            {"Medkit", "get one charge back"},
                            {"Eject", "throw the next shell out of the gun"},
                            {"Saw", "next shot does double damage"},
                            {"Cuffs", "a rival skips their next turn"}},
                    "ITEMS",
                    new String[][] {{"1-4 / click", "aim at a player"}, {"S", "aim at yourself"},
                            {"SPACE", "fire"}, {"Q W E R T", "use an item"}});
            case GOLD_RUSH -> new HowToPlay("GOLD RUSH", "Dig where nobody else looks.",
                    new String[] {
                            "Nine hidden claims, three rounds of digging.",
                            "Each round everyone secretly picks one claim.",
                            "Only you see what you dug up.",
                            "Two players on the same claim split it.",
                            "After round 3 every claim is revealed.",
                            "Most gold wins."},
                    new String[][] {{"Mother Lode", "5"}, {"Gold Vein (x2)", "3"}, {"Nugget (x3)", "1"},
                            {"Dirt (x2)", "0"}, {"Cave-in", "-2"}},
                    "WHAT IS DOWN THERE",
                    new String[][] {{"Click", "dig a claim"}, {"1-9", "dig (numpad layout)"}});
            case NEON_RACE -> new HowToPlay("NEON RACE", "Monza, Monaco, Silverstone... in neon.",
                    new String[] {
                            "Race the others round the circuit; first home wins.",
                            "Pass every checkpoint, or the lap does not count.",
                            "Brake before corners: too fast and you slide wide.",
                            "Off the track you crawl, so stay on the tarmac.",
                            "Within a second of a car in a DRS zone? Open the",
                            "flap for extra top speed down the straight."},
                    new String[][] {{"Green DRS", "flap available"}, {"Kerbs", "the track edge"},
                            {"Timing tower", "gaps to the leader"}},
                    "ON SCREEN",
                    new String[][] {{"W / Up", "throttle"}, {"SPACE / S", "brake"}, {"A D", "steer"},
                            {"E / Shift", "open DRS"}, {"C", "chase / TV camera"}});
            case KING_OF_THE_HILL -> new HowToPlay("KING OF THE HILL", "Stand your ground.",
                    new String[] {
                            "Stand in the gold zone ALONE to score every tick.",
                            "Two or more in the zone: nobody scores.",
                            "The zone shrinks as the round goes on.",
                            "Dash into rivals to shove them off the edge.",
                            "Falling off costs 3 points; you are back in 1 s.",
                            "Most points after 60 s wins."},
                    new String[][] {{"Dash", "short burst, then a 2 s cooldown"},
                            {"Shove", "hit hard enough to knock them flying"}},
                    "TIPS",
                    new String[][] {{"W A S D", "move"}, {"SPACE", "dash"}});
            case SHADOW_HUNT -> new HowToPlay("SHADOW HUNT", "Stay out of the light.",
                    new String[] {
                            "One hunter, the rest are hiders.",
                            "The hunter only sees what is in their torch beam.",
                            "Hiders see the hunter only when close and in view.",
                            "The hunter tags a hider by touching them.",
                            "Tagged hiders become ghosts and drift through walls.",
                            "Tag everyone: hunter wins. Survive 90 s: hiders win."},
                    new String[][] {{"Scan", "hunter sees every hider for 1 s"},
                            {"Cooldown", "10 s between scans"}, {"Walls", "block the beam: hide behind them"}},
                    "HUNTER'S SCAN",
                    new String[][] {{"W A S D", "move"}, {"SPACE", "scan (hunter)"}});
        };
    }
}
