package org.telegram.milliy;

import android.app.Dialog;
import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

/**
 * Hudud tanlash — ruxsat so'rovi kabi pastdan chiqadigan oyna (orqa fon xiralashadi, to'liq ekran emas):
 * viloyat → tuman → mahalla → qisqa taklif («Ruxsat berish» / «Yo'q»).
 * required=true (birinchi kirish): tanlamaguncha yopilmaydi.
 */
public class MilliyRegionSheet extends BottomSheet {

    private static final int STEP_REGION = 0, STEP_DISTRICT = 1, STEP_MAHALLA = 2, STEP_OFFER = 3;
    private static final int MAX_ROWS = 60;

    private final BaseFragment fragment;
    private final int account;
    private final boolean required;

    private final TextView titleView, pathView;
    private final ImageView backView;
    private final EditTextBoldCursor search;
    private final ScrollView scroll;
    private final LinearLayout list;

    private final JSONArray regions;
    private JSONObject region;
    private String districtCode, districtName, mahalla;
    private int step;
    private boolean fromSearch;

    /** Hudud tanlanmagan bo'lsa — majburiy oynani ochadi (2FA'dan keyin chaqiriladi). */
    public static void checkRequired(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null || fragment.isFinished || fragment.getParentLayout() == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        if (MilliyData.getDistrict(account) != null || MilliyData.applyGlobalChoice(account)) {
            return; // keyingi akkauntlar: birinchi akkauntdagi tanlov bilan, oyna ko'rsatilmaydi
        }
        if (showing) {
            return;
        }
        if (fragment.getVisibleDialog() != null) { // boshqa oyna ochiq — uni yopib yubormaslik uchun keyinroq
            AndroidUtilities.runOnUIThread(() -> checkRequired(fragment), 1500);
            return;
        }
        show(fragment, true);
    }

    private static boolean showing;

    public static void show(BaseFragment fragment, boolean required) {
        if (fragment == null || fragment.getParentActivity() == null || showing) {
            return;
        }
        MilliyRegionSheet sheet = new MilliyRegionSheet(fragment, required);
        // showDialog() o'z dismiss listener'ini qo'yadi, shuning uchun bayroq shu yerda tushiriladi.
        // Animatsiya paytida (masalan, login'dan keyin) oyna ochilmaydi va null qaytadi — qayta urinamiz.
        Dialog shown = fragment.showDialog(sheet, false, d -> {
            showing = false;
            if (required && !sheet.applied) {
                AndroidUtilities.runOnUIThread(() -> checkRequired(fragment), 800); // boshqa dialog yopib yuborgan bo'lsa — qaytadan
            }
        });
        if (shown == null) {
            if (required) {
                AndroidUtilities.runOnUIThread(() -> checkRequired(fragment), 1000);
            }
            return;
        }
        showing = true;
    }

    private boolean applied;

    private MilliyRegionSheet(BaseFragment fragment, boolean required) {
        super(fragment.getParentActivity(), true);
        this.fragment = fragment;
        this.account = fragment.getCurrentAccount();
        this.required = required;
        this.regions = MilliyData.regions();
        final Context context = fragment.getParentActivity();

        setCanDismissWithSwipe(!required);
        setCanDismissWithTouchOutside(!required);
        setApplyBottomPadding(false);
        fixNavigationBar(Theme.getColor(Theme.key_dialogBackground));

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        // Sarlavha: orqaga tugmasi + nom, ostida tanlangan yo'l (Viloyat › Tuman)
        FrameLayout header = new FrameLayout(context);
        backView = new ImageView(context);
        backView.setImageResource(R.drawable.ic_ab_back);
        backView.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_dialogTextBlack), PorterDuff.Mode.SRC_IN));
        backView.setScaleType(ImageView.ScaleType.CENTER);
        backView.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        backView.setOnClickListener(v -> goBack());
        header.addView(backView, LayoutHelper.createFrame(40, 40, Gravity.LEFT | Gravity.CENTER_VERTICAL, 10, 0, 0, 0));
        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        titleView.setSingleLine();
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleView);
        pathView = new TextView(context);
        pathView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        pathView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        pathView.setSingleLine();
        pathView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(pathView);
        header.addView(titles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 22, 0, 22, 0));
        root.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56, 0, 6, 0, 0));

        search = new EditTextBoldCursor(context);
        search.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        search.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        search.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        search.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        search.setSingleLine(true);
        search.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        search.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(12), Theme.getColor(Theme.key_windowBackgroundGray)));
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) { onSearch(e.toString()); }
        });
        root.addView(search, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 42, 16, 4, 16, 6));

        scroll = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // ro'yxat ekranning ~55% idan oshmaydi: oyna to'liq ekranga aylanmaydi
                int max = (int) (AndroidUtilities.displaySize.y * 0.55f);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        setCustomView(root);
        showRegions();
    }

    // ---------- UI yordamchilar ----------

    private void setHeader(String title, String path, boolean searchHint) {
        titleView.setText(title);
        pathView.setText(path);
        pathView.setVisibility(TextUtils.isEmpty(path) ? View.GONE : View.VISIBLE);
        backView.setVisibility(step > STEP_REGION ? View.VISIBLE : View.GONE);
        View titles = (View) titleView.getParent();
        ((FrameLayout.LayoutParams) titles.getLayoutParams()).leftMargin = AndroidUtilities.dp(step > STEP_REGION ? 58 : 22);
        titles.requestLayout();
        boolean showSearch = step == STEP_REGION || step == STEP_MAHALLA;
        search.setVisibility(showSearch ? View.VISIBLE : View.GONE);
        if (searchHint) {
            search.setHint(LocaleController.getString(step == STEP_MAHALLA ? R.string.MilliyMahallaSearch : R.string.MilliyRegionSearch));
        }
        list.removeAllViews();
        scroll.scrollTo(0, 0);
    }

    private void addRow(CharSequence text, boolean accent, View.OnClickListener click) {
        TextView row = new TextView(getContext());
        row.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        row.setTextColor(Theme.getColor(accent ? Theme.key_dialogTextBlue2 : Theme.key_dialogTextBlack));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(22), 0, AndroidUtilities.dp(22), 0);
        row.setMinHeight(AndroidUtilities.dp(48));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setText(text);
        row.setOnClickListener(click);
        list.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void addInfo(CharSequence text) {
        TextView info = new TextView(getContext());
        info.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        info.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        info.setPadding(AndroidUtilities.dp(22), AndroidUtilities.dp(10), AndroidUtilities.dp(22), AndroidUtilities.dp(10));
        info.setText(text);
        list.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void clearSearch() {
        if (search.length() > 0) {
            search.setText("");
        }
        AndroidUtilities.hideKeyboard(search);
    }

    // ---------- Bosqichlar ----------

    private void onSearch(String q) {
        if (step == STEP_REGION) {
            if (q.trim().isEmpty()) showRegionList(); else showDistrictSearch(q);
        } else if (step == STEP_MAHALLA) {
            showMahallaList(q);
        }
    }

    private void showRegions() {
        step = STEP_REGION;
        fromSearch = false;
        setHeader(LocaleController.getString(R.string.MilliyChooseRegion), null, true);
        if (search.length() > 0) {
            showDistrictSearch(search.getText().toString());
        } else {
            showRegionList();
        }
    }

    private void showRegionList() {
        list.removeAllViews();
        if (regions.length() == 0) {
            addInfo(LocaleController.getString(R.string.MilliyNetworkError));
            return;
        }
        for (int i = 0; i < regions.length(); i++) {
            JSONObject r = regions.optJSONObject(i);
            addRow(MilliyTranslit.ui(r.optString("name")), false, v -> {
                region = r;
                fromSearch = false;
                clearSearch();
                showDistricts();
            });
        }
    }

    /** Barcha viloyatlar bo'yicha tuman qidiruvi (lotin yoki kirillda yozsa ham). */
    private void showDistrictSearch(String query) {
        list.removeAllViews();
        final String q = MilliyRegionSearch.key(query);
        int found = 0;
        for (int i = 0; i < regions.length() && found < MAX_ROWS; i++) {
            JSONObject r = regions.optJSONObject(i);
            JSONArray ds = r.optJSONArray("districts");
            for (int j = 0; ds != null && j < ds.length() && found < MAX_ROWS; j++) {
                JSONObject d = ds.optJSONObject(j);
                String name = d.optString("name");
                if (q.length() > 0 && MilliyRegionSearch.key(name).contains(q)) {
                    found++;
                    addRow(MilliyTranslit.ui(name + "  ·  " + r.optString("name")), false, v -> {
                        region = r;
                        fromSearch = true;
                        pickDistrict(d);
                    });
                }
            }
        }
        if (found == 0) {
            addInfo(LocaleController.getString(R.string.MilliyRegionNotFound));
        }
    }

    private void showDistricts() {
        step = STEP_DISTRICT;
        setHeader(LocaleController.getString(R.string.MilliyChooseDistrictTitle), MilliyTranslit.ui(region.optString("name")), false);
        JSONArray ds = region.optJSONArray("districts");
        for (int i = 0; ds != null && i < ds.length(); i++) {
            JSONObject d = ds.optJSONObject(i);
            addRow(MilliyTranslit.ui(d.optString("name")), false, v -> pickDistrict(d));
        }
    }

    private void pickDistrict(JSONObject d) {
        districtCode = d.optString("code");
        districtName = region.optString("name") + ", " + d.optString("name");
        mahalla = null;
        clearSearch();
        if (MilliyData.mahallas(districtCode).length() == 0) {
            afterMahalla(); // bu tuman uchun ro'yxat yo'q — mahallasiz davom etadi
        } else {
            showMahallas();
        }
    }

    private void showMahallas() {
        step = STEP_MAHALLA;
        setHeader(LocaleController.getString(R.string.MilliyChooseMahallaTitle), MilliyTranslit.ui(districtName), true);
        showMahallaList(search.getText().toString());
    }

    private void showMahallaList(String query) {
        list.removeAllViews();
        final String q = MilliyRegionSearch.key(query);
        JSONArray ms = MilliyData.mahallas(districtCode);
        int found = 0;
        for (int i = 0; i < ms.length(); i++) {
            final String name = ms.optString(i);
            if (q.length() > 0 && !MilliyRegionSearch.key(name).contains(q)) {
                continue;
            }
            found++;
            addRow(MilliyTranslit.ui(name), false, v -> {
                mahalla = name;
                clearSearch();
                afterMahalla();
            });
        }
        if (found == 0) {
            addInfo(LocaleController.getString(R.string.MilliyRegionNotFound));
        }
        addRow(LocaleController.getString(R.string.MilliyMahallaSkip), true, v -> {
            mahalla = null;
            clearSearch();
            afterMahalla();
        });
    }

    /** Akkaunt qo'shilayotganda (yoki avval rad etgan bo'lsa) taklif; Sozlamalardan o'zgartirganda darhol saqlanadi. */
    private void afterMahalla() {
        if (required) {
            apply(true); // birinchi kirish: hudud majburiy, hudud kanallariga fonda qo'shiladi
        } else if (MilliyData.isJoinDeclined(account)) {
            showOffer();
        } else {
            apply(true);
        }
    }

    private void showOffer() {
        step = STEP_OFFER;
        String place = MilliyTranslit.ui(districtName) + (mahalla != null ? ", " + MilliyTranslit.ui(mahalla) : "");
        setHeader(LocaleController.getString(R.string.MilliyRegionOfferTitle), place, false);

        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(AndroidUtilities.dp(22), AndroidUtilities.dp(12), AndroidUtilities.dp(22), AndroidUtilities.dp(4));

        FrameLayout circle = new FrameLayout(getContext());
        circle.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(36), Theme.multAlpha(Theme.getColor(Theme.key_featuredStickers_addButton), 0.12f)));
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(R.drawable.msg_channel);
        icon.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_featuredStickers_addButton), PorterDuff.Mode.SRC_IN));
        circle.addView(icon, LayoutHelper.createFrame(36, 36, Gravity.CENTER));
        box.addView(circle, LayoutHelper.createLinear(72, 72, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 16));

        TextView desc = new TextView(getContext());
        desc.setText(LocaleController.getString(R.string.MilliyRegionOfferText));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        desc.setLineSpacing(AndroidUtilities.dp(2), 1.0f);
        desc.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        desc.setGravity(Gravity.CENTER);
        box.addView(desc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 22));

        // Asosiy tugma — katta va rangli; «Yo'q» — kichik oddiy matn
        TextView yes = new TextView(getContext());
        yes.setText(LocaleController.getString(R.string.MilliyRegionOfferYes));
        yes.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        yes.setTypeface(AndroidUtilities.bold());
        yes.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
        yes.setGravity(Gravity.CENTER);
        yes.setBackground(Theme.AdaptiveRipple.filledRectByKey(Theme.key_featuredStickers_addButton, 10));
        yes.setOnClickListener(v -> apply(true));
        box.addView(yes, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50, 0, 0, 0, 6));

        TextView no = new TextView(getContext());
        no.setText(LocaleController.getString(R.string.MilliyRegionOfferNo));
        no.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        no.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        no.setGravity(Gravity.CENTER);
        no.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16), 0);
        no.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ROUNDRECT_6DP));
        no.setOnClickListener(v -> apply(false));
        box.addView(no, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, Gravity.CENTER_HORIZONTAL));

        list.addView(box, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void apply(boolean join) {
        applied = true;
        if (required && !MilliyData.hasGlobalChoice()) {
            MilliyData.saveGlobalChoice(districtCode, districtName, mahalla, join); // birinchi akkaunt: keyingilar uchun ham
        }
        MilliyData.setMahalla(account, mahalla);
        MilliyData.setDistrict(account, districtCode, districtName);
        MilliyData.setJoinDeclined(account, !join);
        if (join) {
            MilliyData.joinDistrictChannels(account);
        }
        MilliyStats.pingNow(account);
        dismiss();
        if (fragment.getParentActivity() != null) {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check,
                    LocaleController.getString(join ? R.string.MilliyRegionSaved : R.string.MilliyRegionSavedOnly)).show();
        }
    }

    private void goBack() {
        if (step == STEP_OFFER) {
            if (MilliyData.mahallas(districtCode).length() > 0) showMahallas(); else backFromMahalla();
        } else if (step == STEP_MAHALLA) {
            clearSearch();
            backFromMahalla();
        } else if (step == STEP_DISTRICT) {
            showRegions();
        }
    }

    private void backFromMahalla() {
        if (fromSearch) {
            showRegions();
        } else {
            showDistricts();
        }
    }

    @Override
    public void onBackPressed() {
        if (step > STEP_REGION) {
            goBack();
        } else if (!required) {
            super.onBackPressed();
        }
    }
}
