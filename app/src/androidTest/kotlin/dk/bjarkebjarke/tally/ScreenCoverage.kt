package dk.bjarkebjarke.tally

/** A screen or dialog root, its root test tag, and the test ("Class#method", here or in :processdeath) opening it. */
data class ScreenCoverage(
    val screen: String,
    val tag: String,
    val test: String,
)

/**
 * M2-59 (F12): every screen and dialog root, by composable name. ScreenCoverageTest (app/src/test) fails a root with no
 * entry, a missing test, or a tag that is not a test tag in the screen's own file. A new screen adds its entry here.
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
            "NameStepTest#anAccountWithNoSavedNameIsAskedForOneThenContinuesToLists",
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
            "TotpEnrolScreen",
            "totp_warning",
            "TotpEnrolScreenTest#theWarningThenTheSetupStepWithTheQrCodeOpen",
        ),
        ScreenCoverage(
            "SecondFactorScreen",
            "second_factor_title",
            "SecondFactorScreenTest#theCodeScreenOpensAndTakesACode",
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
            "DeleteAccountConfirmDialog",
            "delete_account_dialog",
            "AccountFlowTest#cancelKeepsTheAccountAndDeleteRemovesItAndReturnsToSignIn",
        ),
        ScreenCoverage(
            "PasswordDialog",
            "delete_account_password_dialog",
            "AccountFlowTest#cancelKeepsTheAccountAndDeleteRemovesItAndReturnsToSignIn",
        ),
        ScreenCoverage(
            "TotpTurnOffDialog",
            "totp_turn_off",
            "TotpTurnOffDialogTest#theQuestionAndTheSignInAgainAnswerOpen",
        ),
        ScreenCoverage(
            "WarningDialog",
            "totp_warning",
            "TotpEnrolScreenTest#theWarningThenTheSetupStepWithTheQrCodeOpen",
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
        ScreenCoverage(
            "SignOutQuestionDialog",
            "sign_out_question_dialog",
            "DialogFlowTest#offlineSignOutAsksFirstAndOfflineDeleteSaysItNeedsAConnection",
        ),
        ScreenCoverage(
            "ErrorDialog",
            "delete_account_error_dialog",
            "DialogFlowTest#offlineSignOutAsksFirstAndOfflineDeleteSaysItNeedsAConnection",
        ),
        ScreenCoverage(
            "TransferFirstDialog",
            "delete_account_transfer_dialog",
            "DialogFlowTest#anOwnerWithAnotherMemberIsToldToTransferFirst",
        ),
    )
