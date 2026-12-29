package ir.sazehban.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalConversationResponderTest {
    @Test fun repeatedGreetingIsHandledAsAConversationTurn() {
        val first = LocalConversationResponder.reply("سلام خوبی")
        val second = LocalConversationResponder.reply("سلام خوبی")
        assertNotNull(first)
        assertEquals(first, second)
        assertTrue(first!!.contains("هر چیزی لازم داری"))
        assertTrue(first.contains("طبیعی و راحت بنویس"))
        assertTrue(!first.contains("پروژه، هزینه‌ها، قراردادها"))
    }

    @Test fun normalizesPersianPunctuationAndArabicLetters() {
        assertNotNull(LocalConversationResponder.reply("سلام، خوبی؟"))
        assertNotNull(LocalConversationResponder.reply("مَرْسی"))
        assertNotNull(LocalConversationResponder.reply("سلام كجایی"))
    }

    @Test fun doesNotClaimToAnswerUnsupportedGeneralQuestions() {
        assertNull(LocalConversationResponder.reply("قیمت امروز فولاد چقدر است؟"))
        assertNull(LocalConversationResponder.reply("پروژه من چقدر هزینه دارد؟"))
    }

    @Test fun recognizesColloquialWhatIsNewGreeting() {
        assertNotNull(LocalConversationResponder.reply("چه خبرا"))
        assertTrue(LocalConversationResponder.reply("چه خبرها؟")!!.contains("آماده‌ام درخواستت را بررسی کنم"))
    }

    @Test fun respondsToCapabilityQuestion() {
        val reply = LocalConversationResponder.reply("چه کارهایی می‌تونی انجام بدی؟")!!
        assertTrue(reply.contains("زبان طبیعی"))
        assertTrue(reply.contains("وانمود نمی‌کنم"))
    }

    @Test fun startsAnExplicitGettingToKnowConversation() {
        val reply = LocalConversationResponder.reply("می‌خوام من رو بشناسی ابتدا")
        assertNotNull(reply)
        assertTrue(reply!!.contains("چه نقشی داری"))
        assertTrue(reply.contains("اطلاعات خصوصی"))
    }

    @Test fun recognizesColloquialPersianGettingToKnowRequests() {
        val withWant = LocalConversationResponder.reply("می‌خوام من رو بشناسی ابتدا")
        val imperative = LocalConversationResponder.reply("من رو ابتدا بشناس")
        assertNotNull(withWant)
        assertNotNull(imperative)
        assertTrue(withWant!!.contains("چه نقشی داری"))
        assertTrue(imperative!!.contains("اطلاعات خصوصی"))
    }

    @Test fun onboardingContinuesAcrossThreeUserTurns() {
        val start = LocalConversationResponder.reply("من رو ابتدا بشناس")
        val role = LocalConversationResponder.reply(
            "مدیر پروژه هستم",
            listOf("ASSISTANT" to start!!)
        )
        assertTrue(role!!.contains("چه نوع پروژه‌هایی"))
        val projects = LocalConversationResponder.reply(
            "پروژه‌های مسکونی و تجاری",
            listOf("ASSISTANT" to start, "USER" to "مدیر پروژه هستم", "ASSISTANT" to role)
        )
        assertTrue(projects!!.contains("انتظار داری"))
        val goals = LocalConversationResponder.reply(
            "برنامه‌ریزی و کنترل هزینه",
            listOf("ASSISTANT" to start, "USER" to "مدیر پروژه هستم", "ASSISTANT" to role,
                "USER" to "پروژه‌های مسکونی و تجاری", "ASSISTANT" to projects)
        )
        assertTrue(goals!!.contains("پروفایل دائمی"))
    }

    @Test fun explainsCurrentKnowledgeWithoutPretendingToKnowTheUser() {
        val reply = LocalConversationResponder.reply("تو منو می‌شناسی؟")
        assertNotNull(reply)
        assertTrue(reply!!.contains("حدس"))
    }
}
