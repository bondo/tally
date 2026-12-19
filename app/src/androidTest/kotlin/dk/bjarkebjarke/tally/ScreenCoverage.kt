package dk.bjarkebjarke.tally

/**
 * One screen or dialog root of the app, its root test tag, and the emulator test that opens it ("Class#method", in
 * :app androidTest or the :processdeath module).
 */
data class ScreenCoverage(
    val screen: String,
    val tag: String,
    val test: String,
)

/** A root no emulator test opens yet, and why; ScreenCoverageTest checks the root exists and has a reason. */
data class ScreenNotCovered(
    val screen: String,
    val reason: String,
)

/**
 * M2-59 (owner decision 7576375018 item 1, F12): every screen and dialog root of the app, by its composable name.
 * ScreenCoverageTest in app/src/test reads this file and the app's sources: a root without an entry, an entry naming a
 * missing test, and an entry whose tag is not a test tag in the screen's own file each fail the build. A new screen
 * adds its entry here, with the emulator test that opens it.
 */
val SCREEN_COVERAGE =
    listOf(
        ScreenCoverage(
            "UpdateScreen",
            "update_mark",
            "UpdateScreenTest#aMinimumAboveTheInstalledVersionShowsUpdateTheApp",
        ),
        ScreenCoverage(
            "SignInScreen",
            "signin_email_button",
            "SignedOutLaunchTest#aSignedOutLaunchShowsTheSignInScreen",
        ),
        ScreenCoverage(
            "EmailSignInScreen",
            "email_signin_button",
            "JourneyTest#theSecondUserJoinsTheFirstUsersHousehold",
        ),
        ScreenCoverage(
            "CreateAccountScreen",
            "create_account_button",
            "SignUpSmokeTest#creatingAnAccountShowsCheckYourEmailAndTheEmulatorHoldsTheAccount",
        ),
        ScreenCoverage(
            "VerifyEmailScreen",
            "verify_email",
            "SignUpSmokeTest#creatingAnAccountShowsCheckYourEmailAndTheEmulatorHoldsTheAccount",
        ),
        ScreenCoverage(
            "ResetPasswordScreen",
            "reset_password_send_button",
            "AccountFlowTest#resetPasswordSendsTheEmailToAnAccountAndTheSameMessageToAnUnknownEmail",
        ),
        ScreenCoverage(
            "NameStepScreen",
            "name_step_continue",
            "NameStepTest#anAccountWithNoSavedNameIsAskedForItBeforeLists",
        ),
        ScreenCoverage(
            "HouseholdScreen",
            "create_household_button",
            "JourneyTest#theSecondUserJoinsTheFirstUsersHousehold",
        ),
        ScreenCoverage(
            "ConfirmDialog",
            "confirm_manage_button",
            "HouseholdManagementTest#theOwnerRemovesLeavesTransfersAndDeletesAndEachNoticeShows",
        ),
        ScreenCoverage(
            "HouseholdNoticeDialog",
            "household_notice",
            "HouseholdManagementTest#theOwnerRemovesLeavesTransfersAndDeletesAndEachNoticeShows",
        ),
        ScreenCoverage("JoinScreen", "join", "JourneyTest#theSecondUserJoinsTheFirstUsersHousehold"),
        ScreenCoverage("AccountScreen", "account", "JourneyTest#theSecondUserJoinsTheFirstUsersHousehold"),
        ScreenCoverage(
            "ChangePasswordScreen",
            "change_password_title",
            "AccountFlowTest#aChangedPasswordSignsInAgainAndTheOldOneNoLonger",
        ),
        ScreenCoverage(
            "YourNameDialog",
            "your_name_dialog",
            "AccountFlowTest#aNewNameShowsInAccountAndOnTheOwnMemberDoc",
        ),
        ScreenCoverage(
            "DeleteAccountDialogs",
            "delete_account_dialog",
            "AccountFlowTest#cancelKeepsTheAccountAndDeleteRemovesItAndReturnsToSignIn",
        ),
        ScreenCoverage(
            "ExportDialog",
            "export_dialog",
            "ExportListsTest#theJsonAndCsvFilesHoldTheOwnAndTheSharedListsAndNoIdentity",
        ),
        ScreenCoverage("HomeScreen", "home", "JourneyTest#theSecondUserJoinsTheFirstUsersHousehold"),
        ScreenCoverage(
            "CreateListDialog",
            "create_list_dialog",
            "ListScreensTest#aCreatorRenamesRemovesWithUndoGoesOfflineAndDeletes",
        ),
        ScreenCoverage("OpenListScreen", "open_list_items", "JourneyTest#theSecondUserJoinsTheFirstUsersHousehold"),
        ScreenCoverage(
            "ItemSheet",
            "itemSheetScrim",
            "AddItemSheetKeyboardTest#theSheetRisesOnceWithTheKeyboardAndIsNeverCoveredByIt",
        ),
        ScreenCoverage(
            "AddItemSheet",
            "add_item_sheet",
            "AddItemSheetKeyboardTest#theSheetRisesOnceWithTheKeyboardAndIsNeverCoveredByIt",
        ),
        ScreenCoverage("EditItemSheet", "edit_item_sheet", "ItemEditSurvivalTest#theEditedFieldsSurviveProcessDeath"),
        ScreenCoverage(
            "ShareListDialog",
            "share_list_dialog",
            "StopSharingTest#theMemberNoLongerSeesAListItsCreatorStoppedSharing",
        ),
        ScreenCoverage(
            "RenameListDialog",
            "rename_list_dialog",
            "ListScreensTest#aCreatorRenamesRemovesWithUndoGoesOfflineAndDeletes",
        ),
        ScreenCoverage(
            "DeleteListDialog",
            "delete_list_dialog",
            "ListScreensTest#aCreatorRenamesRemovesWithUndoGoesOfflineAndDeletes",
        ),
    )

/** Private dialog roots no emulator test opens yet (R1-02): each needs a flow that does not exist. */
val SCREEN_NOT_COVERED =
    listOf(
        ScreenNotCovered("TransferFirstDialog", "needs an owner with other members; no flow yet"),
        ScreenNotCovered("ErrorDialog", "needs a failed delete check; no flow yet"),
        ScreenNotCovered("PasswordDialog", "needs a recent sign in refusal; no flow yet"),
        ScreenNotCovered("SignOutQuestionDialog", "needs a sign out with unsynced writes; no flow yet"),
    )
