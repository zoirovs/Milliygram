package org.telegram.milliy;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Milliygram server bilan ishlash (hududlar, kanallar, valyuta, ob-havo) va akkaunt bo'yicha sozlamalar. */
public class MilliyData {

    /** Asosiy manzil. Eski manzil zaxira: yangi domen ishlamaguncha va tarmoqda muammo bo'lganda ilova to'xtab qolmaydi. */
    private static final String API_MAIN = "https://milliygram.cyberhimoya.uz/api/v1/";
    private static final String API_RESERVE = "https://platforma.cyberhimoya.uz/api/v1/";
    private static volatile String apiBase;
    private static boolean mainProbed;

    private static final String KEY_DISTRICT = "milliy_district";
    private static final String KEY_DISTRICT_NAME = "milliy_district_name";
    private static final String KEY_OFFERED = "milliy_offered";

    // ---------- HTTP + kesh ----------

    private static SharedPreferences cachePrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("milliy_cache", Context.MODE_PRIVATE);
    }

    /** Keshdagi javob (bo'lsa). */
    public static String cached(String path) {
        return cachePrefs().getString("body_" + path, null);
    }

    /**
     * GET so'rov. maxAgeMs ichidagi kesh bo'lsa — tarmoqqa chiqmaydi.
     * Tarmoq ishlamasa, eski kesh qaytariladi; u ham bo'lmasa onError.
     */
    public static void get(String path, long maxAgeMs, Utilities.Callback<String> onResult, Runnable onError) {
        final SharedPreferences prefs = cachePrefs();
        final String old = prefs.getString("body_" + path, null);
        if (old != null && System.currentTimeMillis() - prefs.getLong("time_" + path, 0) < maxAgeMs) {
            onResult.run(old);
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            final String base = api();
            String body = fetch(base + path, 10000);
            if (body == null) {
                final String other = API_MAIN.equals(base) ? API_RESERVE : API_MAIN;
                body = fetch(other + path, 10000);
                if (body != null) {
                    setApiBase(other);
                }
            }
            if (body != null) {
                prefs.edit().putString("body_" + path, body).putLong("time_" + path, System.currentTimeMillis()).apply();
            }
            final String result = body != null ? body : old;
            AndroidUtilities.runOnUIThread(() -> {
                if (result != null) {
                    onResult.run(result);
                } else if (onError != null) {
                    onError.run();
                }
            });
        });
    }

    /**
     * Kutmasdan: keshda nima bo'lsa (eskirgan bo'lsa ham) darhol beradi, eskirgan bo'lsa fonda yangilaydi.
     * Kesh umuman yo'q bo'lsagina tarmoqni kutadi.
     */
    public static void getFast(String path, long maxAgeMs, Utilities.Callback<String> onResult, Runnable onError) {
        final String old = cached(path);
        if (old == null) {
            get(path, maxAgeMs, onResult, onError);
            return;
        }
        onResult.run(old);
        get(path, maxAgeMs, b -> {}, null);
    }

    /** Hozir ishlayotgan API manzili. Zaxirada turgan bo'lsa, asosiy manzil bir marta tekshiriladi. */
    public static String api() {
        if (apiBase == null) {
            apiBase = cachePrefs().getString("api_base", API_RESERVE);
        }
        if (API_RESERVE.equals(apiBase) && !mainProbed) {
            mainProbed = true;
            Utilities.globalQueue.postRunnable(() -> {
                if (fetch(API_MAIN + "config", 5000) != null) {
                    setApiBase(API_MAIN);
                }
            });
        }
        return apiBase;
    }

    private static void setApiBase(String base) {
        apiBase = base;
        cachePrefs().edit().putString("api_base", base).apply();
    }

    private static String fetch(String url, int connectTimeout) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "Milliygram/" + BuildVars.BUILD_VERSION_STRING);
            if (connection.getResponseCode() == 200) {
                try (InputStream in = connection.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    return out.toString("UTF-8");
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        return null;
    }

    public static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    // ---------- Hududlar ro'yxati (internetsiz) ----------

    /**
     * Viloyat/tuman ro'yxati: keshdagi server javobi yoki ilova ichidagi nusxa (assets/milliy_regions.json).
     * Darhol qaytadi; serverdan yangisi haftasiga bir marta fonda olinadi.
     */
    public static JSONArray regions() {
        String body = cached("regions");
        if (body == null) {
            try (InputStream in = ApplicationLoader.applicationContext.getAssets().open("milliy_regions.json")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                body = out.toString("UTF-8");
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        get("regions", 7L * 24 * 3600 * 1000, b -> {}, null); // fonda yangilash
        try {
            return body == null ? new JSONArray() : new JSONArray(body);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    // ---------- Umumiy tanlov (birinchi akkauntda bir marta) ----------

    private static final String G_DISTRICT = "milliy_g_district", G_DISTRICT_NAME = "milliy_g_district_name", G_JOIN = "milliy_g_join", G_MAHALLA = "milliy_g_mahalla";

    private static SharedPreferences globalPrefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /** Birinchi akkauntda tanlangan hudud va rozilik — keyingi akkauntlar shu bilan jim davom etadi. */
    public static void saveGlobalChoice(String code, String name, String mahalla, boolean join) {
        globalPrefs().edit().putString(G_DISTRICT, code).putString(G_DISTRICT_NAME, name).putString(G_MAHALLA, mahalla).putBoolean(G_JOIN, join).apply();
    }

    public static boolean hasGlobalChoice() {
        return globalPrefs().getString(G_DISTRICT, null) != null;
    }

    /**
     * Yangi akkaunt: hudud tanlanmagan, lekin umumiy tanlov bor — ekran ko'rsatmay o'sha hududni qo'yadi va
     * rozilik bergan bo'lsa kanallarga fonda qo'shiladi. true — qo'llandi.
     */
    public static boolean applyGlobalChoice(int account) {
        final SharedPreferences g = globalPrefs();
        if (g.getString(G_DISTRICT, null) == null) {
            // eski o'rnatishlar: umumiy tanlov yo'q — hududi bor birinchi akkauntdan olinadi
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (a != account && UserConfig.getInstance(a).isClientActivated() && getDistrict(a) != null) {
                    saveGlobalChoice(getDistrict(a), getDistrictName(a), getMahalla(a), !isJoinDeclined(a));
                    break;
                }
            }
        }
        final String code = g.getString(G_DISTRICT, null);
        if (code == null || getDistrict(account) != null) {
            return false;
        }
        final boolean join = g.getBoolean(G_JOIN, true);
        setMahalla(account, g.getString(G_MAHALLA, null));
        setDistrict(account, code, g.getString(G_DISTRICT_NAME, code));
        setJoinDeclined(account, !join);
        if (join) {
            joinDistrictChannels(account);
        }
        return true;
    }

    // ---------- Akkaunt sozlamalari ----------

    public static String getDistrict(int account) {
        return MessagesController.getMainSettings(account).getString(KEY_DISTRICT, null);
    }

    public static String getDistrictName(int account) {
        return MessagesController.getMainSettings(account).getString(KEY_DISTRICT_NAME, null);
    }

    private static final String KEY_MAHALLA = "milliy_mahalla";

    /** Tanlangan mahalla (MFY) nomi, eski lotinda; tanlanmagan bo'lsa null. */
    public static String getMahalla(int account) {
        return MessagesController.getMainSettings(account).getString(KEY_MAHALLA, null);
    }

    /** setDistrict'dan OLDIN chaqiriladi: districtChanged mahallani ham serverga yuboradi. */
    public static void setMahalla(int account, String name) {
        MessagesController.getMainSettings(account).edit().putString(KEY_MAHALLA, name).apply();
    }

    private static JSONObject mahallas;

    /** Tuman kodi bo'yicha mahallalar (ilova ichidagi milliy_mahallas.json, 1amaster MFY bazasidan). */
    public static JSONArray mahallas(String districtCode) {
        if (mahallas == null) {
            try (InputStream in = ApplicationLoader.applicationContext.getAssets().open("milliy_mahallas.json")) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                mahallas = new JSONObject(out.toString("UTF-8"));
            } catch (Exception e) {
                FileLog.e(e);
                mahallas = new JSONObject();
            }
        }
        JSONArray a = districtCode != null ? mahallas.optJSONArray(districtCode) : null;
        return a != null ? a : new JSONArray();
    }

    public static void setDistrict(int account, String code, String name) {
        MessagesController.getMainSettings(account).edit().putString(KEY_DISTRICT, code).putString(KEY_DISTRICT_NAME, name).apply();
        MilliyService.districtChanged(account);
    }

    /** Hudud kanali sifatida allaqachon ishlangan kanallar — ularga qayta qo'shilmaydi. */
    public static Set<String> getOffered(int account) {
        return new HashSet<>(MessagesController.getMainSettings(account).getStringSet(KEY_OFFERED, new HashSet<>()));
    }

    public static void addOffered(int account, List<String> usernames) {
        Set<String> set = getOffered(account);
        for (String u : usernames) {
            set.add(u.toLowerCase());
        }
        MessagesController.getMainSettings(account).edit().putStringSet(KEY_OFFERED, set).apply();
    }

    // ---------- Kanallar ----------

    public static class Channel {
        public String username, title, scope;
        public int subscribers;
    }

    public static ArrayList<Channel> parseChannels(String json, Set<String> skip) {
        ArrayList<Channel> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Channel c = new Channel();
                c.username = o.getString("username");
                c.title = o.optString("title", c.username);
                c.scope = o.optString("scope");
                c.subscribers = o.optInt("subscribers");
                if (skip == null || !skip.contains(c.username.toLowerCase())) {
                    list.add(c);
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return list;
    }

    // ---------- Hudud kanallariga avtomatik qo'shilish ----------

    private static final String KEY_JOIN_SYNC = "milliy_join_sync";
    private static final String KEY_JOIN_DECLINED = "milliy_join_declined";
    private static final String KEY_JOIN_PENDING = "milliy_join_pending";
    private static final Set<Integer> joining = new HashSet<>();

    public static boolean isJoinDeclined(int account) {
        return MessagesController.getMainSettings(account).getBoolean(KEY_JOIN_DECLINED, false);
    }

    public static void setJoinDeclined(int account, boolean declined) {
        MessagesController.getMainSettings(account).edit().putBoolean(KEY_JOIN_DECLINED, declined).apply();
    }

    private static final String KEY_JOIN_LAST = "milliy_join_last";
    private static final long JOIN_RESYNC_MS = 6L * 3600 * 1000;

    /**
     * DialogsActivity.onResume: rozilik bergan foydalanuvchi uchun 6 soatda bir marta ro'yxat yangilanadi —
     * panelda keyin qo'shilgan (tuman/viloyat/butun O'zbekiston) kanallarga ham qo'shiladi. Oldin ishlanganlariga qayta qo'shmaydi.
     */
    public static void periodicJoin(int account) {
        if (!UserConfig.getInstance(account).isClientActivated() || MilliyLogin.isBot(account)
                || getDistrict(account) == null || isJoinDeclined(account)) {
            return;
        }
        final SharedPreferences prefs = MessagesController.getMainSettings(account);
        final long now = System.currentTimeMillis();
        if (now - prefs.getLong(KEY_JOIN_LAST, 0) < JOIN_RESYNC_MS) {
            return;
        }
        prefs.edit().putLong(KEY_JOIN_LAST, now).apply();
        joinDistrictChannels(account);
    }

    /** Javobi kerak bo'lmagan so'rov (hisob uchun): keshga yozilmaydi. */
    public static void hit(String pathWithQuery) {
        Utilities.globalQueue.postRunnable(() -> fetch(api() + pathWithQuery, 10000));
    }

    private static void reportJoined(String username) {
        Utilities.globalQueue.postRunnable(() -> fetch(api() + "channels/joined?u=" + enc(username) + "&d=" + MilliyStats.deviceId(), 10000));
    }

    /** Hudud tanlanganda chaqiriladi: yangi hudud kanallariga fonda qo'shiladi. */
    public static void joinDistrictChannels(int account) {
        MessagesController.getMainSettings(account).edit().putBoolean(KEY_JOIN_SYNC, true).apply();
        resumeDistrictJoin(account);
    }

    /**
     * Tugallanmagan ishni davom ettiradi (tarmoq uzilgan yoki ilova yopilgan bo'lsa).
     * Ish qolmagan bo'lsa tarmoqqa chiqmaydi. Bir marta qo'shilgan kanalga qayta qo'shmaydi:
     * foydalanuvchi chiqib ketsa, chiqib ketgani qoladi.
     */
    public static void resumeDistrictJoin(int account) {
        if (joining.contains(account) || !UserConfig.getInstance(account).isClientActivated() || MilliyLogin.isBot(account)) {
            return;
        }
        final SharedPreferences prefs = MessagesController.getMainSettings(account);
        if (!prefs.getBoolean(KEY_JOIN_SYNC, false)) {
            if (!prefs.getStringSet(KEY_JOIN_PENDING, new HashSet<>()).isEmpty()) {
                joining.add(account);
                joinNextPending(account);
            }
            return;
        }
        final String district = getDistrict(account);
        if (TextUtils.isEmpty(district)) {
            prefs.edit().remove(KEY_JOIN_SYNC).apply();
            return;
        }
        joining.add(account);
        get("channels?district=" + enc(district), 0, body -> {
            MessagesController.getMainSettings(account).edit().putLong(KEY_JOIN_LAST, System.currentTimeMillis()).apply();
            ArrayList<String> usernames = new ArrayList<>();
            for (Channel c : parseChannels(body, getOffered(account))) {
                usernames.add(c.username);
            }
            addOffered(account, usernames);
            Set<String> pending = new HashSet<>(prefs.getStringSet(KEY_JOIN_PENDING, new HashSet<>()));
            pending.addAll(usernames);
            prefs.edit().putStringSet(KEY_JOIN_PENDING, pending).remove(KEY_JOIN_SYNC).apply();
            joinNextPending(account);
        }, () -> joining.remove(account));
    }

    private static void joinNextPending(int account) {
        final SharedPreferences prefs = MessagesController.getMainSettings(account);
        final Set<String> pending = new HashSet<>(prefs.getStringSet(KEY_JOIN_PENDING, new HashSet<>()));
        if (pending.isEmpty() || !UserConfig.getInstance(account).isClientActivated()) {
            joining.remove(account);
            if (prefs.getBoolean(KEY_JOIN_SYNC, false)) { // jarayon davomida hudud yana o'zgargan
                resumeDistrictJoin(account);
            }
            return;
        }
        final String username = pending.iterator().next();
        final MessagesController controller = MessagesController.getInstance(account);
        controller.getUserNameResolver().resolve(username, peerId -> {
            if (peerId == null && !ApplicationLoader.isNetworkOnline()) { // tarmoq yo'q: keyingi safar davom etadi
                joining.remove(account);
                return;
            }
            pending.remove(username);
            prefs.edit().putStringSet(KEY_JOIN_PENDING, pending).apply();
            if (peerId != null && peerId < 0 && peerId != Long.MIN_VALUE) {
                TLRPC.Chat chat = controller.getChat(-peerId);
                if (chat != null && ChatObject.isNotInChat(chat)) {
                    controller.addUserToChat(chat.id, UserConfig.getInstance(account).getCurrentUser(), 0, null, null, null);
                    reportJoined(username); // panelda a'zolar chegarasi shu hisob bo'yicha
                }
            }
            AndroidUtilities.runOnUIThread(() -> joinNextPending(account), 1500);
        });
    }

    public static boolean isEmpty(String s) {
        return TextUtils.isEmpty(s);
    }
}
