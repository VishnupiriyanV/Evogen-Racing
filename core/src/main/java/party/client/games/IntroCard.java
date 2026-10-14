package party.client.games;

import com.badlogic.gdx.graphics.Color;

/** What the intro screen shows for a game (docs/05 §8.5). controls: {key, action} pairs. */
public record IntroCard(String title, String teaser, String[] lines, String[][] controls, Color accent, String iconPath) {}
