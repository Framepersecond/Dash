package dash.offsite;

import java.util.List;
import java.util.Locale;

/**
 * Turns the technical message of a failed target check or upload into plain steps: what to do now. Every text is fixed, so
 * nothing of the message (and no credential) is repeated here; the page shows the technical message separately. Platform free.
 */
final class OffsiteAdvice {
    private OffsiteAdvice() {
    }

    /** What to do, first thing first; empty when the message is not known.*/
    static List<String> of(OffsiteSettings s, String message) {
        return of(s.googleAccount() ? OffsiteSettings.WAY_GOOGLE : s.target(), message);
    }

    /** Why Google may have ended the permission, and what helps. */
    static List<String> lost() {
        return List.of("Connect Google Drive again. The backups wait and are sent afterwards.",
                "It ended after 7 days? Then the app is still in \"Testing\". Open \"Audience\" at Google and press \"Publish app\" first.",
                "Google also ends it when you remove the access in your Google account, or when it was not used for six months.");
    }

    private static List<String> google(String m) {
        if (m.contains("invalid_grant") || m.contains("ended the connection")) {
            return lost();
        }
        if (m.contains("quota")) {
            return List.of("Your Google Drive is full. Make room there or keep fewer copies.", "Files in the bin of Google Drive also need space.");
        }
        if (m.contains("has not been used") || m.contains("disabled") || m.contains("not configured")) {
            return List.of("The Google Drive API is switched off in your Google Cloud project. Enable it, wait a few minutes and test again.");
        }
        if (m.contains("invalid_client") || m.contains("unauthorized_client")) {
            return List.of("The client was deleted or its secret was changed at Google. Disconnect here, create a new client and connect again.");
        }
        return List.of();
    }

    private static List<String> of(String target, String message) {
        String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (m.isEmpty() || m.contains("the target works")) {
            return List.of();
        }
        if (m.contains("network error")) {
            return List.of("The server did not reach the storage. Check the address for typing mistakes and whether a firewall blocks outgoing connections.");
        }
        return switch (target == null ? "" : target) {
            case OffsiteSettings.WAY_GOOGLE -> google(m);
            case OffsiteSettings.TARGET_DRIVE -> drive(m);
            case OffsiteSettings.TARGET_S3 -> s3(m);
            case OffsiteSettings.TARGET_FOLDER -> folder(m);
            default -> List.of();
        };
    }

    private static List<String> drive(String m) {
        if (m.contains("quota")) {
            return List.of("This folder belongs to a private Google account or to \"My Drive\". Google does not let a service account store files there.",
                    "Use a folder inside a shared drive of Google Workspace, or choose Sign in with Google.");
        }
        if (m.contains("has not been used") || m.contains("disabled") || m.contains("not configured")) {
            return List.of("The Google Drive API is switched off in your Google Cloud project. Enable it, wait a few minutes and test again.");
        }
        if (m.contains("sign-in") || m.contains("token refused")) {
            return List.of("Google does not accept the key. Create a new JSON key for the service account and paste it again.",
                    "Also check that the clock of this server is right. Google refuses a sign-in when it is several minutes off.");
        }
        if (m.contains("not found")) {
            return List.of("Google does not find the folder. Share the shared drive with the address of the service account and give it the role \"Manager\".",
                    "Copy the address of the folder again: open the folder in Google Drive and take the whole address from the browser.",
                    "If the folder is shared and the test still fails, choose Sign in with Google.");
        }
        if (m.contains("access denied")) {
            return List.of("The service account may not write there. Open \"Manage members\" of the shared drive and give its address the role \"Manager\".",
                    "Some organisations block addresses from outside. Then an administrator of Google Workspace must allow it.");
        }
        return List.of();
    }

    private static List<String> s3(String m) {
        if (m.contains("another region")) {
            return List.of("The bucket lives in another region. Copy endpoint and region exactly as the provider shows them for this bucket.");
        }
        if (m.contains("not found")) {
            return List.of("There is no bucket with this name at this address. Check the spelling, then check that endpoint and region belong to the bucket.");
        }
        if (m.contains("access denied") || m.contains("not authorised") || m.contains("signature")) {
            return List.of("The storage refuses the keys. Create a new key pair and paste both parts again; they must belong together.",
                    "Check that the key may read and write this bucket, not only read it.",
                    "Also check that the clock of this server is right. S3 storage refuses requests when it is several minutes off.");
        }
        return List.of();
    }

    private static List<String> folder(String m) {
        if (m.contains("cannot be created") || m.contains("writing to the folder")) {
            return List.of("The server may not write there, or the disk is not connected. Check that the path exists and that the user of the server may write to it.",
                    "Does the server run in a container (Docker, Pterodactyl)? Then the folder must also be mounted into the container.");
        }
        return List.of();
    }

    static List<String> texts() {
        List<String> out = new java.util.ArrayList<>(of(OffsiteSettings.TARGET_S3, "network error"));
        for (String m : new String[] {"quota", "disabled", "sign-in", "not found", "access denied"}) {
            out.addAll(drive(m));
        }
        for (String m : new String[] {"invalid_grant", "quota", "invalid_client"}) {
            out.addAll(google(m));
        }
        for (String m : new String[] {"another region", "not found", "access denied"}) {
            out.addAll(s3(m));
        }
        out.addAll(folder("cannot be created"));
        return out;
    }
}
