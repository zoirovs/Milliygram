package org.telegram.milliy;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileStreamLoadOperation;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;
import org.telegram.ui.Components.VideoPlayer;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.MainTabsActivity;
import org.telegram.ui.ProfileActivity;

import java.util.ArrayList;
import java.util.Collections;

/**
 * Milliygram Reels (08.12.2026) — juda oddiy:
 * kontaktlar, kanallar va guruhlarning istoriyalari tik ekranda, yuqoriga surib keyingisi.
 * ❤️ Layk — o'sha istoriyaga Telegram'ning o'zida reaksiya (egasi ko'radi).
 * 💬 Izoh — istoriyaga javob: egasiga shaxsiy xabar bo'lib boradi, Telegram'dagidek. Kanal istoriyasiga Telegram javob
 * yozdirmaydi — u yerda faqat layk. Hech narsa o'z serverimizga yoki Firebase'ga yozilmaydi.
 */
public class MilliyReelsActivity extends BaseFragment implements MainTabsActivity.TabFragmentDelegate {

    private static final int MAX_PEERS = 60;
    private static final String HEART = "❤";

    private static class Entry {
        long dialogId;
        TL_stories.StoryItem item;
    }

    private final ArrayList<Entry> entries = new ArrayList<>();
    private final ArrayList<Entry> base = new ArrayList<>();
    private RecyclerView list;
    private LinearLayoutManager layoutManager;
    private TextView emptyView;
    private Adapter adapter;
    private VideoPlayer player;
    private int current = -1;
    private boolean loading, loaded, paused = true;
    private final boolean hasMainTabs;

    public MilliyReelsActivity(Bundle args) {
        super(args);
        hasMainTabs = args != null && args.getBoolean("hasMainTabs", false);
    }

    @Override
    public View createView(Context context) {
        actionBar.setVisibility(View.GONE);
        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Color.BLACK);

        list = new RecyclerView(context);
        layoutManager = new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false);
        list.setLayoutManager(layoutManager);
        list.setItemAnimator(null);
        new PagerSnapHelper().attachToRecyclerView(list);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    selectCurrent();
                }
            }
        });
        root.addView(list, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyView = new TextView(context);
        emptyView.setTextColor(0xB3FFFFFF);
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(32), 0, dp(32), 0);
        emptyView.setText(LocaleController.getString(R.string.MilliyReelsLoading));
        root.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        fragmentView = root;
        load();
        return fragmentView;
    }

    // ---------------- ma'lumot ----------------

    private void load() {
        if (loading) return;
        loading = true;
        final MessagesController mc = getMessagesController();
        final ArrayList<TL_stories.PeerStories> peers = new ArrayList<>();
        peers.addAll(mc.getStoriesController().getDialogListStories());
        peers.addAll(mc.getStoriesController().getHiddenList());
        final long self = getUserConfig().getClientUserId();
        final ArrayList<TL_stories.PeerStories> todo = new ArrayList<>();
        for (TL_stories.PeerStories p : peers) {
            if (p == null || p.peer == null) continue;
            long did = DialogObject.getPeerDialogId(p.peer);
            if (did == self || did < 0 && MilliyBanned.isBanned(mc.getChat(-did))) continue;
            todo.add(p);
            if (todo.size() >= MAX_PEERS) break;
        }
        if (todo.isEmpty()) {
            finishLoad(new ArrayList<>());
            return;
        }
        final ArrayList<Entry>[] perPeer = new ArrayList[todo.size()];
        final int[] pending = {todo.size()};
        for (int i = 0; i < todo.size(); i++) {
            final int index = i;
            final TL_stories.PeerStories p = todo.get(i);
            final long did = DialogObject.getPeerDialogId(p.peer);
            if (allFull(p)) {
                perPeer[index] = toEntries(did, p.stories);
                if (--pending[0] == 0) finishLoad(merge(perPeer));
                continue;
            }
            TL_stories.TL_stories_getPeerStories req = new TL_stories.TL_stories_getPeerStories();
            req.peer = mc.getInputPeer(did);
            getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (response instanceof TL_stories.TL_stories_peerStories) {
                    TL_stories.TL_stories_peerStories r = (TL_stories.TL_stories_peerStories) response;
                    mc.putUsers(r.users, false);
                    mc.putChats(r.chats, false);
                    perPeer[index] = toEntries(did, r.stories != null ? r.stories.stories : null);
                }
                if (--pending[0] == 0) finishLoad(merge(perPeer));
            }));
        }
    }

    private static boolean allFull(TL_stories.PeerStories p) {
        if (p.stories == null || p.stories.isEmpty()) return false;
        for (TL_stories.StoryItem s : p.stories) {
            if (!(s instanceof TL_stories.TL_storyItem) || s.media == null) return false;
        }
        return true;
    }

    private static ArrayList<Entry> toEntries(long did, ArrayList<TL_stories.StoryItem> stories) {
        ArrayList<Entry> out = new ArrayList<>();
        if (stories == null) return out;
        for (TL_stories.StoryItem s : stories) {
            if (!(s instanceof TL_stories.TL_storyItem) || s.media == null) continue;
            Entry e = new Entry();
            e.dialogId = did;
            e.item = s;
            out.add(e);
        }
        return out;
    }

    private static ArrayList<Entry> merge(ArrayList<Entry>[] perPeer) {
        ArrayList<Entry> out = new ArrayList<>();
        for (ArrayList<Entry> a : perPeer) {
            if (a != null) out.addAll(a);
        }
        return out;
    }

    private void finishLoad(ArrayList<Entry> result) {
        loading = false;
        loaded = true;
        base.clear();
        base.addAll(result);
        entries.clear();
        entries.addAll(result);
        current = -1;
        if (adapter != null) adapter.notifyDataSetChanged();
        if (emptyView != null) {
            emptyView.setText(LocaleController.getString(R.string.MilliyReelsEmpty));
            emptyView.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (list != null) list.post(this::selectCurrent);
    }

    /** Oxiriga yetganda — ro'yxat aralashtirilib qayta boshlanadi. */
    private void extendIfNeeded(int position) {
        // hikoya kam bo'lsa aylantirmaymiz — aks holda bitta hikoya qayta-qayta chiqadi
        if (base.size() < 5 || position < entries.size() - 2 || entries.size() > 2000) return;
        ArrayList<Entry> more = new ArrayList<>(base);
        Collections.shuffle(more);
        int start = entries.size();
        entries.addAll(more);
        adapter.notifyItemRangeInserted(start, more.size());
    }

    // ---------------- ijro ----------------

    private void selectCurrent() {
        if (list == null || entries.isEmpty()) return;
        int pos = layoutManager.findFirstCompletelyVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) pos = layoutManager.findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        if (pos == current && player != null) {
            if (!paused) player.play();
            return;
        }
        current = pos;
        extendIfNeeded(pos);
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(pos);
        if (!(holder instanceof Holder)) return;
        Holder h = (Holder) holder;
        Entry e = entries.get(pos);
        getMessagesController().getStoriesController().markStoryAsRead(e.dialogId, e.item);
        stopPlayer();
        TLRPC.Document doc = e.item.media instanceof TLRPC.TL_messageMediaDocument ? e.item.media.document : null;
        if (doc != null && !paused) {
            player = new VideoPlayer();
            player.setTextureView(h.texture);
            player.setLooping(true);
            player.setDelegate(new VideoPlayer.VideoPlayerDelegate() {
                @Override public void onStateChanged(boolean playWhenReady, int playbackState) {}
                @Override public void onError(VideoPlayer p, Exception ex) {}
                @Override public void onVideoSizeChanged(int width, int height, int unappliedRotationDegrees, float ratio) {}
                @Override public void onRenderedFirstFrame() {
                    h.texture.setAlpha(1f);
                }
                @Override public boolean onSurfaceDestroyed(SurfaceTexture surfaceTexture) {
                    return false;
                }
            });
            Uri uri = FileStreamLoadOperation.prepareUri(currentAccount, doc, e.item);
            if (uri != null) {
                player.preparePlayer(uri, "other");
                player.play();
            }
        }
    }

    private void stopPlayer() {
        if (player != null) {
            player.releasePlayer(true);
            player = null;
        }
        if (list != null) {
            for (int i = 0; i < list.getChildCount(); i++) {
                RecyclerView.ViewHolder vh = list.getChildViewHolder(list.getChildAt(i));
                if (vh instanceof Holder) ((Holder) vh).texture.setAlpha(0f);
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        paused = false;
        if (!loaded && !loading && fragmentView != null) load();
        current = -1;
        if (list != null) list.post(this::selectCurrent);
    }

    @Override
    public void onPause() {
        super.onPause();
        paused = true;
        stopPlayer();
    }

    @Override
    public void onFragmentDestroy() {
        stopPlayer();
        super.onFragmentDestroy();
    }

    @Override
    public void onParentScrollToTop() {
        // tugma qayta bosilsa — ro'yxat yangilanadi
        loaded = false;
        stopPlayer();
        if (emptyView != null) {
            emptyView.setText(LocaleController.getString(R.string.MilliyReelsLoading));
            emptyView.setVisibility(View.VISIBLE);
        }
        entries.clear();
        if (adapter != null) adapter.notifyDataSetChanged();
        load();
    }

    @Override
    public boolean canParentTabsSlide(android.view.MotionEvent ev, boolean forward) {
        return true; // gorizontal surish — boshqa bo'limga o'tish; tik surish — keyingi istoriya
    }

    // ---------------- harakatlar ----------------

    private boolean liked(TL_stories.StoryItem item) {
        return item.sent_reaction != null;
    }

    private void toggleLike(Entry e, Holder h) {
        boolean like = !liked(e.item);
        getMessagesController().getStoriesController().setStoryReaction(e.dialogId, e.item,
                like ? ReactionsLayoutInBubble.VisibleReaction.fromEmojicon(HEART) : null);
        h.bindLike(e.item);
    }

    private void comment(Entry e) {
        if (getParentActivity() == null) return;
        Context context = getParentActivity();
        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        input.setHint(LocaleController.getString(R.string.MilliyReelsCommentHint));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMaxLines(5);
        FrameLayout wrap = new FrameLayout(context);
        wrap.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 24, 6, 24, 0));
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(LocaleController.getString(R.string.MilliyReelsComment))
                .setView(wrap)
                .setPositiveButton(LocaleController.getString(R.string.Send), (d, w) -> {
                    String text = input.getText() == null ? "" : input.getText().toString().trim();
                    if (TextUtils.isEmpty(text)) return;
                    SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(text, e.dialogId);
                    params.replyToStoryItem = e.item; // istoriyaga javob — egasi shu istoriya bilan ko'radi
                    getSendMessagesHelper().sendMessage(params);
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.MilliyReelsCommentSent)).show();
                })
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create();
        showDialog(dialog);
        AndroidUtilities.runOnUIThread(() -> {
            input.requestFocus();
            AndroidUtilities.showKeyboard(input);
        }, 200);
    }

    private void openPeer(long dialogId) {
        Bundle args = new Bundle();
        if (dialogId > 0) {
            args.putLong("user_id", dialogId);
            presentFragment(new ProfileActivity(args));
        } else {
            args.putLong("chat_id", -dialogId);
            presentFragment(new ChatActivity(args));
        }
    }

    // ---------------- ro'yxat ----------------

    private class Holder extends RecyclerView.ViewHolder {
        final BackupImageView image;
        final TextureView texture;
        final BackupImageView avatar;
        final TextView name, caption, likeText;
        final ImageView likeIcon, commentIcon;
        final LinearLayout commentButton;
        LinearLayout side;
        final AvatarDrawable avatarDrawable = new AvatarDrawable();

        Holder(Context context) {
            super(new FrameLayout(context));
            FrameLayout root = (FrameLayout) itemView;
            root.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.setBackgroundColor(Color.BLACK);

            image = new BackupImageView(context);
            image.getImageReceiver().setAspectFit(true);
            root.addView(image, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            texture = new TextureView(context);
            texture.setAlpha(0f);
            root.addView(texture, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));

            View topShade = new View(context);
            topShade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x80000000, 0}));
            root.addView(topShade, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 140, Gravity.TOP));
            View bottomShade = new View(context);
            bottomShade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xA0000000, 0}));
            root.addView(bottomShade, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 260, Gravity.BOTTOM));

            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            avatar = new BackupImageView(context);
            avatar.setRoundRadius(dp(20));
            header.addView(avatar, LayoutHelper.createLinear(40, 40));
            name = new TextView(context);
            name.setTextColor(Color.WHITE);
            name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            name.setTypeface(AndroidUtilities.bold());
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            header.addView(name, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 10, 0, 0, 0));
            root.addView(header, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT, 14, 14 + AndroidUtilities.statusBarHeight / AndroidUtilities.density, 80, 0));

            int bottom = hasMainTabs ? DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS + 12 : 24;

            caption = new TextView(context);
            caption.setTextColor(Color.WHITE);
            caption.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            caption.setMaxLines(3);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            root.addView(caption, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM | Gravity.LEFT, 14, 0, 84, bottom));

            side = new LinearLayout(context);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setGravity(Gravity.CENTER_HORIZONTAL);

            LinearLayout likeButton = new LinearLayout(context);
            likeButton.setOrientation(LinearLayout.VERTICAL);
            likeButton.setGravity(Gravity.CENTER_HORIZONTAL);
            likeIcon = new ImageView(context);
            likeIcon.setScaleType(ImageView.ScaleType.CENTER);
            likeButton.addView(likeIcon, LayoutHelper.createLinear(48, 48));
            likeText = new TextView(context);
            likeText.setTextColor(Color.WHITE);
            likeText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            likeButton.addView(likeText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            side.addView(likeButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            commentButton = new LinearLayout(context);
            commentButton.setOrientation(LinearLayout.VERTICAL);
            commentButton.setGravity(Gravity.CENTER_HORIZONTAL);
            commentIcon = new ImageView(context);
            commentIcon.setScaleType(ImageView.ScaleType.CENTER);
            commentIcon.setImageResource(R.drawable.msg_msgbubble3);
            commentIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            commentButton.addView(commentIcon, LayoutHelper.createLinear(48, 48));
            TextView commentText = new TextView(context);
            commentText.setTextColor(Color.WHITE);
            commentText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            commentText.setText(LocaleController.getString(R.string.MilliyReelsComment));
            commentButton.addView(commentText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            side.addView(commentButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 18, 0, 0));

            root.addView(side, LayoutHelper.createFrame(72, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM | Gravity.RIGHT, 0, 0, 6, bottom));

            likeButton.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos >= 0 && pos < entries.size()) toggleLike(entries.get(pos), this);
            });
            commentButton.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos >= 0 && pos < entries.size()) comment(entries.get(pos));
            });
            header.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos >= 0 && pos < entries.size()) openPeer(entries.get(pos).dialogId);
            });
            root.setOnClickListener(v -> { // bosish — video to'xtaydi / davom etadi
                if (player != null) {
                    if (player.isPlaying()) player.pause();
                    else player.play();
                }
            });
        }

        /** pastki menyu + tizim navigatsiya paneli ustida turishi uchun (insets keyin keladi — har bind'da) */
        private void applyBottomInset() {
            int bottom = (hasMainTabs ? dp(DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS + 12) : dp(24)) + AndroidUtilities.navigationBarHeight;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) side.getLayoutParams();
            if (lp != null && lp.bottomMargin != bottom) {
                lp.bottomMargin = bottom;
                side.setLayoutParams(lp);
            }
            lp = (ViewGroup.MarginLayoutParams) caption.getLayoutParams();
            if (lp != null && lp.bottomMargin != bottom) {
                lp.bottomMargin = bottom;
                caption.setLayoutParams(lp);
            }
        }

        void bind(Entry e) {
            applyBottomInset();
            final MessagesController mc = getMessagesController();
            TLObject peer;
            if (e.dialogId > 0) {
                TLRPC.User u = mc.getUser(e.dialogId);
                peer = u;
                name.setText(u != null ? UserObject.getUserName(u) : "");
            } else {
                TLRPC.Chat c = mc.getChat(-e.dialogId);
                peer = c;
                name.setText(c != null ? c.title : "");
            }
            avatarDrawable.setInfo(currentAccount, peer);
            avatar.setForUserOrChat(peer, avatarDrawable);
            caption.setText(e.item.caption == null ? "" : e.item.caption);
            caption.setVisibility(TextUtils.isEmpty(e.item.caption) ? View.GONE : View.VISIBLE);
            commentButton.setVisibility(e.dialogId > 0 ? View.VISIBLE : View.GONE); // kanal/guruh istoriyasiga javob yozib bo'lmaydi
            texture.setAlpha(0f);
            TLRPC.MessageMedia media = e.item.media;
            if (media instanceof TLRPC.TL_messageMediaPhoto && media.photo != null) {
                TLRPC.PhotoSize big = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, 1280);
                TLRPC.PhotoSize small = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, 90);
                image.setImage(ImageLocation.getForPhoto(big, media.photo), null, ImageLocation.getForPhoto(small, media.photo), null, 0, e.item);
            } else if (media instanceof TLRPC.TL_messageMediaDocument && media.document != null) {
                TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(media.document.thumbs, 1280);
                image.setImage(ImageLocation.getForDocument(thumb, media.document), null, (ImageLocation) null, null, 0, e.item);
            } else {
                image.setImageDrawable(null);
            }
            bindLike(e.item);
        }

        void bindLike(TL_stories.StoryItem item) {
            boolean on = liked(item);
            likeIcon.setImageResource(on ? R.drawable.msg_reactions_filled : R.drawable.msg_reactions);
            likeIcon.setColorFilter(new PorterDuffColorFilter(on ? 0xFFFF3B5C : Color.WHITE, PorterDuff.Mode.SRC_IN));
            int count = item.views != null ? item.views.reactions_count : 0;
            likeText.setText(count > 0 ? LocaleController.formatShortNumber(count, null) : LocaleController.getString(R.string.MilliyReelsLike));
        }
    }

    private class Adapter extends RecyclerView.Adapter<Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(parent.getContext());
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            holder.bind(entries.get(position));
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }
    }
}
