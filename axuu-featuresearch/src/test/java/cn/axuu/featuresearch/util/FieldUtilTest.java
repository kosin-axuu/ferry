package cn.axuu.featuresearch.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FieldUtilTest {

    @Test
    void humpToUnderline_handlesCommonAndEdgeCases() {
        assertThat(FieldUtil.humpToUnderline(null)).isNull();
        assertThat(FieldUtil.humpToUnderline("")).isEmpty();
        assertThat(FieldUtil.humpToUnderline("customerName")).isEqualTo("customer_name");
        assertThat(FieldUtil.humpToUnderline("OrderAmount")).isEqualTo("order_amount");
        assertThat(FieldUtil.humpToUnderline("userID")).isEqualTo("user_id");
        assertThat(FieldUtil.humpToUnderline("order_no")).isEqualTo("order_no");
    }

    @Test
    void underlineToHump_handlesRegexMetaCharactersSafely() {
        assertThat(FieldUtil.underlineToHump(null)).isNull();
        assertThat(FieldUtil.underlineToHump("")).isEmpty();
        assertThat(FieldUtil.underlineToHump("customer_name")).isEqualTo("customerName");
        assertThat(FieldUtil.underlineToHump("order_total_amount")).isEqualTo("orderTotalAmount");
        assertThat(FieldUtil.underlineToHump("a_[b_$c")).isEqualTo("a[b$c");
    }
}
