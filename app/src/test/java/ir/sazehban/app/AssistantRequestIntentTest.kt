package ir.sazehban.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantRequestIntentTest {
    @Test fun recognizesImageCreationAcrossWordOrder() {
        assertEquals(AssistantRequestIntent.Type.IMAGE, AssistantRequestIntent.detect("لطفاً یک عکس از تخت جمشید برایم بساز"))
        assertEquals(AssistantRequestIntent.Type.IMAGE, AssistantRequestIntent.detect("تصویر یک اتاق هتل طراحی کن"))
    }

    @Test fun recognizesVideoAndAnimationCreation() {
        assertEquals(AssistantRequestIntent.Type.VIDEO, AssistantRequestIntent.detect("برایم یک انیمیشن کوتاه بساز"))
        assertEquals(AssistantRequestIntent.Type.VIDEO, AssistantRequestIntent.detect("یک ویدیو از این ایده تولید کن"))
    }

    @Test fun doesNotRouteExplanatoryQuestionsToGenerators() {
        assertEquals(AssistantRequestIntent.Type.CHAT, AssistantRequestIntent.detect("درباره ساخت انیمیشن توضیح بده"))
        assertEquals(AssistantRequestIntent.Type.CHAT, AssistantRequestIntent.detect("تفاوت عکس و پوستر چیست؟"))
    }

    @Test fun recognizesGifCreation() {
        assertEquals(AssistantRequestIntent.Type.GIF, AssistantRequestIntent.detect("یک گیف متحرک بساز"))
    }


    @Test fun recognizesArchitecturalRenderRequests() {
        assertEquals(AssistantRequestIntent.Type.IMAGE, AssistantRequestIntent.detect("از نمای ساختمان یک رندر بگیر"))
        assertEquals(AssistantRequestIntent.Type.IMAGE, AssistantRequestIntent.detect("نمای معماری را طراحی کن"))
        assertEquals(AssistantRequestIntent.Type.IMAGE, AssistantRequestIntent.detect("یک رندر معماری تولید کن"))
    }

    @Test fun supportsArabicPersianLetterVariants() {
        assertEquals(AssistantRequestIntent.Type.IMAGE, AssistantRequestIntent.detect("یک تصویر زیبا توليد كن"))
    }
}
