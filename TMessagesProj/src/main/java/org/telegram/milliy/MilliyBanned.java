package org.telegram.milliy;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Milliygram: taqiqlangan kanallar (08.12.2026).
 * Ro'yxat serverdagi /panel/banned dan boshqariladi: Din ishlari bo'yicha qo'mita va davlat organlari (sud qarori bilan
 * terroristik / ekstremistik deb topilgan) ro'yxatidagi kanallar. Foydalanuvchi a'zo bo'lsa — kanaldan chiqariladi va
 * sababi ko'rsatiladi; bunday kanalni ochish va taklif havolasi orqali qo'shilish ham to'xtatiladi.
 * Kanal yaratuvchisi chiqarilmaydi (Telegram'da egasi chiqsa kanal egasiz qoladi) — faqat ochish to'xtatiladi.
 */
public class MilliyBanned {

    private static final String PATH = "banned";
    private static final long MAX_AGE = 6 * 60 * 60 * 1000L; // to'liq ro'yxat 6 soatda bir
    private static final long CHECK_EVERY = 10 * 60 * 1000L; // ilova ochiq bo'lsa — 10 daqiqada versiya tekshiriladi
    private static final long INVITE_RECHECK = 24 * 60 * 60 * 1000L; // taklif havolasi akkaunt bo'yicha kuniga bir tekshiriladi
    private static final int INVITE_CHECKS_PER_RUN = 10; // checkChatInvite cheklovi (flood) uchun
    private static final long CHANNEL_SHIFT = -1000000000000L; // Bot API: kanal ID = -100…

    private static class Item {
        int key;
        String source;
        String title;
    }

    private static HashMap<Long, Item> byChatId = new HashMap<>();
    private static HashMap<String, Item> byUsername = new HashMap<>();
    private static HashMap<String, Item> byInvite = new HashMap<>();
    private static String loadedBody;
    private static String loadedVersion = "";
    private static long lastCheck;
    private static boolean loopRunning;
    private static final HashSet<Integer> checking = new HashSet<>();

    static {
        apply(MilliyData.cached(PATH));
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("milliy_banned", Context.MODE_PRIVATE);
    }

    /** DialogsActivity.onResume'dan: ro'yxatni yangilaydi va barcha akkauntlarni tekshiradi. */
    public static void refresh() {
        long now = System.currentTimeMillis();
        if (now - lastCheck >= CHECK_EVERY - 1000) {
            lastCheck = now;
            MilliyData.get(PATH + "/version", 0, body -> {
                String v = null;
                try {
                    v = new JSONObject(body).optString("v", null);
                } catch (Exception ignore) {
                }
                boolean changed = v != null && !v.equals(loadedVersion);
                MilliyData.get(PATH, changed ? 0 : MAX_AGE, MilliyBanned::onBody, null);
            }, () -> MilliyData.get(PATH, MAX_AGE, MilliyBanned::onBody, null));
        } else {
            checkAll();
        }
        if (!loopRunning) {
            loopRunning = true;
            AndroidUtilities.runOnUIThread(MilliyBanned::loop, CHECK_EVERY);
        }
    }

    private static void loop() {
        loopRunning = false;
        if (!ApplicationLoader.mainInterfacePaused) {
            refresh();
        }
    }

    private static void onBody(String body) {
        if (body != null && !body.equals(loadedBody)) {
            apply(body);
        }
        checkAll();
    }

    private static void apply(String body) {
        if (body == null) {
            return;
        }
        HashMap<Long, Item> ids = new HashMap<>();
        HashMap<String, Item> names = new HashMap<>();
        HashMap<String, Item> invites = new HashMap<>();
        try {
            JSONObject root = new JSONObject(body);
            JSONArray items = root.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.getJSONObject(i);
                Item it = new Item();
                it.key = o.optInt("k");
                it.source = o.optString("s", "din");
                it.title = o.isNull("t") ? "" : o.optString("t", "");
                if (!o.isNull("id")) {
                    long peer = o.getLong("id");
                    ids.put(peer < CHANNEL_SHIFT ? -(peer - CHANNEL_SHIFT) : -peer, it); // -100123 → 123
                }
                if (!o.isNull("u")) {
                    names.put(o.getString("u").toLowerCase(), it);
                }
                if (!o.isNull("h")) {
                    invites.put(o.getString("h"), it);
                }
            }
            loadedVersion = root.optString("v", "");
        } catch (Exception e) {
            FileLog.e(e);
            return;
        }
        byChatId = ids;
        byUsername = names;
        byInvite = invites;
        loadedBody = body;
    }

    private static Item find(TLRPC.Chat chat) {
        if (chat == null) {
            return null;
        }
        Item it = byChatId.get(chat.id);
        if (it != null) {
            return it;
        }
        if (!TextUtils.isEmpty(chat.username) && (it = byUsername.get(chat.username.toLowerCase())) != null) {
            return it;
        }
        if (chat.usernames != null) {
            for (TLRPC.TL_username u : chat.usernames) {
                if (u != null && u.active && !TextUtils.isEmpty(u.username) && (it = byUsername.get(u.username.toLowerCase())) != null) {
                    return it;
                }
            }
        }
        long known = prefs().getLong("inv_chat_" + chat.id, 0); // taklif havolasidan aniqlangan kanal
        if (known != 0) {
            for (Item x : byInvite.values()) {
                if (x.key == known) {
                    return x;
                }
            }
        }
        return null;
    }

    public static boolean isBanned(TLRPC.Chat chat) {
        return find(chat) != null;
    }

    public static boolean isBannedInvite(String hash, TLRPC.Chat chat) {
        Item it = hash != null ? byInvite.get(hash) : null;
        if (it != null && chat != null) {
            prefs().edit().putLong("inv_chat_" + chat.id, it.key).apply();
        }
        return it != null || find(chat) != null;
    }

    private static void checkAll() {
        if (byChatId.isEmpty() && byUsername.isEmpty() && byInvite.isEmpty()) {
            return;
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.isValidAccount(a) && UserConfig.getInstance(a).isClientActivated() && !MilliyLogin.isBot(a)) {
                check(a);
            }
        }
    }

    /** Akkauntning chatlarini ro'yxat bilan solishtiradi; a'zo bo'lsa — chiqaradi. */
    public static void check(int account) {
        if (checking.contains(account)) {
            return;
        }
        final MessagesController mc = MessagesController.getInstance(account);
        if (!mc.dialogsLoaded) {
            return; // chatlar hali yuklanmagan — keyingi safar
        }
        final ArrayList<String> left = new ArrayList<>();
        final ArrayList<TLRPC.Dialog> dialogs = new ArrayList<>(mc.getAllDialogs());
        for (TLRPC.Dialog d : dialogs) {
            if (!DialogObject.isChatDialog(d.id)) {
                continue;
            }
            TLRPC.Chat chat = mc.getChat(-d.id);
            Item it = find(chat);
            if (it != null && leave(account, chat, it)) {
                left.add(chat.title);
            }
        }
        if (!left.isEmpty()) {
            notifyLeft(left);
        }
        checkInvites(account);
    }

    /** Yopiq kanallar (faqat taklif havolasi ma'lum): checkChatInvite bilan a'zolikni aniqlaydi. */
    private static void checkInvites(int account) {
        if (byInvite.isEmpty()) {
            return;
        }
        final long now = System.currentTimeMillis();
        final SharedPreferences p = prefs();
        final ArrayList<String> queue = new ArrayList<>();
        for (String hash : byInvite.keySet()) {
            if (now - p.getLong("inv_t_" + account + "_" + hash, 0) > INVITE_RECHECK && queue.size() < INVITE_CHECKS_PER_RUN) {
                queue.add(hash);
            }
        }
        if (queue.isEmpty()) {
            return;
        }
        checking.add(account);
        nextInvite(account, queue, 0, new ArrayList<>());
    }

    private static void nextInvite(int account, ArrayList<String> queue, int index, ArrayList<String> left) {
        if (index >= queue.size()) {
            checking.remove(account);
            if (!left.isEmpty()) {
                notifyLeft(left);
            }
            return;
        }
        final String hash = queue.get(index);
        TLRPC.TL_messages_checkChatInvite req = new TLRPC.TL_messages_checkChatInvite();
        req.hash = hash;
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            Item it = byInvite.get(hash);
            if (error == null || error.text == null || !error.text.startsWith("FLOOD_WAIT")) { // flood bo'lsa — keyinroq qayta
                prefs().edit().putLong("inv_t_" + account + "_" + hash, System.currentTimeMillis()).apply();
            }
            if (it != null && response instanceof TLRPC.ChatInvite) {
                TLRPC.ChatInvite invite = (TLRPC.ChatInvite) response;
                if (invite.chat != null) {
                    prefs().edit().putLong("inv_chat_" + invite.chat.id, it.key).apply();
                    if (invite instanceof TLRPC.TL_chatInviteAlready) { // a'zo
                        MessagesController.getInstance(account).putChat(invite.chat, false);
                        if (leave(account, invite.chat, it)) {
                            left.add(invite.chat.title);
                        }
                    }
                }
            }
            AndroidUtilities.runOnUIThread(() -> nextInvite(account, queue, index + 1, left), 1500);
        }));
    }

    /** Kanaldan chiqaradi. Yaratuvchi bo'lsa yoki allaqachon chiqqan bo'lsa — false. */
    private static boolean leave(int account, TLRPC.Chat chat, Item it) {
        if (chat == null || chat.creator || ChatObject.isNotInChat(chat)) {
            return false;
        }
        final MessagesController mc = MessagesController.getInstance(account);
        mc.deleteParticipantFromChat(chat.id, mc.getUser(UserConfig.getInstance(account).getClientUserId()));
        report(account, chat, it);
        return true;
    }

    private static void report(int account, TLRPC.Chat chat, Item it) {
        final String acc = Utilities.MD5("mg" + UserConfig.getInstance(account).getClientUserId());
        final String url = PATH + "/left?k=" + it.key + "&d=" + MilliyData.enc(MilliyStats.deviceId()) + "&a=" + acc
                + "&id=" + (CHANNEL_SHIFT - chat.id) + "&t=" + MilliyData.enc(chat.title == null ? "" : chat.title);
        MilliyData.hit(url);
    }

    private static void notifyLeft(ArrayList<String> titles) {
        BaseFragment fragment = LaunchActivity.getLastFragment();
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String t : titles) {
            sb.append("\n• ").append(t);
        }
        try {
            new AlertDialog.Builder(fragment.getParentActivity())
                    .setTitle(LocaleController.getString(R.string.MilliyBannedLeftTitle))
                    .setMessage(AndroidUtilities.replaceTags(LocaleController.getString(R.string.MilliyBannedLeftText) + "\n" + sb))
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .show();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /**
     * Kanal ochilganda (ChatActivity): taqiqlangan bo'lsa ogohlantiradi, a'zo bo'lsa chiqaradi va oynani yopadi.
     * @return true — oyna yopilyapti
     */
    public static boolean blockOpen(BaseFragment fragment, TLRPC.Chat chat) {
        Item it = find(chat);
        if (it == null) {
            return false;
        }
        leave(fragment.getCurrentAccount(), chat, it);
        AndroidUtilities.runOnUIThread(() -> {
            showBlocked(fragment);
            fragment.finishFragment();
        });
        return true;
    }

    public static void showBlocked(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        try {
            new AlertDialog.Builder(fragment.getParentActivity())
                    .setTitle(LocaleController.getString(R.string.MilliyBannedTitle))
                    .setMessage(AndroidUtilities.replaceTags(LocaleController.getString(R.string.MilliyBannedText)))
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .show();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
