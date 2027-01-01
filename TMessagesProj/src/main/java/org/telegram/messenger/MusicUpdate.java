package org.telegram.messenger;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Musigram: tells that a newer version is out on GitHub. The project has releases marked as early ones too, so the whole
 * list is asked for and not only the latest. What was found is kept: it is shown at once on the next start.
 */
public final class MusicUpdate {

    private static final String API = "https://api.github.com/repos/Faygooich/Telegram-Music/releases?per_page=20";
    private static final String PAGE = "https://github.com/Faygooich/Telegram-Music/releases";

    private static final String STARTERS = "https://raw.githubusercontent.com/Faygooich/Telegram-Music/main/docs/wave-starters.txt";
    private static final String KEY_STARTERS = "musigramStarters", KEY_STARTERS_CHECKED = "musigramStartersChecked";
    private static final long STARTERS_INTERVAL = 7 * 24 * 60 * 60 * 1000L;
    private static boolean checkingStarters;
    private static long lastStartersTry;

    private static final String KEY_VERSION = "musigramUpdateVersion", KEY_SEEN = "musigramUpdateSeen", KEY_CHECKED = "musigramUpdateChecked";
    /** GitHub takes 60 requests an hour from one address, and people behind one provider may share it. */
    private static final long INTERVAL = 6 * 60 * 60 * 1000L, RETRY = 15 * 60 * 1000L;

    private static boolean checking;
    private static long lastTry;

    private MusicUpdate() {}

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /** @return the version that is out, or null when this one is the newest known */
    public static String getVersion() {
        final String version = prefs().getString(KEY_VERSION, null);
        return isNewer(version, BuildVars.BUILD_VERSION_STRING) ? version : null;
    }

    /** The page the new version is downloaded from. */
    public static String getUrl() {
        return PAGE;
    }

    /** There is a version the user has not been told of yet. */
    public static boolean isUnseen() {
        final String version = getVersion();
        return version != null && !version.equals(prefs().getString(KEY_SEEN, null));
    }

    public static void markSeen() {
        if (isUnseen()) {
            prefs().edit().putString(KEY_SEEN, getVersion()).apply();
        }
    }

    /** Asks GitHub when it was not asked for long; {@link NotificationCenter#musicUpdateChecked} tells of the answer. */
    public static void check() {
        final long now = System.currentTimeMillis();
        // a clock that was moved back must not stop the checks
        if (checking || Math.abs(now - lastTry) < RETRY || Math.abs(now - prefs().getLong(KEY_CHECKED, 0)) < INTERVAL) {
            return;
        }
        checking = true;
        lastTry = now;
        new Thread(() -> {
            String found = null;
            boolean answered = false;
            try {
                found = newest(new JSONArray(load(API)));
                answered = true;
            } catch (Exception e) {
                FileLog.e(e);
            }
            final String version = found;
            final boolean done = answered;
            AndroidUtilities.runOnUIThread(() -> {
                checking = false;
                if (!done) {
                    return;
                }
                // a release may be taken back too: then there is nothing to tell of
                prefs().edit().putString(KEY_VERSION, version).putLong(KEY_CHECKED, now).apply();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.musicUpdateChecked);
            });
        }, "musicUpdate").start();
    }

    /** The channels of genres as they are on GitHub, null when they were not asked for yet. */
    static String getStarters() {
        return prefs().getString(KEY_STARTERS, null);
    }

    /** Asks GitHub for the channels of genres once a week. Only for those who have chosen a genre. @param changed on the main thread, when there are others */
    static void checkStarters(Runnable changed) {
        final long now = System.currentTimeMillis();
        if (checkingStarters || Math.abs(now - lastStartersTry) < RETRY || Math.abs(now - prefs().getLong(KEY_STARTERS_CHECKED, 0)) < STARTERS_INTERVAL) {
            return;
        }
        checkingStarters = true;
        lastStartersTry = now;
        new Thread(() -> {
            String found = null;
            try {
                found = load(STARTERS);
            } catch (Exception e) {
                FileLog.e(e);
            }
            final String starters = found;
            AndroidUtilities.runOnUIThread(() -> {
                checkingStarters = false;
                if (starters == null || WaveStarters.parse(starters).isEmpty()) {
                    return;
                }
                final boolean other = !starters.equals(getStarters());
                prefs().edit().putString(KEY_STARTERS, starters).putLong(KEY_STARTERS_CHECKED, now).apply();
                if (other) {
                    changed.run();
                }
            });
        }, "musicStarters").start();
    }

    private static String load(String url) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("User-Agent", "Musigram");
            if (API.equals(url)) {
                connection.setRequestProperty("Accept", "application/vnd.github+json");
            }
            if (connection.getResponseCode() != 200) {
                throw new IOException("GitHub answered " + connection.getResponseCode());
            }
            try (InputStream stream = connection.getInputStream()) {
                final ByteArrayOutputStream result = new ByteArrayOutputStream();
                final byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) > 0) {
                    result.write(buffer, 0, count);
                }
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    /** The highest version that has a file to install: a release without it is not ready yet. */
    private static String newest(JSONArray releases) {
        String newest = null;
        for (int i = 0; i < releases.length(); i++) {
            final JSONObject release = releases.optJSONObject(i);
            if (release == null || release.optBoolean("draft") || !hasApk(release.optJSONArray("assets"))) {
                continue;
            }
            final String version = withoutPrefix(release.optString("tag_name"));
            if (parse(version) != null && (newest == null || isNewer(version, newest))) {
                newest = version;
            }
        }
        return newest;
    }

    private static boolean hasApk(JSONArray assets) {
        for (int i = 0; assets != null && i < assets.length(); i++) {
            final JSONObject asset = assets.optJSONObject(i);
            if (asset != null && asset.optString("name").endsWith(".apk")) {
                return true;
            }
        }
        return false;
    }

    private static String withoutPrefix(String tag) {
        return tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
    }

    /** "0.10.0" is newer than "0.9.1"; what goes after a dash, as in "0.3.0-beta", is not looked at. */
    static boolean isNewer(String version, String than) {
        final int[] a = parse(version), b = parse(than);
        if (a == null || b == null) {
            return false;
        }
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            final int left = i < a.length ? a[i] : 0, right = i < b.length ? b[i] : 0;
            if (left != right) {
                return left > right;
            }
        }
        return false;
    }

    /** @return the numbers of a version, or null when it is not one */
    private static int[] parse(String version) {
        if (version == null) {
            return null;
        }
        final String[] parts = version.split("[-+]", 2)[0].split("\\.", -1);
        final int[] numbers = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                numbers[i] = Integer.parseInt(parts[i]);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return numbers;
    }
}
