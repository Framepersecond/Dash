package dash.modules;

import dash.modules.ModuleExpr.Problem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A menu a player has open: buttons made of items. Players can never take anything out of it. */
final class ModuleMenu {
    /** One button, or one for each entry of a list. */
    record Entry(ModuleExpr item, ModuleText name, ModuleText lore, ModuleExpr slot, ModuleExpr when, String each, ModuleExpr in, ModuleSteps.Block steps, boolean close) {
    }

    record Def(ModuleText title, ModuleExpr rows, List<Entry> entries, boolean framed) {
    }

    private record Button(ModulePlatform.MenuItem item, Entry entry, Map<String, Object> locals, int slot) {
    }

    private static final int INNER = 7;
    private static final int MAX_ROWS = 6;
    private static final ModulePlatform.MenuItem FRAME = new ModulePlatform.MenuItem("gray_stained_glass_pane", " ", "");

    final ModuleEngine.Installed module;
    private final ModuleEngine engine;
    private final UUID player;
    private final Def def;
    private final Map<String, Object> locals;
    private final Map<String, Object> event;
    private final Map<Integer, Button> buttons = new HashMap<>();
    private int page;
    private int back = -1;
    private int next = -1;

    ModuleMenu(ModuleEngine engine, ModuleEngine.Installed module, UUID player, Def def, Map<String, Object> locals, Map<String, Object> event) {
        this.engine = engine;
        this.module = module;
        this.player = player;
        this.def = def;
        this.locals = new LinkedHashMap<>(locals);
        this.event = event;
    }

    private ModuleRun run(Map<String, Object> values) {
        ModuleRun run = new ModuleRun(engine, module, player, event);
        run.direct = true;
        locals.forEach(run::local);
        values.forEach(run::local);
        return run;
    }

    void show() {
        List<Button> fixed = new ArrayList<>();
        List<Button> flow = new ArrayList<>();
        for (Entry e : def.entries()) {
            if (e.each() == null) {
                button(e, Map.of(), fixed, flow);
            } else {
                for (Object one : ModuleFunctions.items(e.in().eval(run(Map.of())))) {
                    if (flow.size() >= 1000) {
                        throw new Problem("a menu has more than 1000 buttons");
                    }
                    button(e, ModuleRun.map(e.each(), one), fixed, flow);
                }
            }
        }
        ModulePlatform.MenuItem[] slots = def.framed() ? framed(flow) : free(fixed, flow);
        List<ModulePlatform.MenuItem> all = new ArrayList<>(java.util.Arrays.asList(slots));
        engine.platform.menu(player, def.title().render(run(Map.of())), all);
    }

    private void button(Entry e, Map<String, Object> values, List<Button> fixed, List<Button> flow) {
        ModuleRun run = run(values);
        if (e.when() != null && !e.when().test(run)) {
            return;
        }
        String item = ModuleExpr.text(e.item().eval(run));
        Button b = new Button(new ModulePlatform.MenuItem(item, e.name() == null ? "" : e.name().render(run), e.lore() == null ? "" : e.lore().render(run).strip()), e, values,
                e.slot() == null ? -1 : (int) ModuleExpr.number(e.slot().eval(run)) - 1);
        (b.slot() < 0 ? flow : fixed).add(b);
    }

    private int pages(int count, int perPage) {
        int pages = Math.max(1, (count + perPage - 1) / Math.max(1, perPage));
        page = Math.max(0, Math.min(page, pages - 1));
        return pages;
    }

    private void arrows(ModulePlatform.MenuItem[] slots, int pages) {
        back = page > 0 ? slots.length - 9 : -1;
        next = page < pages - 1 ? slots.length - 1 : -1;
        if (back >= 0) {
            slots[back] = new ModulePlatform.MenuItem("arrow", "§e«", "§7" + page + " / " + pages);
        }
        if (next >= 0) {
            slots[next] = new ModulePlatform.MenuItem("arrow", "§e»", "§7" + (page + 2) + " / " + pages);
        }
    }

    /** Buttons in the middle with a frame of glass around them; every row is centred. */
    private ModulePlatform.MenuItem[] framed(List<Button> flow) {
        buttons.clear();
        int perPage = INNER * (MAX_ROWS - 2);
        int pages = pages(flow.size(), perPage);
        List<Button> shown = flow.subList(page * perPage, Math.min(flow.size(), (page + 1) * perPage));
        // all pages have the same size, so nothing jumps
        int rows = pages > 1 ? MAX_ROWS - 2 : Math.max(1, (shown.size() + INNER - 1) / INNER);
        ModulePlatform.MenuItem[] slots = new ModulePlatform.MenuItem[(rows + 2) * 9];
        for (int i = 0; i < slots.length; i++) {
            if (i < 9 || i >= slots.length - 9 || i % 9 == 0 || i % 9 == 8) {
                slots[i] = FRAME;
            }
        }
        for (int i = 0; i < shown.size(); i++) {
            int row = i / INNER;
            int inRow = Math.min(INNER, shown.size() - row * INNER);
            int slot = (row + 1) * 9 + 1 + (INNER - inRow) / 2 + i % INNER;
            slots[slot] = shown.get(i).item();
            buttons.put(slot, shown.get(i));
        }
        arrows(slots, pages);
        return slots;
    }

    /** Buttons where the module puts them; the others fill the free places. */
    private ModulePlatform.MenuItem[] free(List<Button> fixed, List<Button> flow) {
        buttons.clear();
        int last = fixed.stream().mapToInt(Button::slot).max().orElse(-1);
        int rows = def.rows() == null ? Math.max(last / 9 + 1, (fixed.size() + flow.size() + 8) / 9) : (int) ModuleExpr.number(def.rows().eval(run(Map.of())));
        rows = Math.max(1, Math.min(MAX_ROWS, rows));
        ModulePlatform.MenuItem[] slots = new ModulePlatform.MenuItem[rows * 9];
        for (Button b : fixed) {
            if (b.slot() < slots.length) {
                slots[b.slot()] = b.item();
                buttons.put(b.slot(), b);
            }
        }
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == null) {
                open.add(i);
            }
        }
        if (flow.size() > open.size()) {
            open.removeIf(i -> i == slots.length - 9 || i == slots.length - 1); // room for the arrows
        }
        int pages = open.isEmpty() ? 1 : pages(flow.size(), open.size());
        for (int i = 0; i < open.size() && page * open.size() + i < flow.size(); i++) {
            Button b = flow.get(page * open.size() + i);
            slots[open.get(i)] = b.item();
            buttons.put(open.get(i), b);
        }
        if (pages > 1) {
            arrows(slots, pages);
        }
        return slots;
    }

    /** What a click does. True when the menu should be drawn again. */
    boolean click(int slot, String kind) {
        if (slot == back || slot == next) {
            page += slot == back ? -1 : 1;
            return true;
        }
        Button b = buttons.get(slot);
        if (b == null) {
            return false;
        }
        if (b.entry().close()) {
            engine.platform.menu(player, "", null);
        }
        Map<String, Object> values = new LinkedHashMap<>(b.locals());
        values.put("click", kind);
        run(values).begin(b.entry().steps());
        return !b.entry().close();
    }
}
