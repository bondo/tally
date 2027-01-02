package dk.bjarkebjarke.tally.openlist

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dk.bjarkebjarke.tally.FirebaseRule
import dk.bjarkebjarke.tally.MainActivity
import dk.bjarkebjarke.tally.connectivity.BannerModule
import dk.bjarkebjarke.tally.connectivity.ConnectivityModule
import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.connectivity.BannerUpdates
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdDetails
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdStart
import dk.bjarkebjarke.tally.domain.household.Households
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.LastOpenedStore
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.ListSortStore
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.UnsentUpdates
import dk.bjarkebjarke.tally.domain.session.Authentication
import dk.bjarkebjarke.tally.domain.session.GoogleCredentials
import dk.bjarkebjarke.tally.domain.session.LocalUserData
import dk.bjarkebjarke.tally.domain.session.PasswordAuthentication
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.start.EmailVerification
import dk.bjarkebjarke.tally.domain.start.HouseholdNotices
import dk.bjarkebjarke.tally.domain.start.NameState
import dk.bjarkebjarke.tally.domain.start.UpdateGate
import dk.bjarkebjarke.tally.home.ListsViewModel
import dk.bjarkebjarke.tally.household.HouseholdModule
import dk.bjarkebjarke.tally.list.ListModule
import dk.bjarkebjarke.tally.session.SessionModule
import dk.bjarkebjarke.tally.start.GateModule
import dk.bjarkebjarke.tally.testing.FakeAccountProfiles
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeAuthentication
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeListSortStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakeLocalUserData
import dk.bjarkebjarke.tally.testing.FakeNameState
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import dk.bjarkebjarke.tally.testing.FakeProfileRepository
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeSecondFactorResolver
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** The household reads of the delete-account step, which this test never reaches: nobody is signed in to them. */
internal object SignedOutStart : HouseholdStart {
    override fun signedInUid(): String? = null

    override suspend fun read(uid: String): HouseholdFacts? = null

    override suspend fun clear(uid: String) = false

    override suspend fun deleteOwnMember(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun deleteOwnInvites(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun deleteRemovedMarkers(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun cleanUpDeleted(
        uid: String,
        householdId: String,
    ) = false

    override suspend fun unshareOwnLists(
        uid: String,
        householdId: String,
    ) = false
}

/**
 * M2-35.2 (SYNC-01): the real activity hands the connectivity state to the open list's route. Offline, the opened list
 * shows the offline banner; online it does not. Deleting `offline = offline` at the route call in MainActivity fails
 * the offline test.
 */
@HiltAndroidTest
@UninstallModules(
    SessionModule::class,
    GateModule::class,
    ConnectivityModule::class,
    HouseholdModule::class,
    ListModule::class,
    BannerModule::class,
)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "en")
class OpenListOfflineBannerWiringTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    /** Starts Firebase, which the Hilt test application does not, and ends its Firestore after the activity (#1295). */
    @get:Rule(order = 1)
    val firebase = FirebaseRule()

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private val fakeConnectivity = FakeConnectivity(online = false)
    private val fakeLists = FakeLists("sam", "h1")
    private val fakeItems = FakeItems("sam")

    private val sortStore = FakeListSortStore()

    private var onTheirWay = false

    private val list = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

    init {
        fakeLists.seed(list)
        fakeItems.seed(list)
    }

    @BindValue @JvmField
    val session: SessionState = FakeSessionState(signedIn = true)

    @BindValue @JvmField
    val connectivity: Connectivity = fakeConnectivity

    @BindValue @JvmField
    val connectivityUpdates: ConnectivityUpdates = fakeConnectivity

    private val longUnsent = MutableStateFlow(false)

    @BindValue @JvmField
    val unsentUpdates: UnsentUpdates =
        object : UnsentUpdates {
            override fun updates(): Flow<Boolean> = longUnsent

            override val overdue: Flow<Boolean> get() = longUnsent
        }

    @BindValue @JvmField
    val bannerUpdates: BannerUpdates = DeviceBannerUpdates(fakeConnectivity, unsentUpdates)

    private var deletes = 0

    /** What a shared list's delete comes to; null while its answer does not come. */
    private val answer = CompletableDeferred<ListDeletion>()

    @Inject
    lateinit var changes: SharingChanges

    private var stops = 0

    /** What Stop sharing comes to, once the server has answered. */
    private val stopped = CompletableDeferred<ListSharing>()

    /** Whether the server holds the flag of a shared list's delete at once, so that the phone's copy has it. */
    private var landed = true

    /** As the data layer: a private list's delete is in the phone's copy at once, a shared one's once it [landed]. */
    @BindValue @JvmField
    val lists: Lists =
        object : Lists by fakeLists {
            override suspend fun delete(listId: String): ListDeletion {
                deletes++
                if (fakeLists.all.single().sharedWith == null) return fakeLists.delete(listId)
                if (landed) fakeItems.seed(list.copy(sharedWith = "h1", deleting = true))
                return answer.await()
            }

            override suspend fun stopSharing(listId: String): ListSharing {
                stops++
                return stopped.await()
            }
        }

    /** This list is shared, also in the phone's copy. */
    private fun share() {
        runBlocking { fakeLists.share("l1") }
        fakeItems.seed(list.copy(sharedWith = "h1"))
    }

    @BindValue @JvmField
    val items: Items =
        object : Items by fakeItems {
            override fun open(listId: String) = if (onTheirWay) flowOf(OpenList.Loading) else fakeItems.open(listId)
        }

    @BindValue @JvmField
    val lastOpened: LastOpenedStore = FakeLastOpenedStore()

    @BindValue @JvmField
    val queuedChanges: QueuedChangeStore = FakeQueuedChangeStore()

    @BindValue @JvmField
    val listSort: ListSortStore = sortStore

    @BindValue @JvmField
    val pinnedLists: PinnedLists = FakePinnedLists()

    @BindValue @JvmField
    val itemOrders: ItemOrders = FakeItemOrders()

    @BindValue @JvmField
    val archivedLists: ArchivedLists = FakeArchivedLists()

    @BindValue @JvmField
    val membership: CurrentMembership = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

    @BindValue @JvmField
    val details: HouseholdDetails = FakeHouseholdDetails()

    @BindValue @JvmField
    val households: Households = FakeHouseholds()

    @BindValue @JvmField
    val householdStart: HouseholdStart = SignedOutStart

    @BindValue @JvmField
    val credentials: GoogleCredentials = FakeGoogleCredentials()

    @BindValue @JvmField
    val passwordAuthentication: PasswordAuthentication = FakePasswordAuthentication()

    @BindValue @JvmField
    val secondFactorResolver: SecondFactorResolver = FakeSecondFactorResolver()

    @BindValue @JvmField
    val authentication: Authentication = FakeAuthentication()

    @BindValue @JvmField
    val update: UpdateGate = UpdateGate { flowOf(false) }

    @BindValue @JvmField
    val email: EmailVerification = FakeEmailVerification()

    @BindValue @JvmField
    val name: NameState = FakeNameState()

    @BindValue @JvmField
    val profiles: ProfileRepository = FakeProfileRepository()

    @BindValue @JvmField
    val notices: HouseholdNotices = FakeHouseholdNotices()

    @BindValue @JvmField
    val firestoreSession: FirestoreSession = FirestoreSession()

    @BindValue @JvmField
    val accountProfiles: AccountProfiles = FakeAccountProfiles(AccountProfile("Sam Jensen", "sam@example.com"))

    @BindValue @JvmField
    val userData: LocalUserData = FakeLocalUserData()

    private fun openTheList() {
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithText("Indkøb").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Indkøb").performClick()
    }

    private fun bannerCount() = compose.onAllNodesWithText(BANNER).fetchSemanticsNodes().size

    @Test
    fun theOpenedListShowsTheOfflineBannerWhileThePhoneIsOffline() {
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Indkøb").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(TIMEOUT_MS) { bannerCount() > 0 }
    }

    @Test
    fun theOpenedListShowsNoBannerOnline() {
        fakeConnectivity.online = true
        openTheList()
        compose.waitForIdle()
        check(bannerCount() == 0) { "banner shown online" }
    }

    // trace: M2-412.3.1 SYNC-01.8
    @Test
    fun theWaitingIconSaidOnTheListsScreenIsNotSaidAgainOnTheOpenList() {
        fakeConnectivity.online = true
        longUnsent.value = true
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithContentDescription(WAITING).fetchSemanticsNodes().isNotEmpty()
        }
        compose
            .onNodeWithContentDescription(WAITING)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        openTheList()
        // the Lists screen and its icon are gone once its button is
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isEmpty() }
        compose
            .onNodeWithContentDescription(WAITING)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    private fun awaitWaitingIcon(shown: Boolean = true) =
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithContentDescription(WAITING).fetchSemanticsNodes().isNotEmpty() == shown
        }

    // trace: M2-412.3.1 SYNC-01.8
    @Test
    fun aRecreatedActivityDoesNotSayTheSameWaitAgain() {
        fakeConnectivity.online = true
        longUnsent.value = true
        awaitWaitingIcon()
        compose.activityRule.scenario.recreate()
        awaitWaitingIcon()
        compose
            .onNodeWithContentDescription(WAITING)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    // trace: M2-412.3.1 SYNC-01.8
    @Test
    fun aWaitThatEndedInTheBackgroundLeavesTheNextOneToBeSaidAfterTheActivityIsRecreated() {
        fakeConnectivity.online = true
        longUnsent.value = true
        awaitWaitingIcon()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        // the Lists flow stops, and keeps that changes wait
        ShadowLooper.idleMainLooper(PAST_GRACE_MS, TimeUnit.MILLISECONDS)
        longUnsent.value = false
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitWaitingIcon(shown = false)
        longUnsent.value = true
        awaitWaitingIcon()
        compose
            .onNodeWithContentDescription(WAITING)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    // trace: M2-384 ITEM-05.10
    @Test
    fun theOpenedListHasItsNameWhileItsItemsAreOnTheirWay() {
        onTheirWay = true
        openTheList()
        // the Lists screen, which shows the name too, is gone once its button is
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Indkøb").assertIsDisplayed()
        compose.onNodeWithText("Add item").assertDoesNotExist()
    }

    // trace: M2-128.1 SYNC-02.3 SYNC-02.4 SYNC-02.5
    @Test
    fun theHomeSaysOnceThatTheOpenListAndAnotherAreGoneAndThenWhatElseWasLost() {
        openTheList()
        compose.waitForIdle()
        fakeItems.denials.tryEmit(ItemDenial("l2", "1", DeniedWrite.AccessLost))
        compose.waitForIdle()
        compose.onNodeWithText(GONE).assertDoesNotExist() // it waits for the home
        fakeItems.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost)) // the open list is left
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(GONE).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText(GONE).assertDoesNotExist()
        fakeItems.denials.tryEmit(ItemDenial("l2", "1", DeniedWrite.ItemRemoved))
        compose.waitForIdle()
        compose.onNodeWithText("This item was removed").assertIsDisplayed()
        openTheList() // cuts the message off: it is shown again on return
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("This item was removed").assertIsDisplayed()
    }

    // trace: M2-128.1
    @Test
    fun aListTheUserDeletesIsNotToldOfAsLostNorIsAnEarlierChangeOfItDeniedLater() {
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Delete list").performClick()
        compose.onNodeWithText("Delete").performClick()
        fakeItems.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost)) // #920
        compose.onNodeWithText(GONE).assertDoesNotExist()
    }

    // trace: M2-128.1 SYNC-02.5
    @Test
    fun aMessageThatComesWhileAListIsBeingCreatedWaitsUntilTheDialogIsClosed() {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Create list").performClick()
        compose.waitForIdle()
        fakeItems.denials.tryEmit(ItemDenial("l2", "1", DeniedWrite.AccessLost))
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(GONE).assertIsDisplayed()
    }

    // trace: M2-213 SYNC-02.7
    @Test
    fun whatARestartLostWaitsWhileADialogIsOverTheOpenList() {
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        val model = ViewModelProvider(compose.activity)[OpenListViewModel::class.java]
        listOf("Rename list", "Share with household", "Delete list").forEach { entry ->
            compose.onNodeWithContentDescription("List menu").performClick()
            compose.onNodeWithText(entry).performClick()
            compose.runOnIdle { model.elsewhere.lostAfterRestart {} } // one message, however often it is found
            compose.mainClock.advanceTimeBy(SHOWN_MS)
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Some changes could not be saved").assertIsDisplayed()
        }
    }

    // trace: M3-24.6 LIST-01.1
    @Test
    fun theOverviewIsNotListenedToWhileAListIsOpenAndAListRenamedMeanwhileIsRightOnReturn() {
        openTheList()
        compose.waitForIdle()
        ShadowLooper.idleMainLooper(PAST_GRACE_MS, TimeUnit.MILLISECONDS)
        check(fakeLists.listening == 0) { "the overview is listened to while a list is open" }
        runBlocking { fakeLists.rename("l1", "Weekend") }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Weekend").fetchSemanticsNodes().isNotEmpty() }
        check(fakeLists.listening == 1) { "the overview is not listened to on the Lists screen" }
    }

    // trace: M3-24.6 SYNC-02.4
    @Test
    fun aListGoneAfterALongStayInItIsStillSaidOnTheHome() {
        openTheList()
        compose.waitForIdle()
        ShadowLooper.idleMainLooper(PAST_GRACE_MS, TimeUnit.MILLISECONDS)
        fakeItems.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost))
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(GONE).fetchSemanticsNodes().isNotEmpty() }
    }

    // trace: M3-24.6
    @Test
    fun aListDeletedFromItsOwnScreenAfterALongStayIsNotAmongTheKeptRows() {
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        ShadowLooper.idleMainLooper(PAST_GRACE_MS, TimeUnit.MILLISECONDS)
        fakeLists.silent = true // the new listener has not answered yet
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Delete list").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Indkøb").assertDoesNotExist()
    }

    // trace: M2-330 LIST-04.1
    @Test
    fun aSharedListTheUserDeletesIsNotToldOfAsLostNorAmongTheKeptRows() {
        fakeConnectivity.online = true
        share()
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        ShadowLooper.idleMainLooper(PAST_GRACE_MS, TimeUnit.MILLISECONDS)
        fakeLists.silent = true // the new listener has not answered yet
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Delete list").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isNotEmpty() }
        listOf("Indkøb", GONE).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        deletes shouldBe 1
    }

    /**
     * [back] leaves a shared list while its delete, tapped twice, is sent; the connection is lost after that:
     * [frames] later, while the list still fades out, or by default with the home settled. Then the list is lost.
     */
    private fun leftWhileItsDeleteIsSent(
        frames: Int? = null,
        back: () -> Unit,
    ) {
        landed = false
        fakeConnectivity.online = true
        share()
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        repeat(2) {
            compose.onNodeWithContentDescription("List menu").performClick()
            compose.onNodeWithText("Delete list").performClick()
            compose.onNodeWithText("Delete").performClick()
            compose.onNodeWithText("Add item").assertIsDisplayed()
        }
        compose.mainClock.autoAdvance = frames == null
        back()
        if (frames == null) {
            compose.waitUntil(TIMEOUT_MS) {
                compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isNotEmpty()
            }
        } else {
            repeat(frames) { compose.mainClock.advanceTimeByFrame() }
            compose.onNodeWithText("Add item").assertExists() // the list still fades out
        }
        compose.onNodeWithText(NEEDS_CONNECTION).assertDoesNotExist()
        answer.complete(ListDeletion.NeedsConnection)
        compose.mainClock.autoAdvance = true
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithText(NEEDS_CONNECTION).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(GONE).assertDoesNotExist()
        deletes shouldBe 1
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        fakeItems.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost)) // by another member
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(GONE).fetchSemanticsNodes().isNotEmpty() }
    }

    private val arrow = { compose.onNodeWithContentDescription("Back").performClick().let {} }
    private val systemBack = {
        compose.activityRule.scenario
            .onActivity { it.onBackPressedDispatcher.onBackPressed() }
            .let {}
    }

    // trace: M2-330.1.1 LIST-04.3 SYNC-03.1 SYNC-02.4
    @Test
    fun aDeleteThatLostItsConnectionIsSaidOnTheHomeWhenItsListWasLeftWithTheArrow() =
        leftWhileItsDeleteIsSent(back = arrow)

    // trace: M2-330.1.1 LIST-04.3 SYNC-03.1 SYNC-02.4
    @Test
    fun aDeleteThatLosesItsConnectionWhileItsListFadesOutAfterTheArrowIsSaidOnTheHome() =
        leftWhileItsDeleteIsSent(FADING_FRAMES, arrow)

    // trace: M2-330.1.1 LIST-04.3 SYNC-03.1 SYNC-02.4
    @Test
    fun aDeleteThatLostItsConnectionIsSaidOnTheHomeWhenItsListWasLeftWithTheSystemBack() =
        leftWhileItsDeleteIsSent(back = systemBack)

    // trace: M2-330.1.1 LIST-04.3 SYNC-03.1 SYNC-02.4
    @Test
    fun aDeleteThatLosesItsConnectionWhileItsListFadesOutAfterTheSystemBackIsSaidOnTheHome() =
        leftWhileItsDeleteIsSent(FADING_FRAMES, systemBack)

    /** Stop sharing of the list, which is open, is on its way. */
    private fun sendStopSharing() {
        fakeConnectivity.online = true
        share()
        openTheList()
        awaitText("Add item")
        chooseInMenu("Stop sharing")
        compose.onNodeWithText("Stop sharing").performClick() // the dialog's
        compose.waitUntil(TIMEOUT_MS) { "l1" in changes.state.value.onTheirWay }
    }

    /** It is answered on another thread. */
    private fun stopSharingFails() {
        stopped.complete(ListSharing.Failed)
        compose.waitUntil(TIMEOUT_MS) {
            changes.state.value.onTheirWay
                .isEmpty()
        }
    }

    private fun awaitText(text: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun chooseInMenu(entry: String) {
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText(entry).performClick()
    }

    // trace: M2-335.1 M2-335.1.1 SYNC-03.1
    @Test
    fun stopSharingIsOffInTheMenuWhileItIsSentAndThatItFailedIsSaidOnTheHomeWhenItsListWasLeft() {
        hilt.inject()
        changes.send("l2", ShareKind.Stop) // the menu of l1 stays on
        sendStopSharing()
        compose.waitUntil(TIMEOUT_MS) { stops == 2 }
        changes.state.value.onTheirWay.keys shouldBe setOf("l1", "l2") // one for the app, not for each activity
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Stop sharing").assertIsNotEnabled()
        systemBack()
        awaitText("Create list")
        compose.onNodeWithText(SHARING_FAILED).assertDoesNotExist()
        stopSharingFails()
        awaitText(SHARING_FAILED)
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        openTheList()
        awaitText("Add item")
        compose.onNodeWithText(SHARING_FAILED).assertDoesNotExist()
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Stop sharing").assertIsEnabled()
    }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun thatStopSharingFailedWhileItsListFadesOutIsForTheHomeAtOnce() {
        hilt.inject()
        sendStopSharing()
        compose.mainClock.autoAdvance = false
        arrow()
        repeat(FADING_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("Add item").assertExists()
        stopSharingFails()
        val model = ViewModelProvider(compose.activity)[ShareListViewModel::class.java]
        compose.runOnIdle { model.failedAway.value.map { it.listId } shouldBe listOf("l1") }
        compose.mainClock.autoAdvance = true
        awaitText("Create list")
        awaitText(SHARING_FAILED)
    }

    /** The rows of before may be older than the change. */
    private fun leaveAfterALongStay() {
        ShadowLooper.idleMainLooper(PAST_GRACE_MS, TimeUnit.MILLISECONDS)
        fakeLists.silent = true // the new listener has not answered yet
        arrow()
        awaitText("Create list")
        stopSharingFails()
        compose.waitForIdle()
        compose.onNodeWithText(SHARING_FAILED).assertDoesNotExist()
        fakeLists.silent = false
        compose.runOnIdle { ViewModelProvider(compose.activity)[ListsViewModel::class.java].retry() }
    }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun theHomeSaysThatStopSharingFailedOnceItHasReadItsListsAgain() {
        hilt.inject()
        sendStopSharing()
        leaveAfterALongStay()
        awaitText(SHARING_FAILED)
    }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun aRecreatedActivitySaysThatStopSharingFailedOnItsOpenList() {
        hilt.inject()
        sendStopSharing()
        compose.activityRule.scenario.recreate()
        awaitText("Add item")
        stopSharingFails()
        awaitText(SHARING_FAILED)
        compose.onNodeWithText("Add item").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        changes.state.value shouldBe SharingState()
    }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun aListOpenedAgainWhileItFadesOutSaysItselfThatStopSharingFailed() {
        hilt.inject()
        sendStopSharing()
        compose.mainClock.autoAdvance = false
        arrow()
        repeat(FADING_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("Add item").assertExists()
        compose.onNode(hasText("Indkøb") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.autoAdvance = true
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isEmpty() }
        stopSharingFails()
        awaitText(SHARING_FAILED)
        compose.onNodeWithText("Add item").assertIsDisplayed()
    }

    // trace: M2-335.1.1 SYNC-03.1
    @Test
    fun thatStopSharingFailedWaitsWhileADialogOrASheetIsOverItsList() {
        hilt.inject()
        sendStopSharing()
        compose.onNodeWithText("Add item").performClick()
        stopSharingFails()
        compose.mainClock.advanceTimeBy(SHOWN_MS)
        compose.onNodeWithText(SHARING_FAILED).assertDoesNotExist()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText(SHARING_FAILED).assertIsDisplayed()
        for (entry in listOf("Rename list", "Sort order")) {
            chooseInMenu(entry)
            compose.mainClock.advanceTimeBy(SHOWN_MS)
            compose.onNodeWithText(SHARING_FAILED).assertDoesNotExist()
            compose.onNodeWithText("Cancel").performClick()
            compose.onNodeWithText(SHARING_FAILED).assertIsDisplayed()
        }
    }

    // trace: M2-335.1.1 SYNC-03.1

    /** #1885: the server made the change, and only its answer was lost. */
    @Test
    fun theHomeDoesNotSayThatStopSharingFailedOfAListThatItShowsAsPrivate() {
        hilt.inject()
        sendStopSharing()
        arrow()
        awaitText("Create list")
        runBlocking { fakeLists.stopSharing("l1") }
        stopSharingFails()
        compose.waitForIdle()
        compose.onNodeWithText(SHARING_FAILED).assertDoesNotExist()
        changes.state.value shouldBe SharingState()
    }

    // trace: M2-330 LIST-04.3 SYNC-03.1 SYNC-02.4
    @Test
    fun offlineAListSharedWhileItsDeleteIsAskedAboutStaysAndItsLaterLossIsToldOf() {
        openTheList()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("List menu").performClick()
        compose.onNodeWithText("Delete list").performClick()
        share() // on another phone of mine
        compose.waitForIdle()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText(NEEDS_CONNECTION).assertIsDisplayed()
        compose.onNodeWithText("Add item").assertIsDisplayed()
        deletes shouldBe 0
        fakeItems.seed(list.copy(sharedWith = "h1", deleting = true)) // by another member
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(GONE).fetchSemanticsNodes().isNotEmpty() }
    }

    // trace: M2-198.1 LIST-07.5
    @Test
    fun creatingAListOfATypeTheFilterHidesTurnsTheFilterOff() {
        sortStore.type = ListTypeFilter.COLLECTION
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText("Create list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Create list").performClick()
        compose.onNodeWithText("List name").performTextInput("Movies")
        compose.onNodeWithText("Create").performClick()
        compose.waitUntil(TIMEOUT_MS) { sortStore.type == ListTypeFilter.ALL }
    }

    private companion object {
        const val GONE = "This list is no longer available"
        const val NEEDS_CONNECTION = "This needs a connection"
        const val SHARING_FAILED = "Could not change sharing. Try again."
        const val PAST_GRACE_MS = 6_000L // the listeners are kept 5 s
        const val SHOWN_MS = 10_000L // longer than a short snackbar
        const val TIMEOUT_MS = 5_000L
        const val FADING_FRAMES = 15 // of about 45
        const val WAITING = "Changes are waiting to be sent"
        const val BANNER = "Offline: changes are sent when you are online again"
    }
}
