package org.telegram.milliy;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * Jildlar: «Standart jildlar» yoqiq bo'lsa tablar boshida doim Barcha | Shaxsiy | Guruhlar | Kanallar | Botlar
 * (telefondagi virtual jildlar, MilliyAdminFolders.STD_*), keyin foydalanuvchining o'z jildlari.
 * Tablarda faqat ikonka (nomi Sozlamalar → Chat jildlari'da ko'rinadi).
 */
public class MilliyFolders {

    private static final int[] FLAGS = {
            MessagesController.DIALOG_FILTER_FLAG_CONTACTS | MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS,
            MessagesController.DIALOG_FILTER_FLAG_GROUPS,
            MessagesController.DIALOG_FILTER_FLAG_CHANNELS,
            MessagesController.DIALOG_FILTER_FLAG_BOTS,
    };
    private static final int[] ICONS = {R.drawable.msg_folders_private, R.drawable.msg_folders_groups, R.drawable.msg_folders_channels, R.drawable.msg_folders_bots};
    private static final int ICON_ALL = R.drawable.msg_limit_chats;
    private static final int ICON_DEFAULT = R.drawable.msg_folders;

    /** Foydalanuvchi tanlay oladigan jild ikonkalari. */
    public static final int[] ICON_CHOICES = {
            R.drawable.msg_folders_private, R.drawable.msg_folders_groups, R.drawable.msg_folders_channels, R.drawable.msg_folders_bots,
            R.drawable.msg_folders_read, R.drawable.msg_folders_muted, R.drawable.msg_folders_archive, R.drawable.msg_fave,
            R.drawable.msg_home, R.drawable.msg_work, R.drawable.msg_payment_card, R.drawable.msg_media,
            R.drawable.msg_gift_premium, R.drawable.msg_calendar2, R.drawable.msg_location, R.drawable.msg_message,
            R.drawable.msg_emoji_activities, R.drawable.msg_emoji_travel, R.drawable.msg_emoji_flags, R.drawable.msg_emoji_cat,
    };
    private static final int[] ICON_NAMES = {
            R.string.MilliyIcon0, R.string.MilliyIcon1, R.string.MilliyIcon2, R.string.MilliyIcon3, R.string.MilliyIcon4,
            R.string.MilliyIcon5, R.string.MilliyIcon6, R.string.MilliyIcon7, R.string.MilliyIcon8, R.string.MilliyIcon9,
            R.string.MilliyIcon10, R.string.MilliyIcon11, R.string.MilliyIcon12, R.string.MilliyIcon13, R.string.MilliyIcon14,
            R.string.MilliyIcon15, R.string.MilliyIcon16, R.string.MilliyIcon17, R.string.MilliyIcon18, R.string.MilliyIcon19,
    };

    private static int customIcon(int account, int filterId) {
        return MessagesController.getMainSettings(account).getInt("milliy_folder_icon_" + filterId, -1);
    }

    /** Jild ikonkasi: tanlangani, bo'lmasa milliy/virtual jild ikonkasi, bo'lmasa umumiy jild ikonkasi. */
    public static int iconFor(int account, MessagesController.DialogFilter f) {
        int c = customIcon(account, f.id);
        if (c >= 0 && c < ICON_CHOICES.length) {
            return ICON_CHOICES[c];
        }
        int st = MilliyAdminFolders.stdType(f);
        if (st >= 0) {
            return MilliyAdminFolders.STD_ICONS[st];
        }
        int t = milliyType(f);
        if (t >= 0) {
            return ICONS[t];
        }
        if (f.milliyAdmin >= 0 && f.milliyAdmin < MilliyAdminFolders.ICONS.length) {
            return MilliyAdminFolders.ICONS[f.milliyAdmin];
        }
        return ICON_DEFAULT;
    }

    public static void chooseIcon(BaseFragment fragment, MessagesController.DialogFilter f) {
        if (fragment.getParentActivity() == null || f == null) {
            return;
        }
        int account = fragment.getCurrentAccount();
        CharSequence[] items = new CharSequence[ICON_CHOICES.length + 1];
        int[] icons = new int[ICON_CHOICES.length + 1];
        for (int i = 0; i < ICON_CHOICES.length; i++) {
            items[i] = LocaleController.getString(ICON_NAMES[i]);
            icons[i] = ICON_CHOICES[i];
        }
        items[ICON_CHOICES.length] = LocaleController.getString(R.string.MilliyIconDefault);
        icons[ICON_CHOICES.length] = R.drawable.msg_reset;
        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(fragment.getParentActivity());
        b.setTitle(LocaleController.getString(R.string.MilliyFolderIcon));
        b.setItems(items, icons, (d, which) -> {
            SharedPreferences.Editor e = MessagesController.getMainSettings(account).edit();
            if (which >= ICON_CHOICES.length) {
                e.remove("milliy_folder_icon_" + f.id);
            } else {
                e.putInt("milliy_folder_icon_" + f.id, which);
            }
            e.apply();
            org.telegram.messenger.NotificationCenter.getInstance(account).postNotificationName(org.telegram.messenger.NotificationCenter.dialogFiltersUpdated);
        });
        fragment.showDialog(b.create());
    }

    // «Standart jildlar» (yoqiq): tablar boshida doim Barcha · Shaxsiy · Guruhlar · Kanallar · Botlar (telefondagi virtual
    // jildlar — MilliyAdminFolders.STD_*, serverga yozilmaydi, limitga kirmaydi). Ulardan keyin faqat foydalanuvchi Milliygramda
    // o'zi qo'shgan jildlar (KEY_ALLOWED). Akkauntdagi qolgan jildlar serverda qoladi, bu yerda yashirin («Akkauntdagi boshqa
    // jildlar»dan qo'shiladi). Shaxsiy/Guruhlar/... nusxalari umuman chiqmaydi. O'chirilsa — oddiy Telegram kabi: hamma jildlar.
    private static final String KEY_STRICT = "milliy_folders_strict";
    private static final String KEY_ALLOWED = "milliy_folders_allowed";
    private static final String KEY_USER_HIDDEN = "milliy_folders_user_hidden";

    public static boolean isStrict(int account) {
        return MessagesController.getMainSettings(account).getBoolean(KEY_STRICT, true);
    }

    public static void setStrict(int account, boolean on) {
        MessagesController.getMainSettings(account).edit().putBoolean(KEY_STRICT, on).apply();
        MilliyAdminFolders.apply(account); // standart (virtual) jildlarni qo'shadi/olib tashlaydi
    }

    private static Set<String> set(int account, String key) {
        return MessagesController.getMainSettings(account).getStringSet(key, new HashSet<>());
    }

    private static void edit(int account, String key, int id, boolean add) {
        Set<String> s = new HashSet<>(set(account, key));
        boolean changed = add ? s.add(String.valueOf(id)) : s.remove(String.valueOf(id));
        if (changed) {
            MessagesController.getMainSettings(account).edit().putStringSet(key, s).apply();
        }
    }

    private static void notifyChanged(int account) {
        org.telegram.messenger.NotificationCenter.getInstance(account).postNotificationName(org.telegram.messenger.NotificationCenter.dialogFiltersUpdated);
    }

    /** Jild tablarda ko'rinadimi. */
    public static boolean isVisible(int account, MessagesController.DialogFilter f) {
        return isVisible(account, f, MessagesController.getInstance(account).getDialogFilters());
    }

    private static boolean isVisible(int account, MessagesController.DialogFilter f, ArrayList<MessagesController.DialogFilter> filters) {
        if (f == null || f.isDefault() || MilliyAdminFolders.isVirtual(f)) {
            return true;
        }
        final String id = String.valueOf(f.id);
        if (set(account, KEY_USER_HIDDEN).contains(id)) {
            return false;
        }
        if (!isStrict(account)) {
            return true;
        }
        // standart rejimda faqat foydalanuvchi Milliygramda o'zi qo'shgan jildlar (yaratgan, havola orqali qo'shilgan yoki
        // «Akkauntdagi boshqa jildlar»dan qo'shgan) ko'rinadi; akkauntdagi eski va boshqa qurilmada yaratilgan jildlar yashirin
        return set(account, KEY_ALLOWED).contains(id) && !isReplacedByStd(account, f);
    }

    /** «Akkauntdagi boshqa jildlar» → «Qo'shish»: jild ko'rinadi va tablarda oxiriga (standartlardan keyin) o'tadi. */
    public static void addToTabs(int account, MessagesController.DialogFilter f) {
        unhide(account, f.id);
        MessagesController mc = MessagesController.getInstance(account);
        ArrayList<MessagesController.DialogFilter> list = mc.dialogFilters;
        int idx = list.indexOf(f), lastReal = -1;
        for (int i = 0; i < list.size(); i++) {
            if (!MilliyAdminFolders.isVirtual(list.get(i))) {
                lastReal = i;
            }
        }
        if (idx >= 0 && idx < lastReal) {
            list.remove(idx);
            list.add(lastReal, f);
            org.telegram.tgnet.TLRPC.TL_messages_updateDialogFiltersOrder req = new org.telegram.tgnet.TLRPC.TL_messages_updateDialogFiltersOrder();
            int o = 0;
            for (MessagesController.DialogFilter x : list) {
                if (!MilliyAdminFolders.isVirtual(x)) {
                    x.order = o++;
                    req.order.add(x.id);
                }
            }
            MilliyAdminFolders.cleanOrder(account, req.order);
            org.telegram.messenger.MessagesStorage.getInstance(account).saveDialogFiltersOrder();
            org.telegram.tgnet.ConnectionsManager.getInstance(account).sendRequest(req, null);
        }
        notifyChanged(account);
    }

    /** Jildni faqat shu ilovada yashirish (serverda qoladi). */
    public static void hide(int account, int filterId) {
        edit(account, KEY_ALLOWED, filterId, false);
        edit(account, KEY_USER_HIDDEN, filterId, true);
        notifyChanged(account);
    }

    public static boolean isHidden(int account, int filterId) {
        MessagesController.DialogFilter f = MessagesController.getInstance(account).dialogFiltersById.get(filterId);
        return f != null && !isVisible(account, f);
    }

    public static void unhideAndNotify(int account, int filterId) {
        unhide(account, filterId);
        notifyChanged(account);
    }

    /** Milliy papka turi (0..3) yoki -1. */
    public static int milliyType(MessagesController.DialogFilter f) {
        if (f == null || f.isDefault() || !f.alwaysShow.isEmpty() || !f.neverShow.isEmpty()) {
            return -1;
        }
        int all = f.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS;
        for (int i = 0; i < FLAGS.length; i++) {
            if (all == FLAGS[i]) {
                return i;
            }
        }
        return -1;
    }

    /** Foydalanuvchi papkani shu ilovada yaratsa/tahrirlab saqlasa yoki «Yashirin jildlar»dan ochsa — u ko'rinadi. */
    public static void unhide(int account, int filterId) {
        edit(account, KEY_USER_HIDDEN, filterId, false);
        edit(account, KEY_ALLOWED, filterId, true);
    }

    /** Tablar tartibi (getDialogFilters() indekslari): foydalanuvchi belgilagan tartibda, ko'rinmaydiganlari tashlanadi. */
    public static ArrayList<Integer> tabOrder(int account, ArrayList<MessagesController.DialogFilter> filters) {
        ArrayList<Integer> order = new ArrayList<>();
        if (isStrict(account)) { // Barcha · Shaxsiy · Guruhlar · Kanallar · Botlar — doim boshida, shu tartibda
            for (int a = 0; a < filters.size(); a++) {
                if (filters.get(a).isDefault()) {
                    order.add(a);
                }
            }
            for (int t = 0; t < MilliyAdminFolders.STD_COUNT; t++) {
                for (int a = 0; a < filters.size(); a++) {
                    if (MilliyAdminFolders.stdType(filters.get(a)) == t) {
                        order.add(a);
                        break;
                    }
                }
            }
        }
        for (int a = 0; a < filters.size(); a++) {
            if (!order.contains(a) && MilliyAdminFolders.stdType(filters.get(a)) < 0 && isVisible(account, filters.get(a), filters)) {
                order.add(a);
            }
        }
        return order;
    }

    /** Tab sarlavhasi: faqat ikonka (nomsiz). */
    public static CharSequence tabTitle(int account, MessagesController.DialogFilter f, CharSequence name) {
        if (f == null || f.isDefault()) {
            return allTitle();
        }
        SpannableStringBuilder sb = new SpannableStringBuilder("\u2060");
        sb.setSpan(new IconSpan(iconFor(account, f), 0), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    /** Sozlamalardagi ro'yxat uchun: ikonka + nom. */
    public static CharSequence labelWithIcon(int account, MessagesController.DialogFilter f, CharSequence name) {
        SpannableStringBuilder sb = new SpannableStringBuilder("\u2060");
        sb.setSpan(new IconSpan(f == null || f.isDefault() ? ICON_ALL : iconFor(account, f), dp(8)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(name);
        return sb;
    }

    public static ArrayList<MessagesController.DialogFilter> hiddenFolders(int account) {
        ArrayList<MessagesController.DialogFilter> out = new ArrayList<>();
        for (MessagesController.DialogFilter f : MessagesController.getInstance(account).getDialogFilters()) {
            if (!f.isDefault() && !isVisible(account, f) && !isReplacedByStd(account, f)) {
                out.add(f);
            }
        }
        return out;
    }

    /** «Standart jildlar» yoqiq bo'lsa, serverdagi Shaxsiy/Guruhlar/Kanallar/Botlar nusxasi o'rnida virtual standart jild turadi. */
    public static boolean isReplacedByStd(int account, MessagesController.DialogFilter f) {
        if (!isStrict(account) || milliyType(f) < 0) {
            return false;
        }
        // eski versiyalar yaratgan (nomi standart) yoki shu ilovada ochilmagan nusxa; o'zi atayin yaratgani ko'rinaveradi
        return !set(account, KEY_ALLOWED).contains(String.valueOf(f.id)) || f.name != null && STD_NAMES.contains(f.name.trim().toLowerCase());
    }

    private static final Set<String> STD_NAMES = new HashSet<>(java.util.Arrays.asList(
            "shaxsiy", "şaxsiy", "шахсий", "guruhlar", "гуруҳлар", "kanallar", "каналлар", "botlar", "ботлар",
            "personal", "private", "groups", "channels", "bots"));

    /** Telegram tavsiya qilgan jild standart jildlardan biri bilan bir xilmi (Shaxsiy/Guruhlar/Kanallar/Botlar). */
    public static boolean isStdSuggestion(org.telegram.tgnet.TLRPC.TL_dialogFilterSuggested sg) {
        if (sg == null || sg.filter == null || !sg.filter.include_peers.isEmpty()) {
            return false;
        }
        org.telegram.tgnet.TLRPC.DialogFilter f = sg.filter;
        int n = (f.contacts || f.non_contacts ? 1 : 0) + (f.groups ? 1 : 0) + (f.broadcasts ? 1 : 0) + (f.bots ? 1 : 0);
        return n == 1 && !f.exclude_read && !f.exclude_muted;
    }

    /** Yashirin jildlar ro'yxati: bosilgani qayta ko'rsatiladi. */
    public static void showHiddenFolders(BaseFragment fragment, Runnable onChange) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        int account = fragment.getCurrentAccount();
        ArrayList<MessagesController.DialogFilter> list = hiddenFolders(account);
        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(fragment.getParentActivity());
        b.setTitle(LocaleController.getString(R.string.MilliyHiddenFolders));
        if (list.isEmpty()) {
            b.setMessage(LocaleController.getString(R.string.MilliyHiddenFoldersEmpty));
            b.setPositiveButton(LocaleController.getString(R.string.OK), null);
        } else {
            CharSequence[] items = new CharSequence[list.size()];
            for (int i = 0; i < list.size(); i++) {
                items[i] = list.get(i).name;
            }
            b.setItems(items, (d, w) -> {
                unhideAndNotify(account, list.get(w).id);
                if (onChange != null) {
                    onChange.run();
                }
            });
        }
        fragment.showDialog(b.create());
    }

    private static CharSequence allTitle;

    public static CharSequence allTitle() {
        if (allTitle == null) {
            SpannableStringBuilder sb = new SpannableStringBuilder("\u2060");
            sb.setSpan(new IconSpan(ICON_ALL, 0), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            allTitle = sb;
        }
        return allTitle;
    }

    /** Tab matni rangida (tanlangan/tanlanmagan holatga mos) chiziladigan ikonka. */
    public static class IconSpan extends ReplacementSpan {
        private final Drawable drawable;
        private final int gap;
        private int lastColor;

        IconSpan(int res, int gap) {
            drawable = ContextCompat.getDrawable(ApplicationLoader.applicationContext, res).mutate();
            this.gap = gap;
        }

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return dp(20) + gap;
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, @NonNull Paint paint) {
            final int color = paint.getColor();
            if (color != lastColor) {
                drawable.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
                lastColor = color;
            }
            drawable.setAlpha(paint.getAlpha());
            final int size = dp(20), cy = (top + bottom) / 2;
            drawable.setBounds((int) x, cy - size / 2, (int) x + size, cy + size / 2);
            drawable.draw(canvas);
        }
    }
    /** Eski versiyalar standart jildlarni serverda yaratardi; endi ular telefondagi virtual jild — serverga hech narsa yozilmaydi.
     *  Jildlar ro'yxati yuklangach standart jildlar bor-yo'qligini tekshiradi (masalan, akkaunt yangi ulanganda). */
    public static void ensure(BaseFragment fragment) {
        final int account = fragment.getCurrentAccount();
        final MessagesController mc = MessagesController.getInstance(account);
        if (!mc.dialogFiltersLoaded || !isStrict(account) || MilliyLogin.isBot(account)) {
            return;
        }
        for (MessagesController.DialogFilter f : mc.getDialogFilters()) {
            if (MilliyAdminFolders.stdType(f) >= 0) {
                return;
            }
        }
        MilliyAdminFolders.apply(account);
    }
}
