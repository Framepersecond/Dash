package dash.modules;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Moving titles. One picture for each quarter of a second; modules-sidebar.js draws the same ones in the preview. */
final class ModuleAnimation {
    static final Set<String> KINDS = Set.of("none", "wave", "rainbow", "blink", "type");

    private ModuleAnimation() {
    }

    /** A letter with the colours and styles in front of it. */
    private record Letter(String look, String style, String letter) {
    }

    private static List<Letter> letters(String title) {
        List<Letter> out = new ArrayList<>();
        StringBuilder look = new StringBuilder();
        StringBuilder style = new StringBuilder();
        for (int i = 0; i < title.length(); ) {
            if (title.charAt(i) == '§' && i + 1 < title.length()) {
                char c = Character.toLowerCase(title.charAt(i + 1));
                int length = c == 'x' && i + 14 <= title.length() ? 14 : 2;
                if (c == 'x' || c == 'r' || Character.digit(c, 16) >= 0) {
                    look.setLength(0);
                    style.setLength(0);
                } else {
                    style.append(title, i, i + length);
                }
                look.append(title, i, i + length);
                i += length;
            } else {
                int point = title.codePointAt(i);
                out.add(new Letter(look.toString(), style.toString(), Character.toString(point)));
                i += Character.charCount(point);
            }
        }
        return out;
    }

    static String frame(String title, String kind, long step) {
        if (!KINDS.contains(kind) || kind.equals("none") || ModuleText.strip(title).isBlank()) {
            return title;
        }
        List<Letter> all = letters(title);
        int n = all.size();
        StringBuilder out = new StringBuilder();
        String last = null;
        for (int i = 0; i < n; i++) {
            Letter l = all.get(i);
            String look = switch (kind) {
                case "wave" -> {
                    long at = step % (n + 8);
                    yield i <= at && i > at - 3 ? "§f" + l.style() : l.look();
                }
                case "blink" -> step / 3 % 2 == 0 ? l.look() : "§f" + l.style();
                case "rainbow" -> {
                    int rgb = java.awt.Color.HSBtoRGB((float) (((i * 14 - step * 16) % 360 + 360) % 360 / 360.0), 0.6F, 1F) & 0xFFFFFF;
                    StringBuilder hex = new StringBuilder("§x");
                    for (char c : String.format("%06x", rgb).toCharArray()) {
                        hex.append('§').append(c);
                    }
                    yield hex.append(l.style()).toString();
                }
                default -> l.look();
            };
            if (kind.equals("type") && i > step % (n + 12)) {
                break;
            }
            if (!look.equals(last)) {
                out.append(last == null || !look.isEmpty() ? look : "§r");
                last = look;
            }
            out.append(l.letter());
        }
        return out.toString();
    }
}
