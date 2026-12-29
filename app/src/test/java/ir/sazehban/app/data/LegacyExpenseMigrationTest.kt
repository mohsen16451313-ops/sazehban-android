package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyExpenseMigrationTest {
    @Test
    fun parsesLegacyExpenseRowsAndPreservesProjectAndRecorder() {
        val rows = LegacyExpenseMigration.parse(
            """[{"title":"خرید سیمان","amount":1250000,"project":"پروژه الف","recordedBy":"علی"}]""",
            "پروژه پیش‌فرض"
        )
        assertEquals(1, rows.size)
        assertEquals("خرید سیمان", rows.single().title)
        assertEquals(1_250_000L, rows.single().amountRial)
        assertEquals("پروژه الف", rows.single().projectName)
        assertEquals("علی", rows.single().recordedBy)
    }

    @Test
    fun rejectsInvalidRowsWithoutSilentlyDroppingThem() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"","amount":100}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"هزینه","amount":0}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse("[broken", "پروژه الف")
        }
    }

    @Test
    fun rejectsFractionalAndOverflowingLegacyAmountsInsteadOfTruncating() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"هزینه کسری","amount":125.75}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ خارج از محدوده","amount":9223372036854775808}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ رشته‌ای خارج از محدوده","amount":"9223372036854775808"}]""",
                "پروژه الف"
            )
        }
    }

    @Test
    fun rejectsInvalidRestoredExpenseRecordsBeforeImport() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.validateRestoredRecords(
                listOf(LegacyExpenseRecord("", 100L, "پروژه الف", "کاربر"))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.validateRestoredRecords(
                listOf(LegacyExpenseRecord("هزینه", 0L, "پروژه الف", "کاربر"))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.validateRestoredRecords(
                listOf(LegacyExpenseRecord("هزینه", 100L, " ", "کاربر"))
            )
        }
    }

    @Test
    fun acceptsIntegerAmountStoredAsLegacyNumericString() {
        val row = LegacyExpenseMigration.parse(
            """[{"title":"هزینه قدیمی","amount":"125000","project":"پروژه الف"}]""",
            "پروژه پیش‌فرض"
        ).single()
        assertEquals(125_000L, row.amountRial)
    }

    @Test
    fun legacyImportDoesNotInventApprovalOrPaymentStatus() {
        val record = LegacyExpenseMigration.parse(
            """[{"title":"هزینه قدیمی","amount":500,"recordedBy":""}]""",
            "پروژه الف"
        ).single()
        val entity = LegacyExpenseMigration.toEntity(record, "org", "stable-id")
        assertEquals("LEGACY_IMPORTED", entity.approvalState)
        assertEquals("UNVERIFIED", entity.paymentStatus)
        assertEquals("legacy-unknown", entity.createdBy)
        assertEquals(0L, entity.createdAt)
        assertEquals(0L, entity.paidAmount)
    }

    @Test
    fun projectIdIsStableAndDistinctAcrossProjects() {
        val first = LegacyExpenseMigration.projectId(" پروژه الف ")
        val second = LegacyExpenseMigration.projectId("پروژه الف")
        val third = LegacyExpenseMigration.projectId("پروژه ب")
        assertEquals(first, second)
        assertNotEquals(first, third)
        assertEquals(32, first.length)
        assertTrue(first.all { it in "0123456789abcdef" })
    }

    @Test
    fun rejectsNegativeLegacyAmountsAndBlankAmountStrings() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ منفی","amount":-100}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ خالی","amount":"   "}]""",
                "پروژه الف"
            )
        }
    }

    @Test
    fun acceptsPersianArabicAndLatinIntegerAmountDigits() {
        val cases = listOf(
            "۰۱۲۳۴۵۶۷۸۹" to 123_456_789L,
            "٠١٢٣٤٥٦٧٨٩" to 123_456_789L,
            "0123456789" to 123_456_789L,
            "۱۲۳۴۵" to 12_345L,
            "١٢٣٤٥" to 12_345L,
            "12345" to 12_345L
        )
        cases.forEach { (amount, expected) ->
            val row = LegacyExpenseMigration.parse(
                """[{"title":"هزینه","amount":"$amount"}]""",
                "پروژه الف"
            ).single()
            assertEquals(expected, row.amountRial)
        }
    }

    @Test
    fun acceptsMixedPersianArabicAndLatinDigitsInLegacyAmount() {
        val row = LegacyExpenseMigration.parse(
            """[{"title":"مبلغ با ارقام ترکیبی","amount":"۱۲3٤۵"}]""",
            "پروژه الف"
        ).single()
        assertEquals(12_345L, row.amountRial)
    }

    @Test
    fun trimsWhitespaceAroundLegacyNumericStringAmounts() {
        val row = LegacyExpenseMigration.parse(
            """[{"title":"هزینه با فاصله","amount":"  125000  "}]""",
            "پروژه الف"
        ).single()
        assertEquals(125_000L, row.amountRial)
    }

    @Test
    fun rejectsScientificNotationAndExplicitSignsInLegacyAmountStrings() {
        listOf("1e3", "1E3", "+125000").forEach { amount ->
            assertThrows(IllegalArgumentException::class.java) {
                LegacyExpenseMigration.parse(
                    """[{"title":"مبلغ مبهم","amount":"$amount"}]""",
                    "پروژه الف"
                )
            }
        }
    }

    @Test
    fun rejectsAmbiguousGroupedLegacyAmountStrings() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ با جداکننده لاتین","amount":"125,000"}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ با جداکننده فارسی","amount":"۱۲۵٬۰۰۰"}]""",
                "پروژه الف"
            )
        }
    }

    @Test
    fun rejectsMissingAndNullLegacyAmountsWithoutInventingZero() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"بدون مبلغ"}]""",
                "پروژه الف"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyExpenseMigration.parse(
                """[{"title":"مبلغ تهی","amount":null}]""",
                "پروژه الف"
            )
        }
    }
}
