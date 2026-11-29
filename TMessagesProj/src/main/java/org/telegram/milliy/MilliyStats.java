package org.telegram.milliy;

import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;

import java.util.UUID;

/**
 * Anonim foydalanish statistikasi (panel → Foydalanuvchilar): kuniga bir marta tasodifiy qurilma ID,
 * versiya, akkauntlar soni va tanlangan hudud yuboriladi. Telefon raqami, ism, Telegram ID yuborilmaydi.
 */
public class MilliyStats {

    private static final String KEY_DEVICE = "milliy_stats_device", KEY_DAY = "milliy_stats_day";

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    private static String deviceId() {
        String id = prefs().getString(KEY_DEVICE, null);
        if (id == null) {
            id = UUID.randomUUID().toString().replace("-", "");
            prefs().edit().putString(KEY_DEVICE, id).apply();
        }
        return id;
    }

    /** DialogsActivity.onResume: kuniga bir marta. */
    public static void ping(int account) {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        if (today.equals(prefs().getString(KEY_DAY, null))) {
            return;
        }
        send(account, () -> prefs().edit().putString(KEY_DAY, today).apply());
    }

    /** Hudud tanlangach — darhol (kunlik cheklovsiz). */
    public static void pingNow(int account) {
        send(account, null);
    }

    private static void send(int account, Runnable done) {
        if (!UserConfig.getInstance(account).isClientActivated() || MilliyLogin.isBot(account)) {
            return;
        }
        String district = MilliyData.getDistrict(account);
        String mahalla = MilliyData.getMahalla(account);
        StringBuilder q = new StringBuilder("ping?d=").append(deviceId())
                .append("&v=").append(MilliyData.enc(BuildVars.BUILD_VERSION_STRING))
                .append("&a=").append(UserConfig.getActivatedAccountsCount());
        if (district != null) {
            q.append("&district=").append(MilliyData.enc(district))
                    .append("&c=").append(MilliyData.isJoinDeclined(account) ? 0 : 1);
            if (mahalla != null) {
                q.append("&mahalla=").append(MilliyData.enc(mahalla));
            }
        }
        MilliyData.get(q.toString(), 0, body -> {
            if (done != null) {
                done.run();
            }
        }, null);
    }
}
