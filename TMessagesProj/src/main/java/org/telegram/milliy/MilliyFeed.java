package org.telegram.milliy;

import android.util.SparseArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_feed;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Milliygram (08.12.2026): Yangiliklar → «Obunalarim» Premium'siz.
 * Telegram'da tasma (feed.getFeed) faqat Premium'ga. Premium bo'lmasa, NewsActivity so'rovi shu yerga keladi va
 * javob telefonning o'zida, obuna bo'lingan kanallarning postlaridan yig'iladi (messages.getHistory), xuddi serverdagi
 * TL_feedMessages ko'rinishida — NewsActivity ko'rinishi o'zgarmaydi.
 *
 * Tartib: barcha kanallar postlari sana bo'yicha (eng yangisi tepada). Har kanalning faqat kerakli qismi yuklanadi:
 * bir kanalning yuklanmagan postlari tasmadagi navbatdagi postdan yangiroq bo'lishi mumkin bo'lsa — o'sha kanal yuklanadi.
 */
public class MilliyFeed {

    private static final int HISTORY_LIMIT = 20;
    private static final int PARALLEL = 8;
    private static final int MAX_ROUNDS = 8; // bitta sahifa uchun yuklash bosqichlari chegarasi

    /** Premium bo'lmasa — tasma telefonda yig'iladi va «Siz uchun» ko'rsatilmaydi. */
    public static boolean local(int account) {
        return !UserConfig.getInstance(account).isPremium();
    }

    private static class Channel {
        long chatId;
        int lastDate; // dialogdagi oxirgi post sanasi (yuklanmaganlar uchun yuqori chegara)
        final ArrayList<TLRPC.Message> msgs = new ArrayList<>(); // yangidan eskiga
        final HashSet<Integer> ids = new HashSet<>();
        boolean exhausted;
        boolean loading;

        int unloadedBound() {
            if (exhausted) return -1;
            return msgs.isEmpty() ? lastDate : msgs.get(msgs.size() - 1).date;
        }
    }

    private static final SparseArray<HashMap<Long, Channel>> states = new SparseArray<>();

    /**
     * NewsActivity'dan: feed.getFeed o'rniga. Javob (TL_feedMessages) UI oqimida delegate'ga beriladi.
     * @return so'rov raqami (bekor qilinmaydi — 0)
     */
    public static int send(int account, TLObject request, RequestDelegate delegate) {
        if (!(request instanceof TL_feed.TL_feed_getFeed)) {
            return ConnectionsManager.getInstance(account).sendRequest(request, delegate);
        }
        final TL_feed.TL_feed_getFeed req = (TL_feed.TL_feed_getFeed) request;
        final int limit = req.limit > 0 ? req.limit : 20;
        final boolean refresh = req.offset_position == null;
        HashMap<Long, Channel> channels = states.get(account);
        if (channels == null || refresh) {
            channels = collect(account, channels);
            states.put(account, channels);
        }
        final HashMap<Long, Channel> chs = channels;
        final TL_feed.FeedPosition offset = req.offset_position;
        AndroidUtilities.runOnUIThread(() -> page(account, chs, offset, limit, 0, delegate));
        return 0;
    }

    /** Obuna bo'lingan kanallar (guruh emas). Avvalgi yuklanganlar saqlanadi, yangi postlar qayta yuklanadi. */
    private static HashMap<Long, Channel> collect(int account, HashMap<Long, Channel> old) {
        final MessagesController mc = MessagesController.getInstance(account);
        final HashMap<Long, Channel> out = new HashMap<>();
        for (TLRPC.Dialog d : new ArrayList<>(mc.getAllDialogs())) {
            if (!DialogObject.isChatDialog(d.id)) continue;
            TLRPC.Chat chat = mc.getChat(-d.id);
            if (chat == null || !ChatObject.isChannelAndNotMegaGroup(chat) || ChatObject.isNotInChat(chat) || MilliyBanned.isBanned(chat)) continue;
            Channel ch = new Channel();
            ch.chatId = chat.id;
            ch.lastDate = d.last_message_date;
            ArrayList<MessageObject> tops = mc.dialogMessage.get(d.id);
            MessageObject top = tops != null && !tops.isEmpty() ? tops.get(0) : null;
            if (top != null && top.messageOwner != null && !(top.messageOwner instanceof TLRPC.TL_messageService) && top.getId() > 0) {
                Channel prev = old != null ? old.get(chat.id) : null;
                if (prev != null && !prev.msgs.isEmpty() && prev.msgs.get(0).id == top.getId()) {
                    // yangi post yo'q — yuklanganlari qoladi
                    ch.msgs.addAll(prev.msgs);
                    ch.ids.addAll(prev.ids);
                    ch.exhausted = prev.exhausted;
                } else {
                    // yangi post bor: tepasi ma'lum, qolganini qaytadan yuklaymiz (sahifa siljimasin)
                    ch.lastDate = Math.max(ch.lastDate, top.messageOwner.date);
                }
            }
            out.put(ch.chatId, ch);
        }
        return out;
    }

    private static boolean below(TLRPC.Message m, TL_feed.FeedPosition p) {
        if (p == null) return true;
        if (m.date != p.date) return m.date < p.date;
        long peer = p.peer != null ? p.peer.channel_id : 0;
        long chatId = m.peer_id != null ? m.peer_id.channel_id : 0;
        if (chatId != peer) return chatId < peer;
        return m.id < p.id;
    }

    private static int compare(TLRPC.Message a, TLRPC.Message b) { // yangidan eskiga
        if (a.date != b.date) return Integer.compare(b.date, a.date);
        long ca = a.peer_id != null ? a.peer_id.channel_id : 0, cb = b.peer_id != null ? b.peer_id.channel_id : 0;
        if (ca != cb) return Long.compare(cb, ca);
        return Integer.compare(b.id, a.id);
    }

    private static void page(int account, HashMap<Long, Channel> chs, TL_feed.FeedPosition offset, int limit, int round, RequestDelegate delegate) {
        final ArrayList<TLRPC.Message> loaded = new ArrayList<>();
        for (Channel ch : chs.values()) {
            for (TLRPC.Message m : ch.msgs) {
                if (below(m, offset)) loaded.add(m);
            }
        }
        Collections.sort(loaded, MilliyFeed::compare);
        final ArrayList<Channel> need = new ArrayList<>();
        final int take = Math.min(limit, loaded.size());
        // navbatdagi `take` ta post orasiga yuklanmagan post tushishi mumkin bo'lgan kanallar
        final int edge = take < limit ? -1 : loaded.get(take - 1).date;
        for (Channel ch : chs.values()) {
            int b = ch.unloadedBound();
            if (b > 0 && b >= edge && !ch.loading) need.add(ch);
        }
        if (!need.isEmpty() && round < MAX_ROUNDS) {
            Collections.sort(need, (x, y) -> Integer.compare(y.unloadedBound(), x.unloadedBound()));
            final int n = Math.min(PARALLEL, need.size());
            final int[] pending = {n};
            for (int i = 0; i < n; i++) {
                load(account, need.get(i), () -> {
                    if (--pending[0] == 0) {
                        page(account, chs, offset, limit, round + 1, delegate);
                    }
                });
            }
            return;
        }
        final TL_feed.TL_feedMessages res = new TL_feed.TL_feedMessages();
        final MessagesController mc = MessagesController.getInstance(account);
        final HashSet<Long> chatIds = new HashSet<>();
        for (int i = 0; i < take; i++) {
            TLRPC.Message m = loaded.get(i);
            res.messages.add(m);
            if (m.peer_id != null && chatIds.add(m.peer_id.channel_id)) {
                TLRPC.Chat c = mc.getChat(m.peer_id.channel_id);
                if (c != null) res.chats.add(c);
            }
        }
        // albom bo'lagi sahifa chegarasida qolib ketmasin
        if (take > 0) {
            TLRPC.Message last = loaded.get(take - 1);
            for (int i = take; i < loaded.size() && last.grouped_id != 0; i++) {
                TLRPC.Message m = loaded.get(i);
                if (m.grouped_id != last.grouped_id) break;
                res.messages.add(m);
                last = m;
            }
            last = res.messages.get(res.messages.size() - 1);
            res.min_position = new TL_feed.FeedPosition();
            res.min_position.date = last.date;
            res.min_position.peer = last.peer_id;
            res.min_position.id = last.id;
        }
        delegate.run(res, null);
    }

    private static void load(int account, Channel ch, Runnable done) {
        final MessagesController mc = MessagesController.getInstance(account);
        final TLRPC.Chat chat = mc.getChat(ch.chatId);
        if (chat == null) {
            ch.exhausted = true;
            done.run();
            return;
        }
        ch.loading = true;
        TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
        req.peer = MessagesController.getInputPeer(chat);
        req.offset_id = ch.msgs.isEmpty() ? 0 : ch.msgs.get(ch.msgs.size() - 1).id;
        req.limit = HISTORY_LIMIT;
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            ch.loading = false;
            if (response instanceof TLRPC.messages_Messages) {
                TLRPC.messages_Messages r = (TLRPC.messages_Messages) response;
                mc.putUsers(r.users, false);
                mc.putChats(r.chats, false);
                int added = 0;
                for (TLRPC.Message m : r.messages) {
                    if (m instanceof TLRPC.TL_messageService || m instanceof TLRPC.TL_messageEmpty || !ch.ids.add(m.id)) continue;
                    ch.msgs.add(m);
                    added++;
                }
                Collections.sort(ch.msgs, (a, b) -> Integer.compare(b.id, a.id));
                if (r.messages.size() < HISTORY_LIMIT || added == 0 && r.messages.isEmpty()) {
                    ch.exhausted = true;
                }
                if (added == 0 && !r.messages.isEmpty()) {
                    // faqat xizmat xabarlari keldi: keyingi safar ulardan pastdan davom etadi
                    TLRPC.Message oldest = r.messages.get(r.messages.size() - 1);
                    if (ch.msgs.isEmpty() || oldest.id >= ch.msgs.get(ch.msgs.size() - 1).id) {
                        ch.exhausted = true;
                    }
                }
            } else {
                ch.exhausted = true; // xato (kanal yopilgan va h.k.) — tasmani to'xtatmaymiz
            }
            done.run();
        }));
    }
}
