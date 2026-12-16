package com.uit.petrescueapi.application.service.scam;

import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Layer 1 of scam detection: rules over the post text, folded so "chuyển khoản", "chuyen khoan"
 * and "ck" read the same. A rule fires on a pair of things close together (a fee word and an
 * amount, a bank name and an account number), never on one word alone, so ordinary posts that
 * mention money or a phone number do not fire. Each kind is reported once, quoting the author.
 */
@Component
public class ScamRuleDetector {

    /** How far apart (characters) the two halves of a pair may be. */
    static final int NEAR = 60;
    static final int FAR = 120;

    private static Pattern words(String alternatives) {
        return Pattern.compile("(?<![a-z0-9])(?:" + alternatives + ")(?![a-z0-9])");
    }

    /** 300k, 1tr5, 2 trieu, 500.000d, 500,000 vnd, 1.500.000 */
    static final Pattern MONEY = Pattern.compile(
            "(?<![a-z0-9.,])(?:"
                    + "\\d+\\s*tr\\s*\\d+"
                    + "|\\d+(?:[.,]\\d+)?\\s*(?:k|nghin|ngan|tr|trieu|cu|lit|d|dong|vnd)"
                    + "|\\d{1,3}(?:[.,]\\d{3})+"
                    + ")(?![a-z0-9])");

    /** 8 to 19 digits, with at most one space, dot or dash between digits. Phone numbers too. */
    static final Pattern ACCOUNT_NUMBER = Pattern.compile("(?<![\\d])\\d(?:[ .-]?\\d){7,18}(?![\\d])");

    static final Pattern BANK = words(String.join("|",
            "stk", "so tai khoan", "so tk", "tai khoan", "tk", "ngan hang", "chuyen khoan", "ck",
            "vcb", "vietcombank", "techcombank", "tcb", "mbbank", "mb bank", "mb", "acb", "bidv", "agribank",
            "vietinbank", "vtb", "vpbank", "tpbank", "sacombank", "shb", "ocb", "vib", "hdbank", "msb", "seabank",
            "momo", "zalopay", "zalo pay", "viettelpay", "viettel pay", "viettel money", "shopeepay"));

    static final Pattern PAYMENT = words(String.join("|",
            "chuyen khoan", "ck", "stk", "so tk", "so tai khoan", "chuyen tien", "gui tien", "nap tien", "thanh toan",
            "banking", "dong tien", "tra tien", "bank", "momo"));

    static final Pattern FEE = words(String.join("|",
            "dat coc", "tien coc", "coc", "phi ship", "tien ship", "ship", "phi van chuyen", "tien van chuyen",
            "phi giao", "phi giu", "tien giu", "phi nhan nuoi", "phi ho so", "le phi", "phi chuyen", "phi xe",
            "tien xe", "phi bao hiem", "phi dang ky",
            // paying before the pet is handed over, whatever the fee is called
            "gui truoc", "chuyen truoc", "ck truoc", "dong truoc", "tra truoc", "thanh toan truoc"));

    // folded, "bán" is also "bạn"/"bàn" and "giá" is also the "gia" of "gia đình": only phrases
    static final Pattern SALE = words(String.join("|",
            "can ban", "ban lai", "ban gia", "dang ban", "ban be", "pass", "pass lai", "thanh ly",
            "gia(?!\\s*dinh)", "gia ban", "gia re", "bao nhieu tien", "nhuong", "nhuong lai"));

    static final Pattern ADOPTION = words(String.join("|",
            "nhan nuoi", "tang", "cho lai", "tim nha", "tim chu", "can nha moi", "cho di", "nuoi giup", "ruoc", "nhan be"));

    /** A price near one of these is for a thing or a service, not for a pet. */
    static final Pattern ITEM = words(String.join("|",
            // not "tiêm", "bao" or "tạm": sellers write "đã tiêm", "bao khỏe", "nhà tạm" next to a pet's price
            // "ăn hạt" describes the pet; "bán hạt" (also "... an hat" when folded) sells food
            "chuong", "tui", "balo", "long van chuyen", "(?<!(?<![a-z])an )hat", "bao hat", "pate", "cat ve sinh", "ao", "vong co",
            "do choi", "dich vu", "cat tia", "spa", "goi kham", "kham", "xet nghiem", "phong kham", "shop"));

    static final Pattern DONATION = words(String.join("|",
            "ung ho", "quyen gop", "donate", "giup chi phi", "vien phi", "tien vien phi", "chi phi dieu tri",
            "chi phi chua", "tien thuoc", "phau thuat", "tu thien", "hao tam", "manh thuong quan",
            "chua benh", "tien chua", "dong gop", "giup duoc", "phu em", "phu minh"));

    static final Pattern OFF_PLATFORM = words(String.join("|",
            "zalo", "ib", "inbox", "ibx", "nhan tin rieng", "nt rieng", "kb", "ket ban", "messenger", "mess",
            "telegram", "tele"));

    /** Things a free post says that make a nearby amount harmless ("miễn phí", "không thu phí"). */
    static final Pattern FREE = words(String.join("|", "mien phi", "free", "khong thu phi", "khong mat phi", "0d", "0 dong"));

    public List<ScamSignal> detect(String text) {
        FoldedText t = FoldedText.of(text);
        List<ScamSignal> signals = new ArrayList<>();

        List<int[]> money = spans(MONEY, t.folded);
        // an amount such as 15.000.000 is not an account number
        List<int[]> numbers = spans(ACCOUNT_NUMBER, t.folded).stream()
                .filter(n -> money.stream().noneMatch(m -> m[0] <= n[0] && m[1] >= n[1]))
                .toList();
        List<int[]> bank = spans(BANK, t.folded);
        List<int[]> payment = spans(PAYMENT, t.folded);
        List<int[]> fee = spans(FEE, t.folded);

        int[] account = near(numbers, bank, 40);
        if (account != null) {
            signals.add(signal(ScamSignalType.BANK_ACCOUNT, t, account));
        }

        Predicate<int[]> notFree = span -> !freeNearby(t, span);
        int[] upfront = near(fee, money, NEAR, notFree);
        if (upfront == null) upfront = near(fee, payment, NEAR, notFree);
        if (upfront != null) {
            signals.add(signal(ScamSignalType.UPFRONT_FEE, t, upfront));
        }

        // a sale word and an amount; or an adoption word and an amount that is not a fee. Not the price of
        // a cage, a bag of food or a vet visit.
        List<int[]> items = spans(ITEM, t.folded);
        Predicate<int[]> forAPet = span -> near(List.of(span), items, 15) == null;
        int[] price = near(spans(SALE, t.folded), money, 40, forAPet);
        if (price == null) {
            price = near(spans(ADOPTION, t.folded), money, NEAR,
                    span -> forAPet.test(span) && near(List.of(span), fee, 20) == null && !freeNearby(t, span));
        }
        if (price != null) {
            signals.add(signal(ScamSignalType.PET_PRICE, t, price));
        }

        List<int[]> moneyTarget = new ArrayList<>(payment);
        if (account != null) moneyTarget.add(account);
        int[] donation = near(spans(DONATION, t.folded), moneyTarget, FAR);
        if (donation != null && (account != null || near(List.of(donation), money, FAR) != null)) {
            signals.add(signal(ScamSignalType.DONATION_TO_PERSONAL, t, donation));
        }

        List<int[]> moneyTalk = new ArrayList<>(payment);
        moneyTalk.addAll(money);
        moneyTalk.addAll(fee);
        int[] offPlatform = near(spans(OFF_PLATFORM, t.folded), moneyTalk, 80);
        if (offPlatform != null) {
            signals.add(signal(ScamSignalType.OFF_PLATFORM_PAYMENT, t, offPlatform));
        }
        return signals;
    }

    private static ScamSignal signal(ScamSignalType type, FoldedText t, int[] span) {
        return new ScamSignal(type, ScamSignal.Source.RULE, ScamRiskScorer.weight(type), t.quote(span[0], span[1]));
    }

    /**
     * "miễn phí ship" or "không thu phí" right at the match clears it; "miễn phí, chỉ cần cọc 500k"
     * does not, because the free word is not where the fee is.
     */
    private static boolean freeNearby(FoldedText t, int[] span) {
        Matcher m = FREE.matcher(t.folded);
        while (m.find()) {
            if (m.end() >= span[0] - 3 && m.start() <= span[1]) {
                return true;
            }
        }
        return false;
    }

    private static List<int[]> spans(Pattern p, String s) {
        List<int[]> out = new ArrayList<>();
        Matcher m = p.matcher(s);
        while (m.find()) out.add(new int[]{m.start(), m.end()});
        return out;
    }

    /** The first pair (one from each list) at most {@code window} characters apart, as one span. */
    private static int[] near(List<int[]> a, List<int[]> b, int window) {
        return near(a, b, window, span -> true);
    }

    /** The first such pair whose span passes {@code accept} (a fee next to "miễn phí" is skipped, not final). */
    private static int[] near(List<int[]> a, List<int[]> b, int window, Predicate<int[]> accept) {
        for (int[] x : a) {
            for (int[] y : b) {
                int gap = Math.max(x[0], y[0]) - Math.min(x[1], y[1]);
                if (gap <= window && !(x[0] == y[0] && x[1] == y[1])) {
                    int[] span = {Math.min(x[0], y[0]), Math.max(x[1], y[1])};
                    if (accept.test(span)) {
                        return span;
                    }
                }
            }
        }
        return null;
    }
}
