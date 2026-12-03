package com.dts.splitthebill

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dts.splitthebill.data.RoomExpenseDraftRepository
import com.dts.splitthebill.data.local.SplitTheBillsDatabase
import com.dts.splitthebill.domain.model.*
import com.dts.splitthebill.ui.*
import com.dts.splitthebill.ui.theme.SplitTheBillsTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ForeignCurrencyExpenseTest {
    @get:Rule val compose = createComposeRule()

    private val group = GroupDetail(
        "trip", "Switzerland", "MAD", 2, "alex", 1, false, "a",
        listOf(GroupMember("alex", "OWNER", "a")),
        listOf(Participant("a", "Alex", "alex", true), Participant("b", "Blair", null, true), Participant("c", "Cara", null, true)),
        emptyList(), emptyList(), emptyList(), emptyList(), false,
    )
    private val editor = ExpenseEditorState(
        title = "Restaurant", amount = "63", payerParticipantId = "a",
        receiptCurrency = "CHF", receiptCurrencyExponent = 2, chargedAmount = "780",
        splitMode = SplitMode.EXACT, selectedParticipantIds = setOf("a", "b", "c"),
        entryValues = mapOf("a" to "20", "b" to "18", "c" to "25"),
    )

    @Test fun foreignCurrencyFieldsAreOptionalAndThePickerSuppliesPrecision() {
        var state by mutableStateOf(state().copy(expenseEditor = editor.copy(receiptCurrency = "MAD")))
        var chosen: SplitTheBillsAction.ExpenseCurrencyChanged? = null
        compose.setContent {
            SplitTheBillsTheme {
                SplitTheBillsApp(state, onAction = { action ->
                    if (action is SplitTheBillsAction.ExpenseCurrencyChanged) {
                        chosen = action
                        state = state.copy(expenseEditor = state.expenseEditor.copy(receiptCurrency = action.currency, receiptCurrencyExponent = action.exponent))
                    }
                }, onGoogleSignIn = {})
            }
        }
        compose.onNodeWithTag("expense_charged_amount").assertDoesNotExist()
        compose.onNodeWithTag("expense_currency").performScrollTo().performClick()
        compose.onNodeWithTag("currency_search").performTextInput("JPY")
        compose.onNodeWithTag("currency_JPY").performClick()
        compose.runOnIdle { assertEquals(SplitTheBillsAction.ExpenseCurrencyChanged("JPY", 0), chosen) }
        compose.onNodeWithTag("expense_charged_amount").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Actual amount charged (MAD)").assertIsDisplayed()
    }

    @Test fun originalMealPricesShowPercentagesAndConvertedShares() {
        compose.setContent {
            SplitTheBillsTheme { SplitTheBillsApp(state(), onAction = {}, onGoogleSignIn = {}) }
        }
        compose.onNodeWithTag("split_value_a").performScrollTo().assertTextContains("MAD 247.62")
        compose.onNodeWithText("31.75%", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("split_value_b").performScrollTo().assertTextContains("MAD 222.86")
        compose.onNodeWithText("28.57%", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("split_value_c").performScrollTo().assertTextContains("MAD 309.52")
        compose.onNodeWithText("39.68%", substring = true).assertIsDisplayed()
        capture("foreign-expense-preview.png")
        compose.onNodeWithTag("expense_submit").assertTextContains("Save expense · MAD 780.00", substring = true)
    }

    @Test fun savedExpenseExplainsTheOriginalBillAndEachConvertedShare() {
        val expense = Expense("expense", "Restaurant", 78000, "MAD", listOf(Contribution("a", 78000)),
            listOf(Allocation("a", 24762), Allocation("b", 22286), Allocation("c", 30952)), SplitMode.EXACT,
            listOf(SplitEntryInput("a", 2000), SplitEntryInput("b", 1800), SplitEntryInput("c", 2500)),
            "2026-12-03", "FOOD", null, "alex", 1, OriginalAmount(6300, "CHF", 2))
        compose.setContent {
            SplitTheBillsTheme {
                SplitTheBillsApp(state().copy(screen = AppScreen.EXPENSE_DETAIL, selectedExpenseId = "expense", selectedGroup = group.copy(expenses = listOf(expense))),
                    onAction = {}, onGoogleSignIn = {})
            }
        }
        compose.onNodeWithTag("expense_detail_conversion").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Original bill: CHF 63.00").assertIsDisplayed()
        compose.onNodeWithText("Actual bank charge: MAD 780.00").assertIsDisplayed()
        compose.onNodeWithText("CHF 20.00 · 31.75% of the bill").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("MAD 247.62").assertIsDisplayed()
        capture("foreign-expense-detail.png")
    }

    @Test fun roomDraftPreservesBothCurrenciesAndStillLoadsOlderDrafts() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SplitTheBillsDatabase::class.java).build()
        try {
            val dao = database.expenseDraftDao()
            val repository = RoomExpenseDraftRepository(dao)
            val draft = ExpenseDraft("alex", "trip", null, "operation", null, "Restaurant", "63", "a",
                setOf("a", "b", "c"), SplitMode.EXACT, editor.entryValues, "2026-12-03", "FOOD", "", 1,
                "CHF", 2, "780")
            repository.save(draft)
            assertEquals(draft, repository.load("alex", "trip", null))
            val saved = requireNotNull(dao.get("alex", "trip", null))
            val legacyJson = JSONObject(saved.payloadJson).apply {
                remove("receiptCurrency"); remove("receiptCurrencyExponent"); remove("chargedAmount")
            }
            dao.upsert(saved.copy(payloadJson = legacyJson.toString()))
            assertEquals(draft.copy(receiptCurrency = "", receiptCurrencyExponent = 2, chargedAmount = ""), repository.load("alex", "trip", null))
        } finally {
            database.close()
        }
    }

    private fun state() = SplitTheBillsUiState(authResolved = true, user = SignedInUser("alex", null, "Alex"),
        screen = AppScreen.EXPENSE_EDITOR, selectedGroup = group, expenseEditor = editor)

    private fun capture(name: String) {
        val file = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve(name)
        file.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
