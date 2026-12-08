package org.telegram.milliy;

import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;

/**
 * Milliygram: kirgandan keyingi tekshiruv.
 * 08.12.2026 (foydalanuvchi qarori): 2FA endi MAJBURIY EMAS — «parol qo'ymaguncha yopilmaydi» oynasi
 * (MilliyTwoFaRequiredActivity) ochilmaydi. Ikki bosqichli parol faqat Sozlamalar → «Xavfsizlik holati»da tavsiya qilinadi.
 * Bu yerda faqat hudud tanlash oynasi chaqiriladi (avval 2FA'dan keyin ochilardi).
 */
public class MilliyTwoFa {

    public static void check(BaseFragment fragment) {
        final int account = fragment.getCurrentAccount();
        if (!UserConfig.getInstance(account).isClientActivated() || MilliyLogin.isBot(account)) {
            return; // bot sifatida kirilgan akkauntda hudud so'ralmaydi
        }
        MilliyRegionSheet.checkRequired(fragment);
    }

    static void markVerified(int account) {
        // eski MilliyTwoFaRequiredActivity bilan moslik uchun; endi hech narsa qilmaydi
    }
}
