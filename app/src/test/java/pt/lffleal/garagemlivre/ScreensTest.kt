package pt.lffleal.garagemlivre

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.runtime.collectAsState
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Os ecrãs novos abrem e respondem (sem telemóvel). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val car = Car("c1", "ID.4", CarType.ELETRICO, "Diesel", 5.5, since = LocalDate.of(2026, 7, 21).toMillis())
    private val trip = Trip("t1", "c1", "Algarve", LocalDate.of(2026, 8, 8).toMillis(), LocalDate.of(2026, 8, 15).toMillis(), 1300)

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        Store.resetForTests()
        Store.init(ctx)
        Store.update {
            AppData(
                settings = Settings(setupDone = true, tripsSeeded = true, askMigrated = true, askCarAlways = false, priceKwh = 0.17),
                cars = listOf(car), trips = listOf(trip),
                km = listOf(KmReading("k1", "c1", "", LocalDate.of(2026, 7, 21).toMillis(), 10), KmReading("k2", "c1", "", LocalDate.of(2026, 9, 21).toMillis(), 4000)),
            )
        }
    }

    @After
    fun tearDown() = Store.resetForTests()

    @Test
    fun tripsAreVisibleAndEditable() {
        compose.setContent { GaragemTheme { SavingsScreen(Store.data.collectAsState().value) } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Nova viagem"))
        compose.onNodeWithText("Algarve").assertIsDisplayed()

        compose.onNodeWithText("Algarve").performClick()
        compose.onNodeWithText("Editar viagem").assertIsDisplayed()
        compose.onNodeWithText("Apagar").performClick()
        compose.waitForIdle()
        assertEquals(0, Store.current.trips.size)
    }

    @Test
    fun aFormKeepsWhatWasTypedWhenAndroidRebuildsTheScreen() {
        val restore = StateRestorationTester(compose)
        restore.setContent { GaragemTheme { SavingsScreen(Store.data.collectAsState().value) } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Nova viagem"))
        compose.onNodeWithText("Nova viagem").performClick()
        compose.onNode(hasSetTextAction() and hasText("Nome (ex.: Algarve)")).performTextInput("Gerês")
        compose.onNode(hasSetTextAction() and hasText("Km da viagem (aproximados)")).performTextInput("240")

        // O Android destrói e volta a criar o ecrã (por exemplo, depois de a app ficar em segundo plano).
        restore.emulateSavedInstanceStateRestore()

        assertEquals(2, compose.onAllNodesWithText("Nova viagem").fetchSemanticsNodes().size) // botão + diálogo ainda aberto
        compose.onNodeWithText("Gerês").assertIsDisplayed()
        compose.onNodeWithText("240").assertIsDisplayed()
    }

    @Test
    fun backupCardOpensAutomaticCopies() {
        compose.setContent { GaragemTheme { BackupCard(Store.data.collectAsState().value) } }
        compose.onNodeWithText("Cópias de segurança").assertIsDisplayed()
        compose.onNodeWithText("Cópias automáticas").performClick()
        compose.onNodeWithText("Fechar").assertIsDisplayed()
    }

    @Test
    fun pastedTextIsCheckedBeforeReplacing() {
        compose.setContent { GaragemTheme { BackupCard(Store.data.collectAsState().value) } }
        compose.onNodeWithText("Colar texto").performClick()
        compose.onNodeWithText("Continuar").performClick() // texto vazio: não substitui nada
        compose.waitForIdle()
        assertEquals(1, Store.current.trips.size)
        assertEquals(1, Store.current.cars.size)
    }

    @Test
    fun startupNoticeIsShownUntilConfirmed() {
        Store.notice.value = "O ficheiro de dados estava estragado."
        compose.setContent { GaragemTheme { StoreNotice() } }
        compose.onNodeWithText("O ficheiro de dados estava estragado.").assertIsDisplayed()
        compose.onNodeWithText("Percebi").performClick()
        compose.waitForIdle()
        assertEquals(null, Store.notice.value)
    }
}
