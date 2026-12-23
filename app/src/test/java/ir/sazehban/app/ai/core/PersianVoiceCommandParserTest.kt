package ir.sazehban.app.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersianVoiceCommandParserTest {
    @Test fun parsesPersianDigitsAndTomanWithoutConvertingCurrency() {
        val result = PersianVoiceCommandParser.parse("برای پروژه هتل، خرید سیمان از آقای عسگری به مبلغ ۳ میلیون تومان ثبت کن")
        assertEquals(PersianVoiceCommandParser.Intent.CREATE_EXPENSE_DRAFT, result.intent)
        assertEquals(3_000_000L, result.amount)
        assertEquals(PersianVoiceCommandParser.Currency.TOMAN, result.currency)
        assertEquals("خرید سیمان", result.descriptionHint)
    }

    @Test fun doesNotGuessMissingCurrency() {
        val result = PersianVoiceCommandParser.parse("ثبت هزینه خرید میلگرد مبلغ 250000")
        assertEquals(250000L, result.amount)
        assertEquals(null, result.currency)
        assertTrue(result.missingRequired.contains("واحد پول (ریال/تومان/ارز)"))
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test fun recognizesBankReceiptDraftAndPersianNames() {
        val result = PersianVoiceCommandParser.parse("فیش بانکی از آقای رضایی به مبلغ ۱۲۵۰۰۰ ریال")
        assertEquals(PersianVoiceCommandParser.Intent.REGISTER_BANK_RECEIPT_DRAFT, result.intent)
        assertEquals(125000L, result.amount)
        assertEquals(PersianVoiceCommandParser.Currency.IRR, result.currency)
    }

    @Test fun normalizesArabicAndPersianDigits() {
        val result = PersianVoiceCommandParser.parse("ثبت هزینه ١٢٣٬٤٥٦ ریال")
        assertEquals(123456L, result.amount)
    }
}
