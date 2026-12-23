package ir.sazehban.app.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersianExpenseVoiceParserTest {
    @Test fun separatesSpokenQuantityItemAndAmount() {
        val draft = PersianExpenseVoiceParser.parse("خرید پنج تن ماسه پنج میلیون")
        assertEquals("خرید ماسه", draft.description)
        assertEquals(5_000_000L, draft.amountRial)
        assertTrue(draft.note.contains("مقدار: 5 تن"))
        assertTrue(draft.warnings.any { it.contains("واحد پول") })
    }

    @Test fun convertsExplicitTomanToRialAndExtractsVendor() {
        val draft = PersianExpenseVoiceParser.parse("خرید پنج تن ماسه از آقای رضایی به مبلغ سه میلیون تومان")
        assertEquals("خرید ماسه", draft.description)
        assertEquals(30_000_000L, draft.amountRial)
        assertEquals("رضایی", draft.vendor)
        assertTrue(draft.note.contains("مقدار: 5 تن"))
    }

    @Test fun keepsUnknownPaymentAndEmployeeUnfilled() {
        val draft = PersianExpenseVoiceParser.parse("خرید ۵ تن ماسه ۳ میلیون")
        assertEquals(null, draft.vendor)
        assertTrue(draft.warnings.isNotEmpty())
    }
}
