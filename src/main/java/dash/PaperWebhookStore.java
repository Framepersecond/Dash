package dash;

import dash.rotation.WebhookStore;

import java.util.ArrayList;
import java.util.List;

/** Paper adapter of the rotation page's webhook list: reads and rewrites the entries of {@link DiscordWebhookManager}. */
final class PaperWebhookStore implements WebhookStore {
    static final PaperWebhookStore INSTANCE = new PaperWebhookStore();

    private PaperWebhookStore() {
    }

    @Override
    public List<Hook> list() {
        DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
        List<Hook> hooks = new ArrayList<>();
        if (manager != null) {
            for (DiscordWebhookManager.WebhookEntry entry : manager.getWebhooks()) {
                hooks.add(new Hook(entry.url(), List.copyOf(entry.events())));
            }
        }
        return hooks;
    }

    @Override
    public synchronized boolean replaceUrl(int index, String newUrl) {
        DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
        if (manager == null) {
            return false;
        }
        List<DiscordWebhookManager.WebhookEntry> entries = new ArrayList<>(manager.getWebhooks());
        if (index < 0 || index >= entries.size()) {
            return false;
        }
        entries.set(index, new DiscordWebhookManager.WebhookEntry(newUrl, entries.get(index).events()));
        try {
            manager.saveWebhooks(entries);
        } catch (RuntimeException ex) {
            return false;
        }
        return manager.getWebhooks().size() == entries.size() && manager.getWebhooks().get(index).url().equals(newUrl);
    }
}
