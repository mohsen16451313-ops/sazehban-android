package ir.sazehban.app.ai.core

import org.junit.Assert.*
import org.junit.Test

class AssistantClarificationPlannerTest {
    @Test fun asksForMissingAmountBeforeProcessing() {
        val parsed = PersianVoiceCommandParser.parse("ثبت هزینه خرید سیمان")
        val question = AssistantClarificationPlanner.next(parsed, "پروژه الف")
        assertEquals("amount", question?.field)
    }

    @Test fun asksForCurrencyAfterAmountAndKeepsOriginalRequest() {
        val original = "ثبت هزینه خرید سیمان مبلغ 250000"
        val parsed = PersianVoiceCommandParser.parse(original)
        val question = AssistantClarificationPlanner.next(parsed, "پروژه الف")!!
        assertEquals("currency", question.field)
        val merged = AssistantClarificationPlanner.mergeAnswer(original, "تومان", question, parsed)
        val completed = PersianVoiceCommandParser.parse(merged)
        assertEquals(250000L, completed.amount)
        assertEquals(PersianVoiceCommandParser.Currency.TOMAN, completed.currency)
    }

    @Test fun asksForCounterpartyAndMergesShortAnswer() {
        val original = "ثبت پرداخت به مبلغ 250000 ریال"
        val parsed = PersianVoiceCommandParser.parse(original)
        val question = AssistantClarificationPlanner.next(parsed, "پروژه الف")!!
        assertEquals("counterparty", question.field)
        val merged = AssistantClarificationPlanner.mergeAnswer(original, "شرکت نمونه", question, parsed)
        assertTrue(PersianVoiceCommandParser.parse(merged).counterpartyHint.orEmpty().contains("شرکت"))
    }

    @Test fun doesNotAskForFieldsForAnalysisRequests() {
        val parsed = PersianVoiceCommandParser.parse("تحلیل هزینه‌های پروژه را انجام بده")
        assertEquals(PersianVoiceCommandParser.Intent.CREATE_REPORT, parsed.intent)
        assertNull(AssistantClarificationPlanner.next(parsed, "پروژه الف"))
    }

    @Test fun doesNotTreatPlainExpenseAnalysisAsExpenseRegistration() {
        val parsed = PersianVoiceCommandParser.parse("هزینه‌های پروژه را تحلیل کن")
        assertEquals(PersianVoiceCommandParser.Intent.CREATE_REPORT, parsed.intent)
        assertNull(parsed.amount)
    }
}
