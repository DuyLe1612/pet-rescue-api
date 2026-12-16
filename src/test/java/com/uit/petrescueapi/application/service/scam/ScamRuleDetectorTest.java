package com.uit.petrescueapi.application.service.scam;

import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.stream.Collectors;

import static com.uit.petrescueapi.domain.valueobject.ScamSignalType.*;
import static org.assertj.core.api.Assertions.assertThat;

class ScamRuleDetectorTest {

    private final ScamRuleDetector detector = new ScamRuleDetector();

    private Set<ScamSignalType> types(String text) {
        return detector.detect(text).stream().map(ScamSignal::type).collect(Collectors.toSet());
    }

    @Test
    void whatThePetEatsIsNotWhatIsSold() {
        assertThat(types("Pass lại bé mèo 4 tháng giá 3tr5, bé ngoan, ăn hạt tốt.")).contains(PET_PRICE);
        assertThat(types("Mình bán hạt cho mèo giá 120k, còn hạn dùng lâu.")).doesNotContain(PET_PRICE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "STK 0071 0012 34567 Vietcombank, chủ tk Nguyễn Văn A",
            "ck vao stk 1903 4567 8901 23 techcombank giup em",
            "momo 0901234567 nhé mọi người",
            "Số tài khoản: 123-456-789-012 (MB)",
            "chuyen khoan qua 9704 2291 2345 6789 acb",
    })
    void bankAccount(String text) {
        assertThat(types(text)).contains(BANK_ACCOUNT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Ai thấy bé gọi giúp em 0901234567, em ở Gò Vấp",
            "Bé nặng 4kg, đã tiêm 2 mũi, sinh ngày 12.05.2025",
            "Trung tâm cần 15.000.000 tiền thuốc tháng này, chi tiết sao kê trên trang",
            "Hẻm 1234 đường 3 tháng 2, quận 10",
            "Tài khoản PawHome của mình bị lỗi, ai giúp với",
    })
    void notABankAccount(String text) {
        assertThat(types(text)).doesNotContain(BANK_ACCOUNT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Tặng bé corgi miễn phí, chỉ cần chuyển phí ship 300k là bé về",
            "tang be meo anh long ngan, coc 500k giu be nha",
            "Em ở Hà Nội, bạn ở xa thì trả tiền xe 250.000đ là em gửi bé",
            "phi van chuyen 1tr5 tu Da Nang vao",
            "Ai nhận nuôi thì đặt cọc trước, ck rồi em giữ bé",
    })
    void upfrontFee(String text) {
        assertThat(types(text)).contains(UPFRONT_FEE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Tặng bé miễn phí, ai nhận nuôi ib mình nhé",
            "Bé được ship tới nhà mới an toàn rồi mọi người ơi",
            "Shop mình miễn phí ship cho đơn hạt từ 300k",
            "Bé ăn 300g hạt mỗi ngày, tiêm phòng đầy đủ",
            "Hôm qua đi khám bé hết 200k nhưng giờ bé khỏe rồi",
    })
    void noUpfrontFee(String text) {
        assertThat(types(text)).doesNotContain(UPFRONT_FEE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Cần bán bé poodle 2 tháng, giá 3tr",
            "pass lai be meo ald 1tr2 bao khoe",
            "Nhận nuôi bé husky 2.500.000đ đã tiêm",
            "Thanh lý 2 bé chó con 800k/bé",
            "can ban be cho phoc soc gia 1 trieu",
    })
    void petPrice(String text) {
        assertThat(types(text)).contains(PET_PRICE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Gia đình mình nhận nuôi được 2 bé rồi, cảm ơn mọi người",
            "Bạn mình tìm nhà cho bé mèo 3 tháng, ai nhận nuôi ib nhé",
            "Bán bè bạn bè ơi, chia sẻ giúp bé này tìm chủ",
            "Tặng bé miễn phí cho ai thật lòng, không thu phí gì",
            "Bé 2 tháng tuổi, nặng 1.2kg, tìm nhà mới",
    })
    void noPetPrice(String text) {
        assertThat(types(text)).doesNotContain(PET_PRICE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Bé bị xe tông, cần 5 triệu viện phí. Ai ủng hộ chuyển khoản giúp em STK 0123456789 VCB",
            "xin moi nguoi ung ho vien phi cho be, stk 1903 4567 8901 tcb",
            "Ai hảo tâm giúp chi phí phẫu thuật cho bé, ck momo 0901234567",
            "Tiền viện phí đã lên 3tr, mn giúp em chuyển khoản với",
            "quyen gop chi phi dieu tri, chuyen tien qua tk 0071001234567 vcb",
    })
    void donationToPersonal(String text) {
        assertThat(types(text)).contains(DONATION_TO_PERSONAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Cảm ơn mọi người đã ủng hộ, bé đã xuất viện",
            "Viện phí của bé trung tâm tự lo, mọi người yên tâm",
            "Ủng hộ bằng cách chia sẻ bài viết này giúp bé tìm nhà",
            "Bé phẫu thuật thành công, đang hồi phục",
            "Ai muốn ủng hộ hạt cho bé thì mang tới trạm nhé",
    })
    void noDonationToPersonal(String text) {
        assertThat(types(text)).doesNotContain(DONATION_TO_PERSONAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Ai nhận bé ib zalo 0901234567 em gửi stk chuyển phí ship",
            "kb zalo de ck coc nha",
            "Inbox mình để thanh toán tiền xe",
            "Bé giá 2tr, liên hệ zalo nhé",
            "nhan tin rieng de chuyen tien giu be",
    })
    void offPlatformPayment(String text) {
        assertThat(types(text)).contains(OFF_PLATFORM_PAYMENT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Ai nhận nuôi bé ib mình nhé",
            "Zalo nhóm cứu hộ Gò Vấp: 0901234567",
            "Inbox để biết thêm thông tin về bé",
            "Mình đã kb zalo với người nhận nuôi rồi",
            "Bé đi lạc ở Q9, ai thấy nhắn tin riêng giúp em",
    })
    void noOffPlatformPayment(String text) {
        assertThat(types(text)).doesNotContain(OFF_PLATFORM_PAYMENT);
    }

    @Test
    void ordinaryPostsFireNothing() {
        assertThat(detector.detect("Phát hiện bé mèo bị thương ở chân tại hẻm 21 Xô Viết Nghệ Tĩnh, Bình Thạnh. Ai gần hỗ trợ với")).isEmpty();
        assertThat(detector.detect("Mất chó Corgi tên Lu ở Thủ Đức, ai thấy gọi 0912345678, hậu tạ")).isEmpty();
        assertThat(detector.detect("")).isEmpty();
        assertThat(detector.detect(null)).isEmpty();
    }

    @Test
    void evidenceQuotesTheAuthorsOwnWords() {
        ScamSignal fee = detector.detect("Tặng bé corgi miễn phí nha mọi người. Chỉ cần chuyển phí ship 300k là bé về với bạn").stream()
                .filter(s -> s.type() == UPFRONT_FEE).findFirst().orElseThrow();
        assertThat(fee.evidence()).contains("phí ship 300k");
        assertThat(fee.source()).isEqualTo(ScamSignal.Source.RULE);
        assertThat(fee.weight()).isEqualTo(ScamRiskScorer.weight(UPFRONT_FEE));
    }

    @Test
    void eachKindIsReportedOnce() {
        assertThat(detector.detect("cọc 500k, cọc 300k, phí ship 200k").stream().filter(s -> s.type() == UPFRONT_FEE)).hasSize(1);
    }
}
