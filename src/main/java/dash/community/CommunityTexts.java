package dash.community;

import java.util.ArrayList;
import java.util.List;

/**
 * The fixed English sentences of the public community pages (status, application form, appeal form and their answers) for the
 * translation pipeline. Sentences that carry a variable part (dates, reasons written by staff) stay English in every language.
 * Platform free.
 */
public final class CommunityTexts {
    private CommunityTexts() {
    }

    public static final List<String> PUBLIC = List.of(
            "Server community", "Leave this empty",
            "That was very fast. Please wait a few seconds and send the form again.",
            "This form was open for too long. Please reload the page and fill it in again.",
            "The form could not be verified. Please reload the page and try again.",
            "Too many applications from your network. Please try again later.",
            "Enter your Minecraft name: 3 to 16 letters, digits or underscores.",
            "This name has been used a lot already. Please try again tomorrow.",
            "Enter a valid Discord name or leave the field empty.", "Please answer every question.", "You have to accept the rules.",
            "That Minecraft account does not exist. Check the spelling.", "This name is already on the whitelist. Just join the server.",
            "There is already a pending application for this name.", "Too many applications are waiting right now. Please try again later.",
            "Your application was received. Staff will look at it soon.", "Bookmark this link to check the answer later. Nobody else needs it, and it is shown only now:",
            "Staff have not decided yet. Check this page again later.", "You are on the whitelist. Join the server and have fun.", "Your application was not approved.",
            "This status link is not valid. It may have been deleted after the retention period.",
            "If this name is banned you can submit an appeal here. Staff read every appeal. Please send only one.",
            "Too many appeals from your network. Please try again later.", "Enter the Minecraft name: 3 to 16 letters, digits or underscores.",
            "Too many appeals were sent for this name. Please try again tomorrow.", "Please write a few sentences in both text fields.",
            "Your appeal was received. If the name is banned, staff will read it.", "Bookmark this link to see the answer later. It is shown only now:",
            "Your appeal was accepted. You can join the server again.", "Your appeal was rejected.",
            "If the name is banned, staff will read your appeal and answer here. Check this page again later.",
            "Server status", "Online", "Maintenance", "Restarting soon", "Running smoothly", "Slightly slow", "Lagging", "Players online", "Performance",
            "Uptime 24 hours", "Uptime 7 days", "Uptime 30 days", "Last 30 days", "Planned restart", "Maintenance is in progress.", "Incidents", "Resolved",
            "Investigating", "Identified", "Monitoring", "no data yet", "JSON", "Badge", "all systems are running", "the server is being worked on", "a restart is about to happen",
            "Too many requests", "Not found", "No pages are published right now.", "Whitelist application", "Ban appeal");

    /** The module's own list plus the public sentences, without duplicates. */
    public static List<String> with(List<String> own) {
        List<String> out = new ArrayList<>(own);
        for (String text : PUBLIC) {
            if (!out.contains(text)) {
                out.add(text);
            }
        }
        for (String text : AdmTexts.ALL) {
            if (!out.contains(text)) {
                out.add(text);
            }
        }
        for (String text : PublicPageTexts.PAGES) {
            if (!out.contains(text)) {
                out.add(text);
            }
        }
        return List.copyOf(out);
    }
}
