package dash.offsite;

import dash.ops.OpsUi;
import dash.web.M3;

import java.util.List;

/**
 * The exact instructions of the setup guide for each place (folder or NAS, S3 providers, Google Drive). Every instruction is a
 * numbered row: what to do, the button to press or the field to fill in, and what the person should see afterwards. The names
 * of the buttons follow the documentation of the providers (checked December 2026). Platform free.
 */
final class OffsiteHowTo {
    private OffsiteHowTo() {
    }

    /** Collects the numbered rows of one place. All texts are plain text; {@code html} is a link, a field or a command. */
    private static final class Rows {
        private final StringBuilder out = new StringBuilder("<ol class=\"og-rows\">");
        private int n;

        Rows add(String title, String text, String html, String see) {
            out.append("<li class=\"og-row\"><span class=\"og-n\" aria-hidden=\"true\">").append(++n).append("</span><div class=\"og-do\"><h3>").append(M3.esc(title)).append("</h3><p>").append(M3.esc(text)).append("</p>")
                    .append(html == null ? "" : html).append("</div><div class=\"og-see\">");
            if (see != null) {
                out.append("<span class=\"og-see-t\">").append(M3.icon("visibility", 18)).append("<span>You should now see</span></span><p>").append(M3.esc(see)).append("</p>");
            }
            out.append("</div></li>");
            return this;
        }

        String html() {
            return out + "</ol>";
        }
    }

    static String input(String name, String value, String attrs) {
        return "<input name=\"" + name + "\" value=\"" + M3.esc(value) + "\" autocomplete=\"off\" spellcheck=\"false\" autocapitalize=\"off\" " + (attrs == null ? "" : attrs) + ">";
    }

    private static String secret(String name, boolean stored, String attrs) {
        return "<input name=\"" + name + "\" type=\"password\" autocomplete=\"new-password\" maxlength=\"256\" " + attrs + " placeholder=\"" + (stored ? "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022" : "") + "\">";
    }

    /** A field on the surface of a guide row. */
    private static String field(String label, String control) {
        return M3.field(label, control, "var(--bg)");
    }

    private static String open(String label, String url) {
        return "<div class=\"og-act\">" + M3.linkButton("tonal", "open_in_new", label, url, "target=\"_blank\" rel=\"noopener noreferrer\"") + "</div>";
    }

    private static String command(String text) {
        return "<div class=\"og-cmd\"><code>" + M3.esc(text) + "</code><button type=\"button\" class=\"ops-iconbtn\" data-ops-copy=\"" + M3.esc(text) + "\" aria-label=\"Copy\" title=\"Copy\">" + M3.icon("content_copy") + "</button></div>";
    }

    // ------------------------------------------------------------------ folder or NAS

    static String folder(OffsiteSettings s) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
        String user = System.getProperty("user.name", "");
        if (!user.matches("[A-Za-z0-9._-]{1,40}")) {
            user = "minecraft";
        }
        Rows r = new Rows();
        r.add("Pick a place that is not on this disk", "Good places are a second disk, a USB disk that stays connected, or a folder of a NAS in your network. A folder on the same disk does not help: when the disk breaks, both copies are gone.", null, null);
        if (windows) {
            r.add("Find the path", "For a second disk open the folder in the Explorer and copy its path from the address bar. For a NAS use the network path, not a drive letter: a server that runs as a service does not see your drive letters.",
                    command("\\\\NAS\\backups\\dash"), "A path that starts with a letter and a colon, or with two backslashes.");
            r.add("Let the server write there", "The Windows account that runs this server must be allowed to write into the folder. This is the account that runs it now:", command(user), null);
        } else {
            r.add("Connect the disk or the NAS", "It must be mounted on this server before a path to it exists. This command lists everything that is mounted:", command("df -h"), "A line for your disk or NAS. Its last column is the path, for example /mnt/nas.");
            r.add("Let the server write there", "Create an own folder and give it to the user that runs this server. Change /mnt/nas to your path:",
                    command("sudo mkdir -p /mnt/nas/dash && sudo chown " + user + " /mnt/nas/dash"), "No message. That means it worked.");
        }
        r.add("Enter the path here", "Write the whole path, from the start. The folder must be outside the data folder of the panel.",
                field("Absolute folder path (outside the panel data folder)", input("folder_path", s.folderPath(), "maxlength=\"400\" required placeholder=\"" + (windows ? "\\\\NAS\\backups\\dash" : "/mnt/nas/dash") + "\"")), null);
        return OpsUi.callout("plain", "deployed_code", "<b>Does your server run in a container or at a game host?</b> <span>With Docker or Pterodactyl the server only sees folders that are mounted into its container. At most rented game servers you cannot add one. Then choose S3 storage: it needs no access to the machine.</span>")
                + r.html();
    }

    // ------------------------------------------------------------------ S3

    static final String[][] PROVIDERS = {{"b2", "Backblaze B2", "First 10 GB free"}, {"r2", "Cloudflare R2", "First 10 GB free"}, {"hetzner", "Hetzner", "Paid, servers in the EU"}, {"aws", "AWS S3", "Paid"}, {"other", "Another one", "MinIO, NAS, other providers"}};

    /** The provider that belongs to a stored endpoint, or null. */
    static String providerOf(String endpoint) {
        String e = endpoint == null ? "" : endpoint.toLowerCase(java.util.Locale.ROOT);
        return e.isEmpty() ? null : e.contains("backblazeb2.com") ? "b2" : e.contains("r2.cloudflarestorage.com") ? "r2" : e.contains("your-objectstorage.com") ? "hetzner" : e.contains("amazonaws.com") ? "aws" : "other";
    }

    private static String endpoint(String value, String example) {
        return field("Endpoint", input("s3_endpoint", value, "maxlength=\"200\" required data-of-endpoint placeholder=\"" + M3.esc(example) + "\""));
    }

    private static String region(String value, String example) {
        return field("Region", input("s3_region", value, "maxlength=\"40\" required placeholder=\"" + M3.esc(example) + "\""));
    }

    private static String bucket(String value) {
        return field("Bucket", input("s3_bucket", value, "maxlength=\"63\" required placeholder=\"my-server-backups\""));
    }

    private static String keys(OffsiteSettings s, boolean stored, String access, String secret) {
        boolean has = stored && !s.s3AccessKey().isEmpty();
        return "<div class=\"og-f2\">" + field(access, input("s3_access_key", "", "maxlength=\"128\"" + (has ? "" : " required") + " placeholder=\"" + M3.esc(has ? OffsiteSettings.mask(s.s3AccessKey()) : "") + "\""))
                + field(secret, secret("s3_secret", stored, stored ? "" : "required")) + "</div>"
                + (has ? "<p class=\"og-small\">Both are stored. Leave the fields empty to keep them.</p>" : "");
    }

    static String s3(OffsiteSettings s, boolean stored, String provider) {
        boolean same = provider.equals(providerOf(s.s3Endpoint()));
        String e = same ? s.s3Endpoint() : "";
        String g = same ? s.s3Region() : "";
        String b = same ? s.s3Bucket() : "";
        // the stored keys belong to the stored provider; another provider needs its own
        stored = stored && same;
        Rows r = new Rows();
        switch (provider) {
            case "b2" -> r.add("Create a bucket", "A bucket is a folder in the storage. Sign in at Backblaze, open \"Buckets\" and press \"Create a Bucket\". Choose a name nobody else uses, leave it \"Private\" and press \"Create a Bucket\" again.",
                            open("Open Backblaze", "https://secure.backblaze.com/b2_buckets.htm") + bucket(b), "The bucket in the list, with a line \"Endpoint\".")
                    .add("Copy the endpoint", "Copy what stands behind \"Endpoint\" at your bucket. The region is the middle part of it; Dash fills it in for you.",
                            "<div class=\"og-f2\">" + endpoint(e, "https://s3.us-east-005.backblazeb2.com") + region(g, "us-east-005") + "</div>", null)
                    .add("Create a key only for this bucket", "Open \"Application Keys\" and press \"Add a New Application Key\". Choose your bucket at \"Allow Access to Bucket(s)\", choose \"Read and Write\" and press \"Create New Key\". The master key does not work here.",
                            null, "A box with \"keyID\" and \"applicationKey\". Backblaze shows it only once.")
                    .add("Paste the key", "Copy both parts from that box.", keys(s, stored, "keyID (access key)", "applicationKey (secret key)"), null);
            case "r2" -> r.add("Create a bucket", "A bucket is a folder in the storage. Sign in at Cloudflare, open \"R2\" and its \"Overview\", press \"Create bucket\" and choose a name.",
                            open("Open Cloudflare", "https://dash.cloudflare.com/?to=/:account/r2/overview") + bucket(b), "The empty bucket.")
                    .add("Create a key only for this bucket", "Go back to the overview of R2. At \"API Tokens\" press \"Manage\", then \"Create Account API token\". Choose \"Object Read & Write\", limit it to your bucket and create it.",
                            null, "\"Access Key ID\", \"Secret Access Key\" and an address that ends in .r2.cloudflarestorage.com. Cloudflare shows the secret only once.")
                    .add("Paste the key", "Copy both parts from that page.", keys(s, stored, "Access Key ID", "Secret Access Key"), null)
                    .add("Copy the endpoint", "Copy the address from the same page. The region is always \"auto\".",
                            "<div class=\"og-f2\">" + endpoint(e, "https://<account id>.r2.cloudflarestorage.com") + region(g.isEmpty() ? "auto" : g, "auto") + "</div>", null);
            case "hetzner" -> r.add("Create a bucket", "A bucket is a folder in the storage. Sign in at the Hetzner Console, open your project and \"Object Storage\", press \"Create Bucket\", choose a location and a name, leave it private and press \"Create & Buy now\".",
                            open("Open Hetzner Console", "https://console.hetzner.com/") + bucket(b), "The bucket in the list, with its address.")
                    .add("Enter the location", "Falkenstein is fsn1, Nuremberg is nbg1, Helsinki is hel1. Use the one you chose, in both fields.",
                            "<div class=\"og-f2\">" + endpoint(e, "https://fsn1.your-objectstorage.com") + region(g, "fsn1") + "</div>", null)
                    .add("Create a key", "Open \"Security\" and \"S3 Credentials\" in the same project and press \"Generate credentials\".", null, "An access key and a secret key. Hetzner shows the secret key only once.")
                    .add("Paste the key", "Copy both parts from that window.", keys(s, stored, "Access key", "Secret key"), null);
            case "aws" -> r.add("Create a bucket", "A bucket is a folder in the storage. Sign in at AWS, open \"S3\", press \"Create bucket\", choose a region near you and a name nobody else uses. Leave \"Block all public access\" switched on.",
                            open("Open AWS S3", "https://console.aws.amazon.com/s3/") + bucket(b), "The bucket in the list, with its region, for example eu-central-1.")
                    .add("Enter the region", "Write the region of the bucket in both fields.", "<div class=\"og-f2\">" + endpoint(e, "https://s3.eu-central-1.amazonaws.com") + region(g, "eu-central-1") + "</div>", null)
                    .add("Create a user only for the backups", "Open \"IAM\", create a user and give it permission to list, read, write and delete the objects of this bucket. Do not use the key of your root account.", open("Open AWS IAM", "https://console.aws.amazon.com/iam/"), "The new user in the list.")
                    .add("Create a key", "Open the user, then \"Security credentials\" and \"Create access key\". Choose \"Other\", press \"Next\" and \"Create access key\".", null, "An access key and a secret access key. AWS shows the secret only once.")
                    .add("Paste the key", "Copy both parts from that page.", keys(s, stored, "Access key", "Secret access key"), null);
            default -> r.add("Create a private bucket", "A bucket is a folder in the storage. Your provider or your own storage server has a page for it. It must not be public.", bucket(b), null)
                    .add("Find endpoint and region", "The endpoint is the address of the storage without the name of the bucket. If your storage has no regions, us-east-1 usually works.",
                            "<div class=\"og-f2\">" + endpoint(e, "https://storage.example.com") + region(g.isEmpty() ? "us-east-1" : g, "us-east-1") + "</div>", null)
                    .add("Create a key pair", "It must be allowed to list, read, write and delete in this bucket.", keys(s, stored, "Access key", "Secret key"), null)
                    .add("Choose how the bucket is addressed", "Most self-hosted storage needs path-style addresses. Switch it off when your provider says \"virtual-hosted style\".",
                            OffsiteView.toggle("s3_path_style", !same || s.s3PathStyle(), "Path-style addressing (needed for MinIO and most self-hosted storage)", null), null);
        }
        StringBuilder pick = new StringBuilder("<nav class=\"og-prov\" aria-label=\"Provider\">");
        for (String[] p : PROVIDERS) {
            boolean on = p[0].equals(provider);
            pick.append("<a href=\"").append(OffsiteModule.PAGE).append("?step=details&amp;target=s3&amp;provider=").append(p[0]).append("\" data-m3-soft").append(on ? " aria-current=\"true\"" : "")
                    .append("><b>").append(M3.esc(p[1])).append("</b><span>").append(M3.esc(p[2])).append("</span></a>");
        }
        return pick + "</nav>" + r.html() + "<input type=\"hidden\" name=\"guide_provider\" value=\"" + provider + "\">"
                + ("other".equals(provider) ? "" : "<input type=\"hidden\" name=\"s3_path_style\" value=\"" + ("hetzner".equals(provider) ? "0" : same ? s.s3PathStyle() ? "1" : "0" : "1") + "\">");
    }

    // ------------------------------------------------------------------ Google Drive

    static final String[][] WAYS = {{OffsiteSettings.WAY_GOOGLE, "Sign in with Google", "Your own account, also gmail.com"}, {OffsiteSettings.WAY_SERVICE, "Service account", "Advanced, only Google Workspace"}};
    private static final String CONSOLE = "https://console.cloud.google.com";

    static String ways(String way) {
        StringBuilder b = new StringBuilder("<nav class=\"og-prov\" aria-label=\"How Dash signs in\">");
        for (String[] w : WAYS) {
            b.append("<a href=\"").append(OffsiteModule.PAGE).append("?step=details&amp;target=drive&amp;way=").append(w[0]).append("\" data-m3-soft").append(w[0].equals(way) ? " aria-current=\"true\"" : "")
                    .append("><b>").append(M3.esc(w[1])).append("</b><span>").append(M3.esc(w[2])).append("</span></a>");
        }
        return b + "</nav>";
    }

    /** The rows both ways start with. */
    private static void project(Rows r, String who) {
        r.add("Create a project", who + " Type a name, for example dash-backups, and press \"Create\". A project is only a container for the next steps; it costs nothing.",
                open("Create a project", CONSOLE + "/projectcreate"), "The name of your project at the top of the page. If another name stands there, press it and choose yours.");
        r.add("Enable the Google Drive API", "This allows the project to talk to Google Drive. Check that your project is chosen at the top, then press \"Enable\".",
                open("Open the Google Drive API", CONSOLE + "/apis/library/drive.googleapis.com"), "An overview of the API. The button \"Enable\" is gone.");
    }

    // ------------------------------------------------------------------ way 1: the Google account of the owner

    private static String published() {
        return OpsUi.check("published", false, false, "I pressed \"Publish app\". Google shows \"In production\".", null).replace("name=\"published\" value=\"1\"", "name=\"published\" value=\"1\" required");
    }

    private static String clientFields(boolean stored) {
        String dots = stored ? "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022" : "";
        return "<div class=\"og-f2\">" + field("Client ID", input("client_id", "", "maxlength=\"200\"" + (stored ? " placeholder=\"" + dots + "\"" : " required placeholder=\"123456789-abc.apps.googleusercontent.com\"")))
                + field("Client secret", secret("client_secret", stored, stored ? "" : "required")) + "</div>" + (stored ? "<p class=\"og-small\">Both are stored. Leave the fields empty to keep them.</p>" : "");
    }

    /** Every click from nothing to the code; the fields belong to the form around it. */
    static String googleRows(boolean clientStored) {
        Rows r = new Rows();
        project(r, "Sign in with any Google account.");
        r.add("Fill in the sign-in page", "Press \"Get started\". App name: Dash backups. Choose your e-mail address and press \"Next\". Choose \"External\" and press \"Next\". Enter your e-mail address and press \"Next\". Tick the agreement, then press \"Continue\" and \"Create\".",
                open("Open the Google Auth Platform", CONSOLE + "/auth/overview") + "<p class=\"og-small\">Do not choose \"Personal\": Google offers no client for Dash there, and it cannot be changed later.</p>"
                        + "<p class=\"og-small\">If your project already has a sign-in page, Google skips \"Get started\" and shows the menu right away.</p>",
                "An overview of your app, with \"Branding\", \"Audience\" and \"Clients\" in the menu on the left.");
        r.add("Fill in Branding", "Google keeps \"Publish app\" locked until Branding has a home page URL, a privacy policy URL and a matching authorized domain. Enter two https:// addresses on the same domain, add that main domain (without https:// or subdomain) under \"Authorized domains\" and press \"Save\".",
                open("Open \"Branding\"", CONSOLE + "/auth/branding"),
                "No red warnings left on the page, and \"Save\" succeeds.");
        r.add("Publish the app", "Press \"Publish app\" and confirm. Nobody else gets access to anything, and Google does not check the app: Dash only asks for files it made itself.",
                open("Open \"Audience\"", CONSOLE + "/auth/audience")
                        + OpsUi.callout("warn", "event_busy", "<div><b>Do not skip this.</b> <span>While the app is in \"Testing\", Google ends the connection after 7 days and your copies stop.</span></div>"),
                "\"In production\" below \"Publishing status\".");
        r.add("Create the client", "Press \"Create client\". Choose the type \"TVs and Limited Input devices\", leave the name and press \"Create\".",
                open("Open \"Clients\"", CONSOLE + "/auth/clients"), "A window with a client ID and a client secret. Leave it open: Google shows the secret only once.");
        r.add("Paste both here", "Then Dash asks Google for a short code. Both are stored encrypted and never shown again.",
                clientFields(clientStored) + published() + "<div class=\"og-act\">" + M3.button("filled", "key", "Get my code", null) + "</div>", null);
        return "<p class=\"og-small\">You do this once. Google shows its buttons in your own language. The order is the same.</p>" + r.html();
    }

    /** Google waits for the code: nothing else is shown. */
    static String googleWaiting(DriveAccount.View v, long now, String cancelForm) {
        String shown = v.url().replaceFirst("^https://(www\\.)?", "");
        return "<div class=\"og-code\" data-of-wait data-of-until=\"" + v.expiresAt() + "\" data-of-now=\"" + now + "\"><div class=\"og-code-l\"><h2>Enter this code at Google</h2><div class=\"og-code-v\"><code data-i18n-skip>" + M3.esc(v.code()) + "</code><button type=\"button\" class=\"ops-iconbtn\" data-ops-copy=\"" + M3.esc(v.code())
                + "\" aria-label=\"Copy the code\" title=\"Copy the code\">" + M3.icon("content_copy") + "</button></div><div class=\"og-act\">" + M3.linkButton("filled", "open_in_new", "Open the page of Google", v.url(), "target=\"_blank\" rel=\"noopener noreferrer\"")
                + "</div><p class=\"og-small\">Or open this address on your phone:</p><b class=\"og-code-u\" data-i18n-skip>" + M3.esc(shown) + "</b></div>"
                + "<div class=\"og-code-r\"><ol class=\"og-adv\"><li>Enter the code.</li><li>Choose the Google account that should keep the copies.</li><li>Allow Dash to see and manage the files it makes itself.</li></ol>"
                + "<p class=\"og-small\">Does Google say that it has not checked the app? That is your own app. Open the advanced options there and continue.</p>"
                + "<div class=\"og-wait\" role=\"status\"><span class=\"og-dotp\" aria-hidden=\"true\"></span><span data-of-wait-t>Dash is waiting for Google. This page goes on by itself.</span></div><p class=\"og-small\" data-of-left></p>" + cancelForm + "</div></div>";
    }

    static String googleConnected(DriveAccount.View v, String disconnectForm) {
        return "<div class=\"og-done\">" + M3.icon("check_circle", 32) + "<div><b>Google Drive is connected</b>" + (v.email().isEmpty() ? "" : "<span data-i18n-skip>" + M3.esc(v.email()) + "</span>")
                + "<span>Dash makes the folder \"Dash backups\" there by itself. It cannot see your other files.</span></div>" + disconnectForm + "</div>";
    }

    /** Google ended the permission: one button is enough, because the client is stored. */
    static String googleAgain() {
        return published() + "<div class=\"og-act\">" + M3.button("filled", "link", "Connect again", null) + M3.linkButton("tonal", "open_in_new", "Open \"Audience\"", CONSOLE + "/auth/audience", "target=\"_blank\" rel=\"noopener noreferrer\"") + "</div>";
    }

    // ------------------------------------------------------------------ way 2: a service account

    static String driveWarning(boolean buttons) {
        return OpsUi.callout("warn", "warning", "<div class=\"og-warn\"><b>This way only works with Google Workspace.</b> <span>Dash signs in with a technical account. Google gives it no storage of its own, so it needs a shared drive. Private Google accounts (gmail.com) have none.</span>"
                + (buttons ? "<span>Sign in with Google is shorter and works with every account.</span><div class=\"og-act\">"
                        + M3.linkButton("filled", "login", "Sign in with Google instead", OffsiteModule.PAGE + "?step=details&target=drive&way=google", "data-m3-soft") + "</div>" : "") + "</div>");
    }

    static String drive(OffsiteSettings s, boolean stored, String email) {
        Rows r = new Rows();
        project(r, "Sign in with your Workspace account.");
        r.add("Create a service account", "That is a technical user only for Dash; it cannot see your own files. Type a name, for example dash-backup, press \"Create and continue\" and then \"Done\". It needs no role here.",
                open("Create a service account", "https://console.cloud.google.com/iam-admin/serviceaccounts/create"), "A list with an address that ends in .iam.gserviceaccount.com.");
        r.add("Download its key", "Press the address in the list, open the tab \"Keys\", press \"Add key\" and \"Create new key\", choose \"JSON\" and press \"Create\".",
                open("Open the service accounts", "https://console.cloud.google.com/iam-admin/serviceaccounts")
                        + OpsUi.details("help", "Google does not let me create a key", null, false, "<p class=\"og-small\">Newer organisations block keys by default. An administrator of the organisation must first switch off the rule \"Disable service account key creation\" for this project (iam.disableServiceAccountKeyCreation).</p>"),
                "Your browser saves a file that ends in .json. Google gives it out only once.");
        String mail = "<div class=\"og-mail\" data-of-mail" + (email.isEmpty() ? " hidden" : "") + "><div><span class=\"og-small\">Address of the service account</span><b data-of-mail-v data-i18n-skip>" + M3.esc(email) + "</b></div>"
                + "<button type=\"button\" class=\"ops-iconbtn\" data-ops-copy=\"" + M3.esc(email) + "\" aria-label=\"Copy the address\" title=\"Copy the address\">" + M3.icon("content_copy") + "</button></div>";
        r.add("Give the key to Dash", "Choose the file you just downloaded. It is read here in your browser and only sent when you press \"Save and continue\". It is stored encrypted and never shown again.",
                "<div class=\"og-act\"><label class=\"og-file\">" + M3.icon("upload_file", 20) + "<span>Choose the JSON file</span><input type=\"file\" accept=\".json,application/json\" data-of-file></label></div>"
                        + "<p class=\"og-small\" data-of-key role=\"status\">" + (stored ? "A key is stored. Choose a file only to replace it." : "") + "</p>" + mail
                        + OpsUi.details("content_paste", "Paste the text of the file instead", null, false, field("Service account key file (JSON)" + (stored ? " (stored, leave empty to keep)" : ""),
                                "<textarea name=\"drive_key\" rows=\"5\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"" + (stored ? "\u2022\u2022\u2022\u2022 stored \u2022\u2022\u2022\u2022" : "{ &quot;type&quot;: &quot;service_account&quot;, ... }") + "\"></textarea>")),
                "The address of the service account. You need it in step 7.");
        r.add("Create a shared drive", "Open Google Drive, choose \"Shared drives\" on the left, press \"New\", type a name, for example Dash backups, and press \"Create\".",
                open("Open Google Drive", "https://drive.google.com/"), "The empty shared drive. If \"Shared drives\" is missing, your Google plan does not include it: use Sign in with Google.");
        r.add("Share it with the service account", "In the shared drive press \"Manage members\". Paste the address from step 5, choose the role \"Manager\", untick \"Notify people\" and press \"Send\". Only a Manager may delete old copies for good. Dash may use everything this account can reach, so share nothing else with it.",
                mail, "The address in the list of members, with the role \"Manager\".");
        r.add("Create a folder and paste its address", "In the shared drive press \"New\" and \"New folder\", for example Backups. Open the folder, then copy the whole address from the address bar of your browser.",
                field("Address or id of the folder", input("drive_folder_id", s.driveFolderId(), "maxlength=\"300\" required data-of-folder placeholder=\"https://drive.google.com/drive/folders/...\""))
                        + "<p class=\"og-small\" data-of-folder-note role=\"status\"></p>", null);
        return driveWarning(true) + "<p class=\"og-small\">Google shows its buttons in your own language. The order is the same.</p>" + r.html();
    }

    static List<String> texts() {
        OffsiteSettings empty = new OffsiteSettings(false, "", "", "", "", "", "", "", true, "", OffsiteSettings.WAY_GOOGLE, OffsiteSettings.MODE_AFTER, 24, 7, 0, 0, true, false, 7, 2048, false, "", "", 0, 0);
        StringBuilder all = new StringBuilder(folder(empty)).append(drive(empty, true, "")).append(drive(empty, false, "x")).append(driveWarning(false)).append(ways("")).append(googleRows(true)).append(googleRows(false)).append(googleAgain())
                .append(googleWaiting(new DriveAccount.View(false, false, "", true, true, "", "https://www.google.com/device", 0L, ""), 0L, "")).append(googleConnected(new DriveAccount.View(true, false, "", true, false, "", "", 0L, ""), ""));
        for (String[] p : PROVIDERS) {
            all.append(s3(empty, false, p[0]));
        }
        return OffsiteGuide.textNodes(all.toString());
    }
}
