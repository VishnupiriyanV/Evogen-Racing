package party.client.games;

import com.badlogic.gdx.graphics.Color;

public record IntroCard(String title, String teaser, String[] lines, String[][] controls, Color accent, String iconPath) {}
