package org.telegram.milliy;

/** Hudud va mahalla qidiruvi uchun kalit. */
final class MilliyRegionSearch {

    private MilliyRegionSearch() {
    }

    /**
     * Xalq yozishidagi farqlarga chidamli kalit. Kirill → lotin, tutuq belgilari olib tashlanadi,
     * u/o, a/o, x/h, ye/e farqlanmaydi: «Kukdala», «Kokdala», «Кўкдала» → Koʻkdala; «Xazorasp» → Hazorasp.
     */
    static String key(String s) {
        String t = s.trim().toLowerCase();
        if (MilliyTranslit.isMostlyCyrillic(t)) {
            t = MilliyTranslit.toLatin(t).toLowerCase();
        }
        t = t.replace("ö", "o").replace("ğ", "g").replace("ş", "sh").replace("ç", "ch");
        t = t.replaceAll("['ʻʼ‘’`´]", "").replace("ye", "e").replace('x', 'h').replace('u', 'o').replace('a', 'o');
        return t.replace(" tumani", "").replace(" shahri", "").replace(" sh.", "").replace(" mfy", "");
    }
}
