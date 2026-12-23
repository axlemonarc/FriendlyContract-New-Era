package me.gab.fc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** All colors live here. */
final class Theme {
    static final TextColor CYAN = TextColor.color(0x4FE0FF);
    static final TextColor BLUE = TextColor.color(0x3FA9F5);
    static final TextColor ROYAL = TextColor.color(0x4A6CFF);
    static final TextColor WHITE = TextColor.color(0xFFFFFF);
    static final TextColor SOFT = TextColor.color(0xB8D4F0);
    // Darker pair: chest titles sit on a light gray background.
    private static final TextColor TITLE_FROM = TextColor.color(0x1668C7);
    private static final TextColor TITLE_TO = TextColor.color(0x1B2A8F);

    private static Component fade(String s, TextColor from, TextColor to) {
        TextComponent.Builder out = Component.text();
        for (int i = 0; i < s.length(); i++) {
            float t = s.length() < 2 ? 0f : (float) i / (s.length() - 1);
            out.append(Component.text(String.valueOf(s.charAt(i)), TextColor.lerp(t, from, to)));
        }
        return out.build().decoration(TextDecoration.BOLD, true).decoration(TextDecoration.ITALIC, false);
    }

    static Component gradient(String s) { return fade(s, CYAN, ROYAL); }

    static Component title(String s) { return fade(s, TITLE_FROM, TITLE_TO); }

    static Component message(String s, TextColor color) {
        return Component.text().append(gradient("FRIENDLY: NEW ERA"))
                .append(Component.text(" » ", BLUE))
                .append(Component.text(s, color)).build();
    }

    static Component button(String label, String command, String hover) {
        return Component.text(" [" + label + "]", CYAN).decoration(TextDecoration.BOLD, true)
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Component.text(hover, SOFT)));
    }
}
