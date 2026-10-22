package evogen.client.services;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.actions.Actions;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.scenes.scene2d.ui.Slider;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.scenes.scene2d.ui.TextField;
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.badlogic.gdx.scenes.scene2d.utils.NinePatchDrawable;
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Disposable;
import evogen.client.fx.TextureFactory;

public final class UiSkin implements Disposable {
    public final Skin skin = new Skin();
    private final Audio audio;
    private final TextureFactory tex;

    public UiSkin(Fonts fonts, Audio audio, TextureFactory tex) {
        this.audio = audio;
        this.tex = tex;
        skin.add("panel", patch(18, withAlpha(Palette.PANEL, 0.92f)), Drawable.class);
        skin.add("white", new TextureRegionDrawable(tex.white), Drawable.class);

        TextButton.TextButtonStyle primary = new TextButton.TextButtonStyle();
        primary.font = fonts.get(FontStyle.BUTTON_24);
        primary.fontColor = Palette.TEXT;
        primary.disabledFontColor = Palette.TEXT_MUTED;
        primary.up = pad(patch(14, Palette.CTA), 18, 10);
        primary.over = pad(patch(14, Palette.CTA_HOVER), 18, 10);
        primary.down = pad(patch(14, darker(Palette.CTA)), 18, 10);
        primary.disabled = pad(patch(14, Palette.PANEL_LIGHT), 18, 10);
        skin.add("default", primary);

        TextButton.TextButtonStyle secondary = new TextButton.TextButtonStyle(primary);
        secondary.up = pad(patch(14, Palette.PANEL_LIGHT), 18, 10);
        secondary.over = pad(patch(14, Palette.STROKE), 18, 10);
        secondary.down = pad(patch(14, darker(Palette.PANEL_LIGHT)), 18, 10);
        skin.add("secondary", secondary);

        TextButton.TextButtonStyle success = new TextButton.TextButtonStyle(primary);
        success.up = pad(patch(14, Palette.SUCCESS), 18, 10);
        success.over = pad(patch(14, Palette.SUCCESS.cpy().lerp(Color.WHITE, 0.15f)), 18, 10);
        success.down = pad(patch(14, darker(Palette.SUCCESS)), 18, 10);
        skin.add("success", success);

        TextButton.TextButtonStyle small = new TextButton.TextButtonStyle(secondary);
        small.font = fonts.get(FontStyle.BODY_16);
        small.up = pad(patch(10, Palette.PANEL_LIGHT), 10, 6);
        small.over = pad(patch(10, Palette.STROKE), 10, 6);
        small.down = pad(patch(10, darker(Palette.PANEL_LIGHT)), 10, 6);
        skin.add("small", small);

        TextButton.TextButtonStyle toggle = new TextButton.TextButtonStyle(small);
        toggle.checked = pad(patch(10, Palette.CTA), 10, 6);
        toggle.checkedOver = pad(patch(10, Palette.CTA_HOVER), 10, 6);
        skin.add("toggle", toggle);

        skin.add("default", new Label.LabelStyle(fonts.get(FontStyle.BODY_20), Palette.TEXT));
        skin.add("muted", new Label.LabelStyle(fonts.get(FontStyle.BODY_16), Palette.TEXT_MUTED));
        skin.add("danger", new Label.LabelStyle(fonts.get(FontStyle.BODY_16), Palette.DANGER));
        skin.add("title", new Label.LabelStyle(fonts.get(FontStyle.TITLE_48), Palette.TEXT));
        skin.add("title-big", new Label.LabelStyle(fonts.get(FontStyle.TITLE_64), Palette.TEXT));
        skin.add("mono", new Label.LabelStyle(fonts.get(FontStyle.MONO_14), Palette.TEXT));

        TextField.TextFieldStyle field = new TextField.TextFieldStyle();
        field.font = fonts.get(FontStyle.BODY_20);
        field.fontColor = Palette.TEXT;
        field.messageFontColor = Palette.TEXT_MUTED;
        field.background = pad(patch(10, Palette.PANEL_LIGHT), 12, 8);
        field.focusedBackground = pad(patch(10, Palette.STROKE), 12, 8);
        TextureRegionDrawable cursor = new TextureRegionDrawable(tex.white);
        cursor.setMinWidth(2);
        field.cursor = cursor;
        field.selection = new TextureRegionDrawable(tex.white).tint(withAlpha(Palette.VIOLET, 0.5f));
        skin.add("default", field);

        Slider.SliderStyle slider = new Slider.SliderStyle();
        NinePatchDrawable track = patch(3, Palette.STROKE);
        track.setMinHeight(6);
        slider.background = track;
        BaseDrawable knob = (BaseDrawable) new TextureRegionDrawable(new TextureRegion(tex.circle)).tint(Palette.TEXT);
        knob.setMinWidth(18);
        knob.setMinHeight(18);
        slider.knob = knob;
        skin.add("default-horizontal", slider);

        ProgressBar.ProgressBarStyle bar = new ProgressBar.ProgressBarStyle();
        NinePatchDrawable barBg = patch(5, Palette.STROKE);
        barBg.setMinHeight(10);
        NinePatchDrawable barFill = patch(5, Palette.CTA);
        barFill.setMinHeight(10);
        barFill.setMinWidth(0);
        bar.background = barBg;
        bar.knobBefore = barFill;
        skin.add("default-horizontal", bar);
    }

    public TextButton button(String text, String style, Runnable onClick) {
        TextButton b = new TextButton(text, skin, style);
        b.setTransform(true);
        b.addListener(new ClickListener() {
            @Override
            public void enter(InputEvent event, float x, float y, int pointer, Actor fromActor) {
                super.enter(event, x, y, pointer, fromActor);
                if (pointer == -1 && !b.isDisabled()) {
                    b.setOrigin(Align.center);
                    b.addAction(Actions.scaleTo(1.05f, 1.05f, 0.12f, Interpolation.swingOut));
                    audio.play(Sfx.HOVER);
                }
            }

            @Override
            public void exit(InputEvent event, float x, float y, int pointer, Actor toActor) {
                super.exit(event, x, y, pointer, toActor);
                if (pointer == -1) b.addAction(Actions.scaleTo(1f, 1f, 0.12f));
            }

            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
                b.setOrigin(Align.center);
                b.setScale(0.95f);
                return super.touchDown(event, x, y, pointer, button);
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, int button) {
                super.touchUp(event, x, y, pointer, button);
                b.setScale(1f);
            }

            @Override
            public void clicked(InputEvent event, float x, float y) {
                if (b.isDisabled()) return;
                audio.play(Sfx.SELECT);
                onClick.run();
            }
        });
        return b;
    }

    public Drawable panel() { return skin.getDrawable("panel"); }

    private NinePatchDrawable patch(int radius, Color color) {
        return (NinePatchDrawable) new NinePatchDrawable(tex.roundedPatch(radius)).tint(color);
    }

    private static NinePatchDrawable pad(NinePatchDrawable d, float h, float v) {
        d.setLeftWidth(h);
        d.setRightWidth(h);
        d.setTopHeight(v);
        d.setBottomHeight(v);
        return d;
    }

    private static Color darker(Color c) {
        return c.cpy().mul(0.85f, 0.85f, 0.85f, 1f);
    }

    private static Color withAlpha(Color c, float a) {
        return new Color(c.r, c.g, c.b, a);
    }

    @Override
    public void dispose() {
        skin.dispose();
    }
}
