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
        assertEquals("هتل", result.projectHint)
        assertEquals("عسگری", result.counterpartyHint)
    }

    @Test fun doesNotGuessMissingCurrency() {
        val result = PersianVoiceCommandParser.parse("ثبت هزینه خرید میلگرد مبلغ 250000")
        assertEquals(250000L, result.amount)
        assertEquals(null, result.currency)
        assertTrue(result.missingRequired.contains("واحد پول (ریال/تومان/ارز)"))
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test fun recognizesPaymentDraftSeparatelyFromExpense() {
        val result = PersianVoiceCommandParser.parse("ثبت پرداخت به آقای رضایی به مبلغ ۲۵۰۰۰۰ ریال")
        assertEquals(PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT, result.intent)
        assertEquals(250000L, result.amount)
        assertEquals(PersianVoiceCommandParser.Currency.IRR, result.currency)
        assertEquals("رضایی", result.counterpartyHint)
    }

    @Test fun paymentDraftDoesNotGuessCurrency() {
        val result = PersianVoiceCommandParser.parse("پرداخت به رضایی مبلغ 250000")
        assertEquals(PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT, result.intent)
        assertTrue(result.missingRequired.contains("واحد پول (ریال/تومان/ارز)"))
    }

    @Test fun recognizesPurchaseInvoiceIntakeSeparately() {
        val result = PersianVoiceCommandParser.parse("فاکتور خرید سیمان را ثبت کن")
        assertEquals(PersianVoiceCommandParser.Intent.REGISTER_PURCHASE_INVOICE_DRAFT, result.intent)
    }

    @Test fun recognizesBankReceiptDraftAndPersianNames() {
        val result = PersianVoiceCommandParser.parse("فیش بانکی از آقای رضایی به مبلغ ۱۲۵۰۰۰ ریال")
        assertEquals(PersianVoiceCommandParser.Intent.REGISTER_BANK_RECEIPT_DRAFT, result.intent)
        assertEquals(125000L, result.amount)
        assertEquals(PersianVoiceCommandParser.Currency.IRR, result.currency)
    }

    @Test fun removesBidiControlsAndNormalizesArabicLetters() {
        val result = PersianVoiceCommandParser.parse("ثبت هزینه كاشی ١٢٣٬٤٥٦\u200f ریال")
        assertEquals(123456L, result.amount)
        assertEquals("ثبت هزینه کاشی 123,456 ریال", result.normalizedText)
    }

    @Test fun normalizesArabicAndPersianDigits() {
        val result = PersianVoiceCommandParser.parse("ثبت هزینه ١٢٣٬٤٥٦ ریال")
        assertEquals(123456L, result.amount)
    }
}
